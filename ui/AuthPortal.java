import com.google.gson.*;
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
