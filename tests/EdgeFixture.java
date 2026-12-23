import java.io.IOException;
import java.nio.file.Path;
import com.sun.net.httpserver.HttpExchange;

// Hold load completion so headless --dump-dom waits for the asynchronous journey.
public class EdgeFixture extends Pulse {
    EdgeFixture(Path root,String name){super(root,name);}
    public static void main(String[] args)throws Exception{Pulse.start(args,EdgeFixture::new);}
    @Override void handle(HttpExchange x)throws IOException{
        if(!x.getRequestURI().getPath().equals("/hold")){super.handle(x);return;}
        try(x){
            for(int i=0;i<180&&get("announcement").isEmpty();i++){
                try{Thread.sleep(250);}catch(InterruptedException e){break;}
            }
            send(x,200,"");
        }
    }
}
