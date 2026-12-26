import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import java.util.concurrent.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.net.ssl.*;
import javax.naming.directory.InitialDirContext;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Optional Java 21 entry point for self-service workspaces. */
public class Portal extends Pulse {
    private final Properties accounts=new Properties();
    private final Map<String,String> users=new ConcurrentHashMap<>();
    private final Map<String,Portal> tenants=new HashMap<>();
    private final Semaphore checks=new Semaphore(4);
    private final Path registry;
    private HttpServer server;
    private final Semaphore accountSlots=new Semaphore(3);
    private final Map<String,Long> cooldown=new HashMap<>();

    Portal(Path root,String name){
        super(root,name);
        registry=root.resolve("accounts.properties");
    }
    public static void main(String[] args)throws Exception{
        start(args,Portal::new);
    }
    boolean portalEnabled(){return true;}
    private boolean tenantAccount;
    boolean managed(){return tenantAccount;}

    void install(HttpServer server,Path root)throws Exception{
        this.server=server;
        if(PortalStore.enabled())PortalStore.read("accounts",accounts);
        else if(Files.exists(registry)){
            try(var input=Files.newInputStream(registry)){accounts.load(input);}
        }
        for(String key:accounts.stringPropertyNames()){
            if(key.startsWith("owner."))open(key.substring(6));
        }
        server.createContext("/account",this::account);
    }
    Portal newTenant(String name){return new Portal(dir,name);}
    Portal open(String slug)throws Exception{
        if(!tenants.containsKey(slug)){
            String name="org_"+slug;
            check(!Arrays.asList(System.getenv().getOrDefault("WORKSPACES","").split(",")).contains(name));
            Portal tenant=newTenant(name);
            tenant.tenantAccount=true;
            tenant.mount(server);
            tenants.put(slug,tenant);
        }
        return tenants.get(slug);
    }
    boolean restore()throws IOException{
        return managed()&&PortalStore.enabled()?PortalStore.read(workspace,db):super.restore();
    }
    void save(){
        if(!managed()||!PortalStore.enabled()){super.save();return;}
        try{
            PortalStore.write(workspace,db);
            revision++;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    void persist(Properties next)throws IOException{
        if(PortalStore.enabled()){
            PortalStore.write("accounts",next);
        }else saveRegistry(next);
        accounts.clear();
        accounts.putAll(next);
    }
    void saveRegistry(Properties next)throws IOException{
        Path tmp=registry.resolveSibling("accounts.tmp");
        try(var out=new FileOutputStream(tmp.toFile())){
            next.store(out,null);
            out.getFD().sync();
        }
        Files.move(tmp,registry,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    static String hash(String password,String salt)throws Exception{
        var spec=new PBEKeySpec(password.toCharArray(),salt.getBytes(UTF_8),600000,256);
        try{
            var result=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec);
            return Base64.getEncoder().encodeToString(result.getEncoded());
        }finally{spec.clearPassword();}
    }
    boolean hostedAuth(){return false;}
    String authOrigin(){return "";}
    String[] identity(String token)throws Exception{throw new IllegalArgumentException();}
    String mailInvitation(HttpExchange x,String slug,String email,String owner)throws Exception{
        throw new IllegalArgumentException();
    }
    synchronized String invitationWorkspace(String code){
        for(String slug:tenants.keySet()){
            String record=accounts.getProperty("invite."+slug+"."+code);
            if(record!=null&&record.split(":").length==3&&Long.parseLong(record.split(":")[1])>now())return slug;
        }
        return "";
    }
    void account(HttpExchange x)throws IOException{
        try(x){
            var headers=x.getResponseHeaders();
            headers.set("Cache-Control","no-store");
            headers.set("Referrer-Policy","no-referrer");
            headers.set("Content-Security-Policy","default-src 'self'; connect-src 'self' "+authOrigin()+"; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
            String path=x.getRequestURI().getPath();
            if(x.getRequestMethod().equals("GET")&&Set.of("/account","/account.js","/account-auth.js").contains(path)){
                boolean js=path.endsWith(".js");
                headers.set("Content-Type",js?"text/javascript; charset=utf-8":"text/html; charset=utf-8");
                String page=Files.readString(Path.of("web",js?path.substring(1):"account.html"));
                if(!js&&hostedAuth()){
                    page=page.replace("</head>","<script defer src='/account-auth.js'></script></head>");
                }
                if(!js&&System.getenv("RENDER")!=null&&!PortalStore.enabled()){
                    page=page.replace("<form>","<p>Temporary demo. Accounts and history reset when the host sleeps or restarts. Use a test email and a unique demo password.</p><form>");
                }
                send(x,200,page);
                return;
            }
            if(!path.equals("/account")||!"POST".equals(x.getRequestMethod())||
                !"1".equals(x.getRequestHeaders().getFirst("X-Pulse"))){
                send(x,403,"Forbidden");return;
            }
            try{
                byte[] body=x.getRequestBody().readNBytes(4097);
                check(body.length<=4096);
                Map<String,String> form=new HashMap<>();
                for(String field:new String(body,UTF_8).split("&")){
                    String[] pair=field.split("=",2);
                    check(pair.length==2);
                    form.put(pair[0],URLDecoder.decode(pair[1],UTF_8));
                }
                if(!accountSlots.tryAcquire()){send(x,429,"Busy. Retry shortly.");return;}
                try{send(x,200,access(x,form));}
                finally{accountSlots.release();}
            }catch(IllegalArgumentException e){send(x,400,"Check workspace, credentials and invitation.");}
            catch(Exception e){send(x,503,"Workspace temporarily unavailable.");}
        }
    }
    synchronized String access(HttpExchange x,Map<String,String> form)throws Exception{
        String slug=form.getOrDefault("workspace","").toLowerCase(Locale.ROOT);
        check(slug.matches("[a-z][a-z0-9_]{1,25}"));
        String action=form.getOrDefault("action","");
        String peer=x.getRemoteAddress().getAddress().getHostAddress();
        cooldown.values().removeIf(expiry->expiry<now());
        check(!cooldown.containsKey(peer));
        cooldown.put(peer,now()+1500);
        String owner="owner."+slug;
        Properties next=(Properties)accounts.clone();
        if(action.equals("invite")||action.equals("revoke")){
            Portal tenant=tenants.get(slug);
            check(tenant!=null);
            String cookie=Objects.toString(x.getRequestHeaders().getFirst("Cookie"),"");
            String token=Arrays.stream(cookie.split("; *")).filter(c->c.startsWith("pulse_"+tenant.workspace+"="))
                .map(c->c.substring(c.indexOf('=')+1)).findFirst().orElse("");
            check(tenant.sessions.getOrDefault(token,0L)>now());
            check(accounts.getProperty(owner).equals(tenant.users.get(token)));
            if(action.equals("revoke")){
                String member=form.getOrDefault("email","").strip().toLowerCase(Locale.ROOT);
                check(!member.equals(accounts.getProperty(owner)));
                check(next.remove("member."+slug+"."+member)!=null);
                next.remove("identity."+slug+"."+member);
                persist(next);
                tenant.invalidate(member);
                cooldown.remove(peer);
                return "Member access revoked.";
            }
            String role=form.getOrDefault("role","");
            check(Set.of("admin","responder","viewer").contains(role));
            next.stringPropertyNames().stream().filter(k->k.startsWith("invite.")&&
                Long.parseLong(next.getProperty(k).split(":")[1])<now()).forEach(next::remove);
            check(next.stringPropertyNames().stream().filter(k->k.startsWith("invite."+slug+".")).count()<25);
            String code=UUID.randomUUID().toString();
            String recipient=form.getOrDefault("recipient","").strip().toLowerCase(Locale.ROOT);
            if(!recipient.isEmpty()){
                check(recipient.matches("[a-z0-9._+-]{1,64}@[a-z0-9.-]{1,120}[.][a-z]{2,24}"));
                check(!next.containsKey("member."+slug+"."+recipient));
                code=mailInvitation(x,slug,recipient,accounts.getProperty(owner));
                check(code.matches("[A-Za-z0-9_-]{8,128}"));
                next.stringPropertyNames().stream().filter(k->k.startsWith("invite."+slug+".")&&
                    next.getProperty(k).endsWith(":"+recipient)).forEach(next::remove);
            }
            next.setProperty("invite."+slug+"."+code,role+":"+(now()+86400000)+(recipient.isEmpty()?"":":"+recipient));
            persist(next);
            cooldown.remove(peer);
            return code;
        }
        String email=form.getOrDefault("email","").strip().toLowerCase(Locale.ROOT);
        String password=form.getOrDefault("password","");
        String subject=null;
        if(form.containsKey("identity")){
            String[] verified=identity(form.get("identity"));
            email=verified[0];
            subject=verified[1];
        }
        check(email.matches("[a-z0-9._+-]{1,64}@[a-z0-9.-]{1,120}[.][a-z]{2,24}"));
        if(hostedAuth()&&!action.equals("login"))check(subject!=null);
        if(subject==null||!password.isEmpty())check(password.length()>=12&&password.length()<=128);
        if(subject!=null&&!password.isEmpty())check(email.equalsIgnoreCase(form.getOrDefault("email","").strip()));
        String id="member."+slug+"."+email;
        String record=accounts.getProperty(id);
        String role;
        String binding="identity."+slug+"."+email;
        if(action.equals("recover")){
            check(subject!=null&&subject.equals(accounts.getProperty(binding))&&record!=null&&!password.isEmpty());
            role=record.split(":")[0];
            String salt=UUID.randomUUID().toString();
            next.setProperty(id,role+":"+salt+":"+hash(password,salt));
            persist(next);
            open(slug).invalidate(email);
        }else if(action.equals("login")){
            String[] parts=(record==null?"viewer:missing:missing":record).split(":");
            if(subject!=null)check(record!=null&&subject.equals(accounts.getProperty(binding)));
            else check(!parts[1].equals("external")&&MessageDigest.isEqual(hash(password,parts[1]).getBytes(UTF_8),parts[2].getBytes(UTF_8)));
            role=parts[0];
        }else{
            check(record==null);
            if(action.equals("create")){
                check(!accounts.containsKey(owner)&&tenants.size()<20);
                next.setProperty(owner,email);
                role="admin";
            }else{
                check(action.equals("join"));
                String invite="invite."+slug+"."+form.getOrDefault("code","");
                String[] parts=next.getProperty(invite,"").split(":");
                check((parts.length==2||parts.length==3&&subject!=null&&email.equals(parts[2]))&&Long.parseLong(parts[1])>now());
                role=parts[0];
                next.remove(invite);
            }
            String salt=UUID.randomUUID().toString();
            if(subject!=null)next.setProperty(binding,subject);
            String credential=!password.isEmpty()?salt+":"+hash(password,salt):"external:"+subject;
            next.setProperty(id,role+":"+credential);
            open(slug);
            persist(next);
        }
        Portal tenant=open(slug);
        String token=UUID.randomUUID().toString();
        tenant.sessions.values().removeIf(t->t<now());
        tenant.roles.keySet().retainAll(tenant.sessions.keySet());
        tenant.users.keySet().retainAll(tenant.sessions.keySet());
        tenant.users.put(token,email);
        tenant.roles.put(token,role);
        tenant.sessions.put(token,now()+28800000);
        x.getResponseHeaders().set("Set-Cookie","pulse_"+tenant.workspace+"="+token+
            "; HttpOnly; SameSite=Strict; Path=/; Max-Age=28800"+("true".equals(System.getenv("SECURE_COOKIE"))?"; Secure":""));
        cooldown.remove(peer);
        return tenant.prefix+"/";
    }
    void invalidate(String member){
        users.forEach((token,email)->{
            if(email.equals(member)){
                sessions.remove(token);
                roles.remove(token);
                users.remove(token);
            }
        });
    }
    void audit(String token,String action){
        if(managed()){
            log(users.get(token)+" performed "+action);
            save();
        }
    }
    void beforeServing(){
        if(!managed())return;
        hook=null;
        mini=null;
        if(get("proof").isEmpty()){
            set("proof","pulseops="+UUID.randomUUID());
            save();
        }
        for(String id:list("ids")){
            String target=get(id+"target");
            targets.put(target,target);
            if(!get(id+"source").isEmpty())set(id,serviceName(endpoint(target)));
        }
    }
    static URI endpoint(String raw){
        URI uri=URI.create(raw);
        if(!raw.matches("https://[a-z0-9.-]+/[A-Za-z0-9._~/-]*")||raw.length()>256||
           uri.getHost()==null||!uri.getHost().matches("[a-z0-9.-]+[.][a-z]{2,24}"))
            throw new IllegalArgumentException();
        return uri;
    }
    static final String EXAMPLE="https://github.com/Onkar3009/PulseOps";
    boolean verified(String host)throws Exception{
        var env=new Hashtable<String,String>();
        env.put("java.naming.factory.initial","com.sun.jndi.dns.DnsContextFactory");
        env.put("com.sun.jndi.dns.timeout.initial","1500");
        env.put("com.sun.jndi.dns.timeout.retries","1");
        var dns=new InitialDirContext(env);
        try{
            var records=dns.getAttributes("_pulseops."+host,new String[]{"TXT"}).get("TXT");
            if(records!=null)for(int i=0;i<records.size();i++){
                if(records.get(i).toString().replace("\"","").equals(get("proof")))return true;
            }
            return false;
        }finally{dns.close();}
    }
    // Public homepages get a conservative rate. Custom health paths require DNS proof.
    static boolean homepage(URI uri){return "/".equals(uri.getRawPath());}
    InetAddress addressFor(String host)throws Exception{
        return Arrays.stream(InetAddress.getAllByName(host)).filter(Portal::publicAddress).findFirst().orElseThrow();
    }
    void authorizeMonitor(Map<String,String> fields){
        if(!managed())return;
        String raw=fields.getOrDefault("target","").strip();
        if(!raw.contains("://"))raw="https://"+raw;
        URI input=URI.create(raw);
        check("https".equalsIgnoreCase(input.getScheme())&&input.getHost()!=null&&input.getRawUserInfo()==null
            &&input.getPort()==-1&&input.getRawQuery()==null&&input.getRawFragment()==null);
        String host=input.getHost().toLowerCase(Locale.ROOT);
        String url="https://"+host+(input.getRawPath().isEmpty()?"/":input.getRawPath());
        URI uri=endpoint(url);
        check(uri.normalize().equals(uri));
        fields.put("target",url);
        if(fields.getOrDefault("value","").isBlank())fields.put("value",host.substring(0,Math.min(48,host.length())));
        fields.putIfAbsent("interval",homepage(uri)||url.equals(EXAMPLE)?"300":"60");
        fields.putIfAbsent("threshold","3000");
        if(homepage(uri)){
            check(Integer.parseInt(fields.get("interval"))>=300);
            check(checks.tryAcquire());
            try{addressFor(host);}
            catch(Exception e){throw new IllegalArgumentException();}
            finally{checks.release();}
            return;
        }
        check(Integer.parseInt(fields.get("interval"))>=30);
        if(url.equals(EXAMPLE)){
            check(Integer.parseInt(fields.get("interval"))>=300);
            return;
        }
        check(checks.tryAcquire());
        try{check(verified(uri.getHost()));}
        catch(Exception e){throw new IllegalArgumentException();}
        finally{checks.release();}
    }
    void act(Map<String,String> p){
        if(managed()&&"remove".equals(p.get("action"))){
            String id=p.get("id");
            String source=get(id+"source"),target=get(id+"target");
            super.act(p);
            if(!source.isEmpty())set(source+"skip",get(source+"skip")+","+target);
            targets.remove(target);
            return;
        }
        if(!managed()||!"add".equals(p.get("action"))){super.act(p);return;}
        String target=p.get("target");
        check(!list("ids").stream().anyMatch(id->target.equals(get(id+"target"))));
        if(homepage(endpoint(target))){
            check(list("ids").stream().filter(id->homepage(endpoint(get(id+"target")))).count()<5);
        }
        targets.put(target,target);
        try{super.act(p);}
        finally{targets.keySet().removeIf(url->list("ids").stream().noneMatch(id->url.equals(get(id+"target"))));}
    }
    // Connect to the checked address directly. TLS still validates the original host.
    static boolean publicAddress(InetAddress address){
        if(!(address instanceof Inet4Address)||address.isSiteLocalAddress()||address.isLoopbackAddress()
            ||address.isLinkLocalAddress()||address.isAnyLocalAddress())return false;
        byte[] bytes=address.getAddress();
        int a=bytes[0]&255,b=bytes[1]&255,c=bytes[2]&255;
        return a>0&&a<224&&!(a==100&&b>=64&&b<=127)
            &&!(a==192&&(b==0||b==88&&c==99))&&!(a==198&&(b==18||b==19||b==51&&c==100))
            &&!(a==203&&b==0&&c==113)&&!address.getHostAddress().equals("168.63.129.16");
    }
    // Only a successful homepage can publish same-origin, read-only checks.
    // No guessed routes, redirects, credentials, queries or third-party hosts.
    record Observation(int status,long expires,List<String> paths,Map<String,String> resources,String digest){
        Observation(int status,long expires,List<String> paths){this(status,expires,paths,Map.of(),"");}
    }
    // Read only the landing page. Never execute scripts, submit forms or follow child links.
    static final class Homepage extends HTMLEditorKit.ParserCallback {
        final URI home;
        final Set<String> pages=new LinkedHashSet<>(),styles=new LinkedHashSet<>(),images=new LinkedHashSet<>();
        final StringBuilder text=new StringBuilder();
        boolean customBase;
        int hidden;
        Homepage(URI home){this.home=home;}
        public void handleText(char[] data,int pos){
            if(hidden==0)text.append(data).append(' ');
        }
        public void handleEndTag(HTML.Tag tag,int pos){
            if(tag==HTML.Tag.SCRIPT||tag==HTML.Tag.STYLE)hidden=Math.max(0,hidden-1);
        }
        public void handleStartTag(HTML.Tag tag,MutableAttributeSet attrs,int pos){
            if(tag==HTML.Tag.SCRIPT||tag==HTML.Tag.STYLE)hidden++;
            if(tag==HTML.Tag.A&&hidden==0)link(attrs,HTML.Attribute.HREF,pages);
        }
        public void handleSimpleTag(HTML.Tag tag,MutableAttributeSet attrs,int pos){
            if(tag==HTML.Tag.BASE)customBase=true;
            if(tag==HTML.Tag.IMG)link(attrs,HTML.Attribute.SRC,images);
            if(tag==HTML.Tag.LINK&&"stylesheet".equalsIgnoreCase(Objects.toString(attrs.getAttribute(HTML.Attribute.REL),"")))
                link(attrs,HTML.Attribute.HREF,styles);
        }
        void link(MutableAttributeSet attrs,HTML.Attribute key,Set<String> group){
            if(group.size()>=8)return;
            String raw=Objects.toString(attrs.getAttribute(key),"").strip();
            if(raw.isEmpty()||raw.length()>256||raw.startsWith("//")||raw.contains(".."))return;
            try{
                URI u=home.resolve(raw);
                if(!"https".equalsIgnoreCase(u.getScheme())||!home.getHost().equalsIgnoreCase(u.getHost())
                    ||u.getPort()!=-1||u.getRawUserInfo()!=null||u.getRawQuery()!=null)return;
                String path=u.getRawPath();
                if(path==null||path.length()>140||path.contains("//")||!path.matches("/[A-Za-z0-9_/-][A-Za-z0-9._/-]*"))return;
                // Only ordinary visitor pages and static assets linked directly in the document.
                String lower=path.toLowerCase(Locale.ROOT);
                if(group==pages){
                    if(!lower.matches("/(?:[a-z]{2}/)?(?:about|about-us|contact|contact-us|menu|pricing|help|faq|support|products|services|features|blog|docs|news|events|careers|shop|store|locations|privacy|terms|status|community|downloads|donate|index)(?:[.]html?)?/?"))return;
                }else if(group==styles?!lower.endsWith(".css"):!lower.matches(".+[.](?:png|jpe?g|svg|webp|gif|avif)"))return;
                group.add(path);
            }catch(IllegalArgumentException ignored){}
        }
        Observation finish(int status,long expires,List<String> paths)throws Exception{
            Map<String,String> selected=new LinkedHashMap<>();
            if(!customBase){
                pages.stream().limit(3).forEach(p->selected.put(p,"Public page"));
                styles.stream().limit(1).forEach(p->selected.put(p,"Stylesheet"));
                images.stream().limit(2).forEach(p->selected.put(p,"Image"));
            }
            String visible=text.toString().strip().replaceAll("\\s+"," ");
            String digest=visible.isEmpty()?"":HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(visible.getBytes(UTF_8)));
            return new Observation(status,expires,paths,selected,digest);
        }
    }
    static String header(String block,String key){
        for(String line:block.split("\r\n"))
            if(line.regionMatches(true,0,key+":",0,key.length()+1))return line.substring(key.length()+1).strip().toLowerCase(Locale.ROOT);
        return "";
    }
    static byte[] body(InputStream input,String block,long deadline)throws IOException{
        int limit=196608;
        boolean chunked=header(block,"Transfer-Encoding").equals("chunked");
        String length=header(block,"Content-Length");
        int remaining=chunked||length.isEmpty()?limit:(int)Math.min(limit,Long.parseLong(length));
        var output=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];
        for(int index=0;index<512&&output.size()<limit&&System.nanoTime()<deadline;index++){
            if(chunked){
                StringBuilder line=new StringBuilder();
                int c;
                while((c=input.read())!='\n'){
                    if(c<0||line.length()>80||System.nanoTime()>deadline)throw new IOException();
                    line.append((char)c);
                }
                remaining=Integer.parseInt(line.toString().split(";",2)[0].strip(),16);
                if(remaining<=0)break;
            }
            while(remaining>0&&output.size()<limit&&System.nanoTime()<deadline){
                int n=input.read(buffer,0,Math.min(remaining,Math.min(limit-output.size(),buffer.length)));
                if(n<0)return output.toByteArray();
                output.write(buffer,0,n);
                remaining-=n;
            }
            if(!chunked||remaining>0)break;
            if(input.read()!='\r'||input.read()!='\n')throw new IOException();
        }
        return output.toByteArray();
    }
    static Observation inspect(URI home,int status,long expiry,String block,InputStream input,long deadline){
        var paths=published(block);
        var basic=new Observation(status,expiry,paths);
        if(!homepage(home)||status/100!=2||!header(block,"Content-Type").startsWith("text/html"))return basic;
        try{
            byte[] bytes=body(input,block,deadline);
            String encoding=header(block,"Content-Encoding");
            if(encoding.equals("gzip")){
                try(var zip=new java.util.zip.GZIPInputStream(new ByteArrayInputStream(bytes))){bytes=zip.readNBytes(196608);}
            }else if(!encoding.isEmpty()&&!encoding.equals("identity"))return basic;
            Homepage page=new Homepage(home);
            new ParserDelegator().parse(new InputStreamReader(new ByteArrayInputStream(bytes),UTF_8),page,true);
            return page.finish(status,expiry,paths);
        }catch(Exception|StackOverflowError ignored){return basic;}
    }
    static List<String> published(String headers){
        Set<String> paths=new LinkedHashSet<>();
        for(String line:headers.split("\r\n")){
            // Also accept an explicitly linked, same-site status resource.
            if(line.regionMatches(true,0,"Link:",0,5)){
                var status=java.util.regex.Pattern.compile(
                    "(?i)<(/[a-z0-9_/-]{1,95})>\\s*;\\s*rel\\s*=\\s*(?:\"status\"|status)")
                    .matcher(line.substring(5).strip());
                if(!status.matches())continue;
                line="PulseOps-Monitor:"+status.group(1);
            }
            if(!line.regionMatches(true,0,"PulseOps-Monitor:",0,17))continue;
            for(String part:line.substring(17).split(",")){
                String path=part.strip();
                if(path.length()<=96&&path.matches("/[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*"))
                    paths.add(path);
                if(paths.size()==4)return List.copyOf(paths);
            }
        }
        return List.copyOf(paths);
    }
    boolean enabled(String id){
        String source=get(id+"source");
        return source.isEmpty()||(!get(source+"paused").equals("yes")&&!maintenance(source)&&
            list(source+"published").contains(get(id+"target"))&&
            now()<Long.parseLong(db.getProperty(source+"lease","0")));
    }
    static String serviceName(URI service){
        String full=service.getHost()+service.getPath();
        return full.length()<=48?full:full.substring(0,20)+"..."+full.substring(full.length()-25);
    }
    void reconcile(String id,URI home,Observation result){
        var paths=new LinkedHashSet<>(result.paths());
        paths.addAll(result.resources().keySet());
        if(!result.digest().isEmpty()){
            String previous=get(id+"digest");
            if(!previous.isEmpty()&&!previous.equals(result.digest())){
                set(id+"changed",now());
                log(get(id)+" homepage text changed");
            }
            set(id+"digest",result.digest());
            set(id+"analyzed",now());
        }
        List<String> urls=paths.stream().map(path->home.resolve(path).toString()).toList();
        set(id+"published",String.join(",",urls));
        set(id+"lease",now()+num(id+"interval")*2000L+30000);
        int count=0;
        for(String url:urls){
            if(url.length()>256||list(id+"skip").contains(url))continue;
            if(list("ids").stream().anyMatch(m->get(m+"target").equals(url))){count++;continue;}
            if(list("ids").size()>=32)continue;
            URI service=URI.create(url);
            String kind=result.resources().getOrDefault(service.getPath(),"Published service");
            String name=serviceName(service);
            // Cap retained children, including withdrawn assets with saved incident history.
            if(list("ids").stream().filter(m->id.equals(get(m+"source"))).count()>=10)continue;
            targets.put(url,url);
            create(name,url,Math.max(300,num(id+"interval")),num(id+"threshold"),id);
            String child=list("ids").getFirst();
            set(child+"source",id);
            set(child+"kind",kind);
            count++;
        }
        set(id+"discovery",count==0?(urls.isEmpty()?"Homepage only":"No new checks available"):
            count+" linked check"+(count==1?"":"s")+" monitored");
    }
    int measure(String id,String target,String generation)throws Exception{
        if(!managed())return super.measure(id,target,generation);
        URI uri=endpoint(target);
        boolean discovered;
        synchronized(db){
            if(!list("ids").contains(id)||!enabled(id))return 0;
            discovered=!get(id+"source").isEmpty();
        }
        if(!homepage(uri)&&!discovered&&!target.equals(EXAMPLE)&&!verified(uri.getHost()))return 0;
        String stage="DNS";
        try{
            long dnsStart=System.nanoTime();
            var address=addressFor(uri.getHost());
            long dnsMs=(System.nanoTime()-dnsStart)/1000000;
            stage="Connection or TLS";
            Observation result=readSite(uri,address);
            synchronized(db){
                if(!generation.equals(get(id+"version"))||!list("ids").contains(id))return 0;
                set(id+"dnsMs",dnsMs);
                set(id+"transport","DNS and TLS passed");
                set(id+"expires",result.expires());
                if(homepage(uri)){
                    if(result.status()/100==2)reconcile(id,uri,result);
                    else set(id+"discovery","Discovery requires a successful homepage response");
                }
            }
            return result.status();
        }catch(Exception failure){
            synchronized(db){
                if(list("ids").contains(id)&&generation.equals(get(id+"version")))
                    set(id+"transport",stage+" check failed");
            }
            throw failure;
        }
    }
    Observation readSite(URI uri,InetAddress address)throws Exception{
        String host=uri.getHost();
        try(Socket socket=new Socket()){
            socket.connect(new InetSocketAddress(address,443),3000);
            socket.setSoTimeout(4000);
            var factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
            try(var tls=(SSLSocket)factory.createSocket(socket,host,443,true)){
                var params=tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(params);
                tls.startHandshake();
                tls.getOutputStream().write(("GET "+uri.getRawPath()+" HTTP/1.1\r\nUser-Agent: PulseOps/3.0 (public uptime check)\r\nAccept-Encoding: identity\r\nHost: "+host+"\r\nConnection: close\r\n\r\n").getBytes(UTF_8));
                long expiry=((java.security.cert.X509Certificate)tls.getSession().getPeerCertificates()[0]).getNotAfter().getTime();
                var input=new BufferedInputStream(tls.getInputStream());
                StringBuilder headers=new StringBuilder();
                long deadline=System.nanoTime()+4_000_000_000L;
                while(headers.length()<32768&&System.nanoTime()<deadline){
                    int c=input.read();
                    if(c<0)break;
                    headers.append((char)c);
                    int n=headers.length();
                    if(c=='\n'&&n>=4&&headers.substring(n-4).equals("\r\n\r\n"))break;
                }
                String block=headers.toString();
                if(block.length()<12||!block.substring(0,12).matches("HTTP/1[.][01] [1-5][0-9]{2}"))
                    throw new IOException("Invalid response");
                int status=Integer.parseInt(block.substring(9,12));
                return block.endsWith("\r\n\r\n")?inspect(uri,status,expiry,block,input,deadline):new Observation(status,expiry,List.of());
            }
        }
    }
}
