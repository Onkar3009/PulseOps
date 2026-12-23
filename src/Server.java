import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

// Explicit configuration avoids scanning the default package of the standalone engine.
@SpringBootConfiguration
@EnableAutoConfiguration(exclude=org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration.class)
@EnableScheduling
public class Server {
    public static void main(String[] args){SpringApplication.run(Server.class,args);}

    @Bean
    Store store(JdbcTemplate sql, TransactionTemplate transaction, StringRedisTemplate cache,
                KafkaTemplate<Object,Object> kafka){
        return new Store(sql,transaction,cache,kafka);
    }
    @Bean
    ApplicationRunner start(Store store){
        return args -> Pulse.start(args.getSourceArgs(),(root,name)->new PersistentPulse(root,name,store));
    }
}

class Store {
    final JdbcTemplate sql;
    final TransactionTemplate tx;
    final StringRedisTemplate redis;
    final KafkaTemplate<Object,Object> kafka;
    Store(JdbcTemplate sql,TransactionTemplate tx,StringRedisTemplate redis,KafkaTemplate<Object,Object> kafka){
        this.sql=sql;this.tx=tx;this.redis=redis;this.kafka=kafka;
        sql.execute("CREATE TABLE IF NOT EXISTS pulse_state(workspace text PRIMARY KEY, payload bytea NOT NULL)");
        sql.execute("CREATE TABLE IF NOT EXISTS pulse_outbox(seq bigserial PRIMARY KEY, event_id text UNIQUE NOT NULL, payload text NOT NULL)");
    }

    // A single relay drains the transactional outbox. Consumers deduplicate by event ID.
    @Scheduled(fixedDelay=1000)
    public void relay(){
        var rows=sql.queryForList("SELECT seq,event_id,payload FROM pulse_outbox ORDER BY seq LIMIT 50");
        for(var row:rows){
            try{
                kafka.send("pulseops.incidents",row.get("event_id"),row.get("payload")).get(8,TimeUnit.SECONDS);
                sql.update("DELETE FROM pulse_outbox WHERE seq=?",row.get("seq"));
            }catch(Exception ex){
                System.err.println("Incident delivery deferred: "+ex.getClass().getSimpleName());
                return;
            }
        }
    }
}

class PersistentPulse extends Pulse {
    final Store store;
    final Map<String,String> events=new LinkedHashMap<>();
    final String namespace=UUID.randomUUID().toString();
    Properties committed=new Properties();
    PersistentPulse(Path root,String name,Store store){super(root,name);this.store=store;}

    @Override boolean restore() throws IOException {
        var rows=store.sql.query("SELECT payload FROM pulse_state WHERE workspace=?",
            (rs,n)->rs.getBytes(1),workspace);
        if(rows.isEmpty()){
            if(!super.restore())return false;
            save(); // First run imports an existing standalone snapshot without modifying the source.
        }else{
            db.load(new ByteArrayInputStream(rows.getFirst()));
            committed.putAll(db);
        }
        return true;
    }

    @Override void queue(String id,String event){
        super.queue(id,event);
        String key=workspace+"."+id+"."+event;
        events.put(key,json(Map.of("eventId",key,"workspace",workspace,"incident",id,
            "event",event,"service",get(id),"cause",get(id+"cause"))));
    }

    @Override void save(){
        var bytes=new ByteArrayOutputStream();
        try{db.store(bytes,null);}catch(IOException error){throw new UncheckedIOException(error);}
        try{
            store.tx.executeWithoutResult(status->{
                store.sql.update("INSERT INTO pulse_state(workspace,payload) VALUES (?,?) ON CONFLICT(workspace) DO UPDATE SET payload=excluded.payload",workspace,bytes.toByteArray());
                events.forEach((key,payload)->store.sql.update(
                    "INSERT INTO pulse_outbox(event_id,payload) VALUES (?,?) ON CONFLICT DO NOTHING",key,payload));
            });
            committed.clear();committed.putAll(db);revision++;
        }catch(RuntimeException failure){
            db.clear();db.putAll(committed);throw failure;
        }finally{events.clear();}
    }

    @Override String publicStatus(){
        String key="pulse:public:"+workspace+":"+namespace+":"+revision;
        try{
            String cached=store.redis.opsForValue().get(key);
            if(cached!=null)return cached;
        }catch(RuntimeException unavailable){return super.publicStatus();}
        String result=super.publicStatus();
        try{store.redis.opsForValue().set(key,result,Duration.ofSeconds(2));}
        catch(RuntimeException ignored){}
        return result;
    }
}
