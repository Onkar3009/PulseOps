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
    int probe(String url){return 200;}
    public static void main(String[] args)throws Exception{
        for(String ip:List.of("127.0.0.1","10.0.0.1","169.254.169.254","100.64.0.1","::1","192.168.1.1")){
            if(publicAddress(InetAddress.getByName(ip)))throw new AssertionError(ip);
        }
        start(args,PortalFixture::new);
    }
}
