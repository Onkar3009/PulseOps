import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;
import java.time.Duration;
import java.security.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Pulse {
    final Path dir;
    final Path file;
    final String prefix,workspace;
    final Map<String,String> roles=new ConcurrentHashMap<>();
    final Map<String,String> members=new HashMap<>();
    final Set<String> sending=ConcurrentHashMap.newKeySet();
    volatile long revision=0;
    String hook,mini;
    int escalation;
    Pulse(Path root,String name){
        workspace=name.isEmpty()?"main":name;
        prefix=name.isEmpty()?"":"/w/"+name;
        dir=name.isEmpty()?root:root.resolve("workspaces").resolve(name);
        file=dir.resolve("state.properties");
    }
    String env(String key){
        String value=System.getenv(prefix.isEmpty()?key:key+"_"+workspace.toUpperCase(Locale.ROOT));
        return value==null||value.isBlank()?null:value;
    }
    final Properties db=new Properties();
    final Map<String,String> targets=new ConcurrentSkipListMap<>();
    final Set<String> busy=ConcurrentHashMap.newKeySet();
    final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();
    final Map<String,Long> sessions=new ConcurrentHashMap<>();
    final Map<String,Long> attempts=new ConcurrentHashMap<>();
    String secret;
    boolean demo;
    long now(){return System.currentTimeMillis();}
    String get(String key){return db.getProperty(key,"");}
    int num(String key){return Integer.parseInt(db.getProperty(key,"0"));}
    void set(String key,Object value){db.setProperty(key,value.toString());}
    List<String> list(String key){return get(key).isEmpty()?List.of():List.of(get(key).split(","));}
    void prepend(String key,String item,int limit){
        set(key,Stream.concat(Stream.of(item),list(key).stream()).limit(limit).collect(Collectors.joining(",")));
    }
    boolean restore()throws IOException{
        if(!Files.exists(file))return false;
        try(var input=Files.newInputStream(file)){db.load(input);}
        return true;
    }
    String publicStatus(){synchronized(db){return state(true,"");}}
    void save(){
        Path tmp=dir.resolve("next");
        try {
            try(var out=new FileOutputStream(tmp.toFile())){db.store(out,null);out.getFD().sync();}
            Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);revision++;
        } catch(IOException e){throw new UncheckedIOException(e);}
    }
    void log(String event){
        prepend("events",now()+" "+event.replace(","," "),100);
    }
    void create(String name,String target,int interval,int threshold,String parent){
        String id="m"+UUID.randomUUID().toString().substring(0,8);
        prepend("ids",id,100);
        set(id,name);set(id+"target",target);set(id+"interval",interval);
        set(id+"threshold",threshold);set(id+"parent",parent);set(id+"status","Pending");
        log("Added "+name);
    }
    String next(String id){
        String parent=get(id+"parent");
        return list("ids").contains(parent)?parent:"";
    }
    boolean maintenance(String id){return Long.parseLong(db.getProperty(id+"until","0"))>now();}

    // Train randomized one-dimensional isolation trees using the prior observations.
    // Only the branch containing the new observation needs to be constructed.
    double depth(int[] a,int left,int right,int value,Random rng,int level){
        int n=right-left;
        if(n<2)return level;
        if(level>=7||a[left]==a[right-1])return level+normalizer(n);
        double cut=a[left]+rng.nextDouble()*(a[right-1]-a[left]);
        int split=left+1;
        while(split<right&&a[split]<=cut)split++;
        return value<=cut?depth(a,left,split,value,rng,level+1):depth(a,split,right,value,rng,level+1);
    }
    double normalizer(int n){
        double h=0;
        for(int i=1;i<n;i++)h+=1.0/i;
        return 2*h-2.0*(n-1)/n;
    }
    boolean anomalous(double score,int latency,double mean){
        return score>=.55 && latency>Math.max(100,mean*1.5);
    }
    double isolation(int[] x,int value){
        if(x.length<16)return 0;
        Arrays.sort(x);
        Random rng=new Random(73);
        double sum=0;
        for(int i=0;i<48;i++)sum+=depth(x,0,x.length,value,rng,0);
        return Math.pow(2,-sum/(48*normalizer(x.length)));
    }

    void queue(String id,String event){
        if(hook==null)return;
        String key=id+"."+event;
        prepend("pending",key,500);
        set(key+"retry",now());set(key+"attempt",0);
    }
    String request(String url,String method,String body)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5))
            .header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(body)).build();
        var response=client.send(request,HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()/100!=2)throw new IOException("HTTP "+response.statusCode());
        return response.body();
    }
    void deliver(String key,String payload){
        boolean ok=false;
        try{request(hook,"POST",payload);ok=true;}catch(Exception ignored){}
        synchronized(db){
            try{
                int n=num(key+"attempt")+1;set(key+"attempt",n);
                if(ok||n>=5){
                    set("pending",list("pending").stream().filter(k->!k.equals(key)).collect(Collectors.joining(",")));
                    if(!ok)prepend("failed",key,100);
                    log((ok?"Webhook delivered ":"Webhook exhausted ")+key);
                }else set(key+"retry",now()+1000L*(1<<n));
                save();
            }finally{sending.remove(key);}
        }
    }
    void dispatch(){
        synchronized(db){
            for(String id:list("issues")){
                if(get(id+"state").equals("Open")&&get(id+"escalated").isEmpty()&&
                    now()-Long.parseLong(get(id+"start"))>=1000L*escalation){
                    set(id+"escalated","yes");log(get(id)+" escalated");queue(id,"escalated");save();
                }
            }
            for(String key:list("pending")){
                if(hook==null||sending.size()>=4||Long.parseLong(get(key+"retry"))>now()||!sending.add(key))continue;
                String[] fields=key.split("\\.");
                String payload=json(Map.of("workspace",workspace,"eventId",key,"incident",fields[0],
                    "service",get(fields[0]),"event",fields[1],"cause",get(fields[0]+"cause")));
                pool.submit(()->deliver(key,payload));
            }
            if(mini!=null&&sending.add("vectors")){
                var jobs=list("issues").stream().filter(id->get(id+"indexed").isEmpty()&&
                    Long.parseLong(db.getProperty(id+"retry","0"))<=now()).limit(1).toList();
                if(jobs.isEmpty())sending.remove("vectors");else pool.submit(()->index(jobs.getFirst()));
            }
        }
    }
    // Small feature vector encoding service identity and incident category.
    int[] vector(String id){
        int[] v=new int[24];v[Math.floorMod(get(id).hashCode(),20)]=1;
        String cause=get(id+"cause");
        v[cause.startsWith("HTTP 5")?20:cause.startsWith("HTTP")?21:cause.startsWith("Connection")?22:23]=2;
        return v;
    }
    void recommend(String id){
        int[] v=vector(id);int best=0;
        for(String other:list("issues")){
            if(!get(other+"state").equals("Resolved"))continue;
            int[] w=vector(other);int score=0;
            for(int i=0;i<v.length;i++)score+=v[i]*w[i];
            if(score>best){set(id+"related",other);set(id+"source","Local");best=score;}
        }
    }
    void index(String id){
        String url=mini+"/collections/pulseops_"+workspace;
        try{
            String v;
            synchronized(db){v=Arrays.toString(vector(id));}
            request(url,"PUT","{\"dims\":24,\"metric\":\"cosine\"}");
            request(url+"/vectors/"+Long.parseLong(id.substring(1),16),"PUT","{\"vector\":"+v+"}");
            String hits=request(url+"/search","POST","{\"vector\":"+v+",\"k\":8}");
            var matcher=java.util.regex.Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(hits);
            synchronized(db){
                while(matcher.find()){
                    String other="i"+String.format("%08x",Long.parseLong(matcher.group(1)));
                    if(!other.equals(id)&&list("issues").contains(other)&&get(other+"state").equals("Resolved")){
                        set(id+"related",other);set(id+"source","MiniVec");break;
                    }
                }
                set(id+"indexed","yes");save();
            }
        }catch(Exception ex){
            synchronized(db){set(id+"retry",now()+60000);log("MiniVec unavailable. Local matching active.");}
        }finally{sending.remove("vectors");}
    }
    void sample(String id,int ms,int code){
        // Learn a rolling latency baseline from successful checks only.
        var history=list(id+"samples").stream().map(x->x.split(":"))
            .filter(a->a[2].startsWith("2")).limit(40).mapToInt(a->Integer.parseInt(a[1])).summaryStatistics();
        boolean outlier=history.getCount()>=8 && ms>Math.max(100,history.getAverage()*2.5);
        int[] prior=list(id+"samples").stream().map(x->x.split(":")).filter(a->a[2].startsWith("2")&&a[3].equals("0")).limit(64).mapToInt(a->Integer.parseInt(a[1])).toArray();
        double score=isolation(prior,ms);
        set(id+"score",Math.round(score*100));
        boolean unusual=anomalous(score,ms,history.getAverage());
        // A public homepage can legitimately redirect. Never follow it to a different target.
        boolean redirect=managed()&&URI.create(get(id+"target")).getPath().equals("/")&&
            (code==301||code==302||code==303||code==307||code==308);
        boolean error=code<200||code>=300&&!redirect;
        boolean bad=error||ms>num(id+"threshold")||outlier||unusual;
        prepend(id+"samples",now()+":"+ms+":"+code+":"+(bad?1:0),120);
        set(id+"reason",error?(code==0?"Connection failed":"HTTP "+code):outlier?"Latency above 2.5× baseline":unusual?"Isolation tree anomaly":bad?"Latency over budget":"Within budget");
        set(id+"bad",bad?num(id+"bad")+1:0);
        set(id+"good",bad?0:num(id+"good")+1);
        String active=get(id+"active");
        if(bad && num(id+"bad")>=2){
            set(id+"status",error?"Down":"Degraded");
            if(active.isEmpty()){
                active="i"+UUID.randomUUID().toString().substring(0,8);
                // Keep active incidents discoverable even during a long-running outage.
                var retained=new ArrayList<String>();retained.add(active);
                for(String old:list("issues")){
                    if(retained.size()<200||!get(old+"state").equals("Resolved"))retained.add(old);
                }
                set("issues",String.join(",",retained));
                set(id+"active",active);set(active,get(id));set(active+"start",now());
                set(active+"cause",get(id+"reason"));set(active+"state","Open");
                recommend(active);queue(active,"opened");log(get(id)+" incident opened");
            }
        }else if(!bad && num(id+"good")>=2 && !active.isEmpty()){
            set(active+"state","Resolved");set(active+"end",now());set(id+"active","");
            queue(active,"resolved");set(id+"status","Operational");log(get(id)+" recovered");
        }else if(active.isEmpty()) set(id+"status",bad?"Checking":"Operational");
    }
    int measure(String id,String target,String generation)throws Exception{return probe(targets.get(target));}
    boolean enabled(String id){return true;}
    void probe(String id,String target,String mode,String generation){
        try{
            int ms=0,code=0;
            if(target.startsWith("demo:")){
                ms=ThreadLocalRandom.current().nextInt(24,88);
                if(mode.equals("slow")) ms+=900;
                code=mode.equals("fail")?503:200;
            }else{
                long start=System.nanoTime();
                try{
                    code=measure(id,target,generation);
                }catch(Exception ignored){}
                ms=(int)((System.nanoTime()-start)/1000000);
            }
            synchronized(db){
                if(generation.equals(get(id+"version")) && list("ids").contains(id)){
                    sample(id,ms,code);save();
                }
            }
        }finally{busy.remove(id);}
    }
    void tick(){
        synchronized(db){
            for(String id:list("ids")){
                String target=get(id+"target"),mode=get(id+"mode"),version=get(id+"version");
                if(!enabled(id)||maintenance(id)||get(id+"paused").equals("yes")||(!targets.containsKey(target)&&!target.startsWith("demo:")))continue;
                var rows=list(id+"samples");
                if(!rows.isEmpty() && now()-Long.parseLong(rows.getFirst().split(":")[0])<1000L*num(id+"interval"))continue;
                if(busy.add(id))pool.submit(()->probe(id,target,mode,version));
            }
        }
    }
    String quote(String s){
        return "\""+s.replace("\\","\\\\").replace("\"","\\\"").replaceAll("\\p{Cntrl}"," ")+"\"";
    }
    String json(Map<String,String> map){
        return map.entrySet().stream().map(e->quote(e.getKey())+":"+quote(e.getValue())).collect(Collectors.joining(",","{","}"));
    }
    String state(boolean pub,String role){
        Map<String,String> out=new HashMap<>();
        if(!pub){
            db.forEach((k,v)->out.put(k.toString(),v.toString()));
            out.put("managed",String.valueOf(managed()));out.put("role",role);out.put("workspace",workspace);
            out.put("alerts",hook==null?"Not configured":"Enabled");
            out.put("vectors",mini==null?"Local similarity":"MiniVec configured");
            out.put("targets",String.join(",",targets.keySet()));
            out.put("demo",String.valueOf(demo));
        }
        out.put("ids",get("ids"));
        for(String id:list("ids")){
            out.put(id,get(id));
            var rows=list(id+"samples");
            String status=get(id+"status");
            if(!enabled(id))status="Paused";else if(maintenance(id))status="Maintenance";else if(get(id+"paused").equals("yes"))status="Paused";
            else if(!get(id+"target").startsWith("demo:")&&!targets.containsKey(get(id+"target")))status="Unconfigured";
            else if(!rows.isEmpty()&&now()-Long.parseLong(rows.getFirst().split(":")[0])>num(id+"interval")*2000L+8000)status="Stale";
            out.put(id+"status",status);
            out.put(id+"samples",get(id+"samples"));
            out.put(id+"sim",String.valueOf(get(id+"target").startsWith("demo:")));
        }
        out.put("announcement",get("announcement"));
        return json(out);
    }
    void check(boolean ok){if(!ok)throw new IllegalArgumentException();}
    void act(Map<String,String> p){
        String id=p.getOrDefault("id",""),value=p.getOrDefault("value","").strip();
        check(value.length()<=400&&!value.matches("(?s).*\\p{Cntrl}.*"));
        switch(p.get("action")){
            case "add" -> {
                String target=p.get("target"),parent=p.getOrDefault("parent","");
                int interval=Integer.parseInt(p.get("interval")),threshold=Integer.parseInt(p.get("threshold"));
                check(list("ids").size()<32&&value.length()<=48&&!value.isBlank()&&targets.containsKey(target));
                check(interval>=10&&interval<=3600&&threshold>=50&&threshold<=6000);
                check(parent.isEmpty()||list("ids").contains(parent));
                create(value,target,interval,threshold,parent);
            }
            case "announce" -> {set("announcement",value);log("Public notice updated");}
            case "retry" -> {
                check(list("failed").contains(id)&&hook!=null);
                set("failed",list("failed").stream().filter(k->!k.equals(id)).collect(Collectors.joining(",")));
                queue(id.split("[.]")[0],id.split("[.]")[1]);
            }
            case "assign" -> {
                check(list("issues").contains(id)&&value.length()<=60);
                set(id+"owner",value);log(get(id)+" assigned to "+value);
            }
            case "maintenance" -> {
                check(list("ids").contains(id));
                int minutes=Integer.parseInt(value);check(minutes>=0&&minutes<=1440);
                set(id+"until",now()+60000L*minutes);set(id+"version",UUID.randomUUID());
                set(id+"bad",0);set(id+"good",0);log(get(id)+" maintenance "+minutes+" min");
            }
            case "ack","note" -> {
                check(list("issues").contains(id));
                if(p.get("action").equals("ack")){
                    check(get(id+"state").equals("Open"));set(id+"state","Acknowledged");log(get(id)+" acknowledged");
                }else{
                    check(!value.isBlank());prepend(id+"notes",now()+" "+value.replace(","," "),30);log(get(id)+" investigation note added");
                }
            }
            case "pause","simulate","remove" -> {
                check(list("ids").contains(id));
                switch(p.get("action")){
                    case "simulate" -> {
                        check(get(id+"target").startsWith("demo:")&&Set.of("fail","slow","normal").contains(value));
                        set(id+"mode",value);log(get(id)+" simulation "+value);
                    }
                    case "pause" -> {set(id+"paused",get(id+"paused").equals("yes")?"":"yes");log(get(id)+" monitoring toggled");}
                    default -> {
                        check(get(id+"active").isEmpty()&&list("ids").stream().noneMatch(m->next(m).equals(id)));
                        set("ids",list("ids").stream().filter(m->!m.equals(id)).collect(Collectors.joining(",")));
                        log("Removed "+get(id));db.keySet().removeIf(k->k.toString().startsWith(id));save();return;
                    }
                }
                set(id+"version",UUID.randomUUID());
            }
            default -> throw new IllegalArgumentException();
        }
        save();
    }
    void send(HttpExchange x,int code,String s)throws IOException{
        byte[] b=s.getBytes(UTF_8);x.sendResponseHeaders(code,b.length);x.getResponseBody().write(b);
    }
    void audit(String token,String action){}
    void beforeServing()throws IOException{}
    boolean portalEnabled(){return false;}
    boolean managed(){return false;}
    void authorizeMonitor(Map<String,String> fields)throws IOException{}
    int probe(String url)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).GET().build();
        var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
        response.body().close();
        return response.statusCode();
    }
    void handle(HttpExchange x)throws IOException{
        try(x){
            var h=x.getResponseHeaders();
            h.set("Cache-Control","no-store");h.set("X-Content-Type-Options","nosniff");
            h.set("Content-Security-Policy","default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
            String raw=x.getRequestURI().getPath();
            if(!raw.startsWith(prefix+"/")){send(x,404,"{}");return;}
            String path=raw.substring(prefix.length());
            if(path.equals("/")&&prefix.isEmpty()&&portalEnabled())
                h.set("PulseOps-Monitor","/health, /status");
            if(Set.of("/","/status","/app.js","/style.css","/icon.svg","/manifest.webmanifest").contains(path)){
                String f=path.contains(".")?path.substring(1):"index.html";
                h.set("Content-Type",Map.of("html","text/html","js","text/javascript","css","text/css","svg","image/svg+xml","webmanifest","application/manifest+json").get(f.split("\\.")[1])+"; charset=utf-8");
                try(var resource=Pulse.class.getResourceAsStream("/web/"+f)){
                    String content=resource==null?Files.readString(Path.of("web",f)):new String(resource.readAllBytes(),UTF_8);
                    if(f.equals("index.html")&&portalEnabled())content=content.replace("<body>","<body data-portal='true'>");
                    send(x,200,content);
                }
                return;
            }
            h.set("Content-Type","application/json");
            if(path.equals("/health")){send(x,200,"{\"ok\":true}");return;}
            if(path.equals("/public")){send(x,200,publicStatus());return;}
            var req=x.getRequestHeaders();
            String token=Arrays.stream(Objects.toString(req.getFirst("Cookie"),"").split("; *")).filter(v->v.startsWith("pulse_"+workspace+"=")).map(v->v.substring(7+workspace.length())).findFirst().orElse("");
            if(path.equals("/events")&&sessions.getOrDefault(token,0L)>now()){
                h.set("Content-Type","text/event-stream");h.set("X-Accel-Buffering","no");
                x.sendResponseHeaders(200,0);
                long seen=revision;
                for(int i=0;i<120&&sessions.getOrDefault(token,0L)>now();i++){
                    long current=revision;
                    if(current!=seen||i%30==0){
                        x.getResponseBody().write((current==seen?": live\n\n":"data: update\n\n").getBytes(UTF_8));
                        x.getResponseBody().flush();seen=current;
                    }
                    try{Thread.sleep(500);}catch(InterruptedException e){break;}
                }
                return;
            }
            if(path.equals("/api")&&x.getRequestMethod().equals("GET")){
                if(sessions.getOrDefault(token,0L)<now()){send(x,401,"{}");return;}
                String result;synchronized(db){result=state(false,roles.getOrDefault(token,"viewer"));}send(x,200,result);return;
            }
            if(!path.equals("/api")||!x.getRequestMethod().equals("POST")||!"1".equals(req.getFirst("X-Pulse"))){send(x,403,"{}");return;}
            try{
                byte[] bytes=x.getRequestBody().readNBytes(4097);check(bytes.length<=4096);
                Map<String,String> p=new HashMap<>();
                for(String pair:new String(bytes,UTF_8).split("&")){
                    var a=pair.split("=",2);check(a.length==2);p.put(a[0],URLDecoder.decode(a[1],UTF_8));
                }
                if("login".equals(p.get("action"))){
                    String ip=x.getRemoteAddress().getAddress().getHostAddress();
                    if(attempts.getOrDefault(ip,0L)>now()){send(x,429,"{}");return;}
                    String role=null;
                    for(var entry: members.entrySet())
                        if(MessageDigest.isEqual(entry.getKey().getBytes(UTF_8),p.getOrDefault("value","").getBytes(UTF_8)))role=entry.getValue();
                    if(role==null){
                        attempts.put(ip,now()+1500);send(x,401,"{}");return;
                    }
                    sessions.values().removeIf(t->t<now());
                    token=UUID.randomUUID().toString();sessions.put(token,now()+28800000);roles.keySet().retainAll(sessions.keySet());roles.put(token,role);
                    h.set("Set-Cookie","pulse_"+workspace+"="+token+"; HttpOnly; SameSite=Strict; Path="+prefix+"/; Max-Age=28800"+("true".equals(System.getenv("SECURE_COOKIE"))?"; Secure":""));
                }else if(sessions.getOrDefault(token,0L)<now()){send(x,401,"{}");return;}
                else if("logout".equals(p.get("action")))sessions.remove(token);
                else {
                    String role=roles.getOrDefault(token,"viewer");
                    if(!role.equals("admin")&&!(role.equals("responder")&&Set.of("ack","note","assign","announce").contains(p.get("action")))){
                        send(x,403,"{}");return;
                    }
                    if("add".equals(p.get("action")))authorizeMonitor(p);
                    synchronized(db){act(p);audit(token,p.get("action"));}
                }
                send(x,200,"{}");
            }catch(IllegalArgumentException|NullPointerException e){send(x,400,"{}");}
        }
    }
    public static void main(String[] args)throws Exception{start(args,Pulse::new);}
    static void start(String[] args,java.util.function.BiFunction<Path,String,Pulse> factory)throws Exception{
        var root=Path.of(System.getenv().getOrDefault("DATA","data"));
        String host=System.getenv().getOrDefault("BIND","127.0.0.1");
        var server=HttpServer.create(new InetSocketAddress(host,Integer.parseInt(System.getenv().getOrDefault("PORT","8091"))),64);
        Pulse primary=factory.apply(root,"");
        primary.mount(server);
        for(String name:System.getenv().getOrDefault("WORKSPACES","").split(",")){
            if(name.isEmpty())continue;
            if(!name.matches("[a-z][a-z0-9_]{0,30}")||name.equals("main"))throw new IllegalArgumentException("Invalid workspace");
            factory.apply(root,name).mount(server);
        }
        primary.install(server,root);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());server.start();
        String address="http://"+host+":"+server.getAddress().getPort()+"/";
        System.out.println("PulseOps listening at "+address);
        if(Arrays.asList(args).contains("--open")&&host.equals("127.0.0.1")&&java.awt.Desktop.isDesktopSupported()){
            try{java.awt.Desktop.getDesktop().browse(URI.create(address));}
            catch(Exception ex){System.out.println("Open the address above in a browser.");}
        }
    }
    void install(HttpServer server,Path root)throws Exception{}
    void mount(HttpServer server)throws Exception{
        String host=System.getenv().getOrDefault("BIND","127.0.0.1");
        secret=managed()?UUID.randomUUID().toString():env("PULSE_KEY");
        hook=env("WEBHOOK_URL");mini=env("MINIVEC_URL");
        escalation=Integer.parseInt(Objects.requireNonNullElse(env("ESCALATE_SECONDS"),"300"));
        for(String role:List.of("viewer","responder")){
            String key=env("PULSE_"+role.toUpperCase(Locale.ROOT));
            if(!managed()&&key!=null){check(key.length()>=16&&!members.containsKey(key));members.put(key,role);}
        }
        if(secret==null&&host.equals("127.0.0.1")&&prefix.isEmpty()){
            secret=UUID.randomUUID().toString();System.out.println(workspace+" local operator key: "+secret);
        }
        if(secret==null||secret.length()<16)throw new IllegalArgumentException("Set PULSE_KEY (16+ characters)");
        check(!members.containsKey(secret));members.put(secret,"admin");
        Files.createDirectories(dir);
        Path config=dir.resolve("targets.properties");
        if(Files.exists(config)){
            var props=new Properties();try(var input=Files.newInputStream(config)){props.load(input);}
            for(String name:props.stringPropertyNames()){
                URI uri=URI.create(props.getProperty(name));
                check(name.matches("[A-Za-z0-9 _-]{1,48}")&&Set.of("http","https").contains(uri.getScheme())&&uri.getHost()!=null&&uri.getUserInfo()==null);
                targets.put(name,uri.toString());
            }
        }
        demo=!managed()&&Boolean.parseBoolean(System.getenv().getOrDefault("DEMO",String.valueOf(host.equals("127.0.0.1"))));
        if(demo)targets.put("PulseOps self","http://127.0.0.1:"+System.getenv().getOrDefault("PORT","8091")+"/health");
        if(!restore()){
            if(demo){
                create("PulseOps health","PulseOps self",10,1000,"");
                create("Primary database","demo:db",3,500,"");
                String root=list("ids").getFirst();
                create("Checkout API","demo:checkout",3,500,root);
                create("Identity service","demo:identity",3,500,root);
                create("Web storefront","demo:web",3,500,list("ids").get(1));
            }
            save();
        }
        beforeServing();
        server.createContext(prefix+"/",this::handle);
        Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay(()->{
            try{tick();dispatch();}catch(Exception ex){System.err.println("Scheduler: "+ex.getClass().getSimpleName());}
        },1,1,TimeUnit.SECONDS);
    }
}
