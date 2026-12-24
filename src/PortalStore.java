import java.io.*;
import java.net.URI;
import java.net.URLDecoder;
import java.sql.*;
import java.util.Properties;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Single process snapshot store. One row per workspace and one private account registry. */
final class PortalStore {
    private static final String location=System.getenv("PULSE_DATABASE_URL");
    static boolean enabled(){return location!=null&&!location.isBlank();}
    private static Connection connection;

    private static Connection connect()throws SQLException{
        if(connection!=null&&connection.isValid(3))return connection;
        if(connection!=null)connection.close();
        URI uri=URI.create(location);
        String[] credentials=uri.getRawUserInfo().split(":",2);
        Properties props=new Properties();
        props.put("user",URLDecoder.decode(credentials[0],UTF_8));
        props.put("password",URLDecoder.decode(credentials[1],UTF_8));
        props.put("sslmode","verify-full");
        props.put("sslrootcert","/etc/ssl/certs/ca-certificates.crt");
        props.put("connectTimeout","6");
        props.put("socketTimeout","12");
        String port=uri.getPort()<0?"":":"+uri.getPort();
        Connection fresh=DriverManager.getConnection("jdbc:postgresql://"+uri.getHost()+port+uri.getPath(),props);
        try(Statement stmt=fresh.createStatement()){
            stmt.execute("CREATE TABLE IF NOT EXISTS pulseops_registry (name text PRIMARY KEY, snapshot bytea NOT NULL)");
        }catch(SQLException e){fresh.close();throw e;}
        connection=fresh;
        return connection;
    }
    static synchronized boolean read(String name,Properties data)throws IOException{
        try(var query=connect().prepareStatement("SELECT snapshot FROM pulseops_registry WHERE name=?")){
            query.setString(1,name);
            try(var result=query.executeQuery()){
                if(!result.next())return false;
                data.load(new ByteArrayInputStream(result.getBytes(1)));
                return true;
            }
        }catch(SQLException e){throw new IOException("Database read failed",e);}
    }
    static synchronized void write(String name,Properties data)throws IOException{
        var bytes=new ByteArrayOutputStream();
        data.store(bytes,null);
        try(var query=connect().prepareStatement("INSERT INTO pulseops_registry(name,snapshot) VALUES (?,?) ON CONFLICT(name) DO UPDATE SET snapshot=excluded.snapshot")){
            query.setString(1,name);
            query.setBytes(2,bytes.toByteArray());
            query.executeUpdate();
        }catch(SQLException e){throw new IOException("Database write failed",e);}
    }
}
