import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Render entry point. Accept identities only from this project's signed access tokens. */
public class AuthPortal extends Portal {
    private static final String ORIGIN="https://ep-small-bonus-bi58nezd.neonauth.c-5.ap-southeast-1.aws.neon.tech";
    private static final String KEYS=ORIGIN+"/neondb/auth/.well-known/jwks.json";
    private Map<String,PublicKey> keys=Map.of();
    private long refreshAt;
    AuthPortal(Path root,String name){super(root,name);}
    public static void main(String[] args)throws Exception{
        start(args,AuthPortal::new);
    }
    boolean hostedAuth(){return PortalStore.enabled()&&System.getenv("RENDER")!=null;}
    String authOrigin(){return ORIGIN;}
    private static final String SITE="https://pulseops-gpxv.onrender.com";
    private static final Set<String> ROUTES=Set.of("/get-session","/sign-in/social",
        "/email-otp/send-verification-otp","/sign-in/email-otp","/sign-out","/token",
        "/cross-domain/transfer","/cross-domain/verify","/one-time-token/verify");
    void install(HttpServer server,Path root)throws Exception{
        super.install(server,root);
        if(hostedAuth()){
            server.createContext("/identity/",this::forwardAuth);
            server.createContext("/auth/accept-invitation",x->{
                try(x){
                    String query=Objects.toString(x.getRequestURI().getRawQuery(),"");
                    String id=Arrays.stream(query.split("&")).filter(v->v.matches("(invitationId|id)=[A-Za-z0-9_-]{8,128}"))
                        .map(v->v.substring(v.indexOf('=')+1)).findFirst().orElse("");
                    String slug=invitationWorkspace(id);
                    x.getResponseHeaders().set("Cache-Control","no-store");
                    x.getResponseHeaders().set("Referrer-Policy","no-referrer");
                    x.getResponseHeaders().set("Location",slug.isEmpty()?"/account?action=join&expired=1":
                        "/account?action=join&workspace="+slug+"#invite="+id);
                    x.sendResponseHeaders(303,-1);
                }
            });
        }
    }
    private void forwardAuth(HttpExchange exchange)throws IOException{
        try(exchange){
            var headers=exchange.getResponseHeaders();
            headers.set("Cache-Control","no-store");
            headers.set("Content-Type","application/json");
            headers.set("X-Content-Type-Options","nosniff");
            String route=exchange.getRequestURI().getRawPath().substring("/identity".length());
            var incoming=exchange.getRequestHeaders();
            boolean post="POST".equals(exchange.getRequestMethod());
            if(!ROUTES.contains(route)||(!post&&!"GET".equals(exchange.getRequestMethod()))||
              (post&&!SITE.equals(incoming.getFirst("Origin")))){
                send(exchange,403,"{\"message\":\"Unsupported sign-in operation\"}");
                return;
            }
            byte[] body=exchange.getRequestBody().readNBytes(8193);
            if(body.length>8192){send(exchange,413,"{}");return;}
            String query=exchange.getRequestURI().getRawQuery();
            var uri=URI.create(ORIGIN+"/neondb/auth"+route+(query==null?"":"?"+query));
            var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15))
                .header("Origin",SITE).header("Referer",SITE+"/account").header("Accept","application/json");
            if(post)request.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body));
            String cookies=Arrays.stream(Objects.toString(incoming.getFirst("Cookie"),"").split("; *"))
                .filter(c->c.matches("(?i)(?:__Secure-|__Host-)?(?:neon-auth|better-auth)[.\\w-]+=.*"))
                .collect(java.util.stream.Collectors.joining("; "));
            if(!cookies.isBlank())request.header("Cookie",cookies);
            String verifier=incoming.getFirst("x-neon-auth-session-verifier");
            if(verifier!=null)request.header("x-neon-auth-session-verifier",verifier);
            HttpResponse<String> response;
            try{
                response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
            }catch(InterruptedException|IOException e){
                if(e instanceof InterruptedException)Thread.currentThread().interrupt();
                send(exchange,502,"{\"message\":\"Identity service unavailable. Try again shortly.\"}");
                return;
            }
            for(String cookie:response.headers().allValues("set-cookie")){
                headers.add("Set-Cookie",cookie.replaceAll("(?i);\\s*Domain=[^;]*",""));
            }
            response.headers().firstValue("set-auth-jwt").ifPresent(jwt->headers.set("set-auth-jwt",jwt));
            send(exchange,response.statusCode(),response.body());
        }
    }
    private JsonElement neon(String cookie,String path,Map<String,Object> body)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(ORIGIN+"/neondb/auth"+path))
            .timeout(Duration.ofSeconds(10)).header("Origin",SITE).header("Referer",SITE+"/account")
            .header("Cookie",cookie).header("Accept","application/json");
        if(body!=null)request.header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(new Gson().toJson(body)));
        var response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()/100!=2){
            System.err.println("Invitation request "+path+" returned "+response.statusCode());
            throw new IOException();
        }
        return JsonParser.parseString(response.body());
    }
    String mailInvitation(HttpExchange x,String slug,String email,String owner)throws Exception{
        check(hostedAuth());
        String cookie=Arrays.stream(Objects.toString(x.getRequestHeaders().getFirst("Cookie"),"").split("; *"))
            .filter(c->c.matches("(?i)(?:__Secure-|__Host-)?(?:neon-auth|better-auth)[.\\w-]+=.*"))
            .collect(java.util.stream.Collectors.joining("; "));
        check(!cookie.isBlank());
        var user=neon(cookie,"/get-session",null).getAsJsonObject().getAsJsonObject("user");
        check(user.get("emailVerified").getAsBoolean()&&owner.equalsIgnoreCase(user.get("email").getAsString()));
        String key="pulse-"+slug.replace("_","-")+"-"+user.get("id").getAsString();
        String org=null;
        for(var row:neon(cookie,"/organization/list",null).getAsJsonArray()){
            if(key.equals(row.getAsJsonObject().get("slug").getAsString()))org=row.getAsJsonObject().get("id").getAsString();
        }
        if(org==null)org=neon(cookie,"/organization/create",Map.of("name","PulseOps "+slug,"slug",key))
            .getAsJsonObject().get("id").getAsString();
        return neon(cookie,"/organization/invite-member",Map.of("organizationId",org,"email",email,
            "role","member","resend",true)).getAsJsonObject().get("id").getAsString();
    }
    private PublicKey key(String kid)throws Exception{
        if(now()>=refreshAt){
            var request=HttpRequest.newBuilder(URI.create(KEYS)).timeout(Duration.ofSeconds(8)).GET().build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            check(response.statusCode()==200);
            Map<String,PublicKey> available=new HashMap<>();
            for(var element:JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("keys")){
                var jwk=element.getAsJsonObject();
                if(!"OKP".equals(jwk.get("kty").getAsString())||!"Ed25519".equals(jwk.get("crv").getAsString()))continue;
                byte[] raw=Base64.getUrlDecoder().decode(jwk.get("x").getAsString());
                check(raw.length==32);
                // RFC 8410 SubjectPublicKeyInfo for a 32-byte Ed25519 public key.
                byte[] der=Arrays.copyOf(HexFormat.of().parseHex("302a300506032b6570032100"),44);
                System.arraycopy(raw,0,der,12,32);
                available.put(jwk.get("kid").getAsString(),KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der)));
            }
            keys=available;
            refreshAt=now()+300000;
        }
        check(keys.containsKey(kid));
        return keys.get(kid);
    }
    String[] identity(String token)throws Exception{
        check(hostedAuth());
        String[] parts=token.split("\\.",-1);
        check(parts.length==3);
        var b64=Base64.getUrlDecoder();
        var header=JsonParser.parseString(new String(b64.decode(parts[0]),UTF_8)).getAsJsonObject();
        check("EdDSA".equals(header.get("alg").getAsString()));
        Signature verifier=Signature.getInstance("Ed25519");
        verifier.initVerify(key(header.get("kid").getAsString()));
        verifier.update((parts[0]+"."+parts[1]).getBytes(UTF_8));
        check(verifier.verify(b64.decode(parts[2])));
        var body=JsonParser.parseString(new String(b64.decode(parts[1]),UTF_8)).getAsJsonObject();
        check(ORIGIN.equals(body.get("iss").getAsString())&&ORIGIN.equals(body.get("aud").getAsString()));
        check(body.get("exp").getAsLong()>now()/1000&&body.get("iat").getAsLong()<=now()/1000+30);
        check(body.get("emailVerified").getAsBoolean()&&(!body.has("banned")||!body.get("banned").getAsBoolean()));
        String subject=UUID.fromString(body.get("sub").getAsString()).toString();
        return new String[]{body.get("email").getAsString().toLowerCase(Locale.ROOT),subject};
    }
}
