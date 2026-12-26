import java.nio.file.Path;
import java.net.InetAddress;
import java.util.List;

public class PortalFixture extends Portal {
    PortalFixture(Path dir,String name){super(dir,name);}
    Portal newTenant(String name){return new PortalFixture(dir,name);}
    boolean verified(String host){return host.equals("owned.example");}
    InetAddress addressFor(String host)throws Exception{
        if(!host.equals("owned.example"))throw new IllegalArgumentException();
        return InetAddress.getByName("8.8.8.8");
    }
    String mailInvitation(com.sun.net.httpserver.HttpExchange x,String slug,String email,String owner){return "testinvite888";}
    String[] identity(String token){return new String[]{token,"verified"};}
    Observation readSite(java.net.URI uri,InetAddress address){
        return new Observation(200,now()+8640000000L,published(
            "PulseOps-Monitor: /health, /health, //example.org, /../private, /foo?x, /checkout/status\r\n"));
    }
    public static void main(String[] args)throws Exception{
        for(String ip:List.of("127.0.0.1","10.0.0.1","169.254.169.254","100.64.0.1","::1","192.168.1.1")){
            if(publicAddress(InetAddress.getByName(ip)))throw new AssertionError(ip);
        }
        if(!published("Link: </status>; rel=\"status\"\r\nLink: <//outside>; rel=status").equals(List.of("/status")))
            throw new AssertionError("status link");
        if(published("PulseOps-Monitor: /a,/b,/c,/d,/e").size()!=4)throw new AssertionError("cap");
        start(args,PortalFixture::new);
    }
}
