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
        if(homepage(uri)){
            String html="<html><head><link rel='stylesheet' href='/style.css'></head><body>"+
                "<a href='/about'>About</a><a href='/about#team'>Team</a>"+
                "<img src='/logo.png'><a href='//external.example/pricing'>Other</a>"+
                "<a href='/contact?token=private'>Contact</a><a href='/logout'>Exit</a></body></html>";
            return inspect(uri,200,now()+8640000000L,"Content-Type: text/html\r\n",
                new java.io.ByteArrayInputStream(html.getBytes()),Long.MAX_VALUE);
        }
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
        var page=java.net.URI.create("https://owned.example/");
        var html="<html><body><a href='https://owned.example/pricing'>Plan</a><img src='logo.svg'></body></html>";
        var chunks=Integer.toHexString(html.length())+"\r\n"+html+"\r\n0\r\n\r\n";
        var obs=inspect(page,200,1L,"Content-Type: text/html\r\nTransfer-Encoding: chunked\r\n",
            new java.io.ByteArrayInputStream(chunks.getBytes()),Long.MAX_VALUE);
        if(!obs.resources().keySet().equals(java.util.Set.of("/pricing","/logo.svg"))||obs.digest().isEmpty())throw new AssertionError(obs);
        var fixture=new PortalFixture(Path.of("out"),"");
        fixture.create("Homepage",page.toString(),300,3000,"");
        String root=fixture.list("ids").getFirst();
        fixture.reconcile(root,page,obs);
        fixture.reconcile(root,page,obs);
        if(fixture.list("ids").size()!=3||!fixture.get(root+"changed").isEmpty())throw new AssertionError();
        fixture.reconcile(root,page,new Observation(200,1L,List.of(),java.util.Map.of(),"new digest"));
        if(fixture.enabled(fixture.list("ids").getFirst())||fixture.get(root+"changed").isEmpty())throw new AssertionError();
        start(args,PortalFixture::new);
    }
}
