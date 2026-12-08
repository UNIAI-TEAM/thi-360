package nativefixture;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.security.interfaces.ECPublicKey;
import java.time.*;
import java.util.*;
import javax.net.ssl.*;
import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
import org.springframework.core.io.ClassPathResource;
import vn.unicom.thi360.Thi360Application;
import vn.unicom.thi360.shared.config.*;
import vn.unicom.thi360.shared.security.*;
import vn.unicom.thi360.identity.application.*;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;

/** Standalone test bootstrap, outside component scan and both shipping artifacts. */
@Configuration(proxyBeanMethods=false)
public class NativeFixture {
    static String env(String k){return Objects.requireNonNull(System.getenv(k),k);}
    static boolean interop(){return "1".equals(System.getenv("HT_LEASE_INTEROP"));}
    static Set<String> allowedLearners(){
        if(!interop())return Set.of("student01","student02");
        String a=env("HT_A_USER"), b=env("HT_B_USER");
        if(!a.matches("support-a\\.[a-f0-9]{12}")||!b.matches("support-b\\.[a-f0-9]{12}"))throw new IllegalArgumentException();
        return Set.of(a,b);
    }
    final Set<String> learners=allowedLearners();
    static final String login="/api/v1/auth/mobile/login", refresh="/api/v1/auth/mobile/refresh";
    static final String audience="thi360:intake-client:v1", appId="vn.unicom.thi360";
    /** The fixture operator enrolls distinct keys. The request cannot choose its channel. */
    static final class Peer {
        final VerifiedIntakeChannel channel;
        final int port;
        final ECKey issuer, holder;
        final X509Certificate cert;
        final String issuerId, binding;
        Peer(VerifiedIntakeChannel channel, int port, Path enrolledCert) throws Exception {
            this.channel=channel; this.port=port;
            try(var in=Files.newInputStream(enrolledCert)){
                cert=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);
            }
            cert.checkValidity();
            if (!(cert.getPublicKey() instanceof ECPublicKey ec) || !Curve.P_256.equals(Curve.forECParameterSpec(ec.getParams())))
                throw new CertificateException("Expected an enrolled P-256 key");
            holder=new ECKey.Builder(Curve.P_256,ec).build();
            issuer=new ECKeyGenerator(Curve.P_256).generate();
            issuerId="fixture:"+channel.name().toLowerCase(Locale.ROOT)+":"+UUID.randomUUID();
            binding=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                String.join("\0",channel.name(),issuerId,appId,holder.computeThumbprint().toString()).getBytes(StandardCharsets.UTF_8)));
        }
        ClientAuthority authority(){return new ClientAuthority(channel,issuerId,appId,issuer.toPublicJWK());}
    }
    static boolean withIos(){return System.getenv("HT_IOS_CERT")!=null;}
    static final class WithIos implements Condition {
        @Override public boolean matches(ConditionContext context,org.springframework.core.type.AnnotatedTypeMetadata metadata){return withIos();}
    }
    final Peer android, ios;
    final Instant deadline=Instant.parse(env("FILE_FIXTURE_EXPIRES_AT"));
    public NativeFixture() throws Exception {
        if(!"uni3030-web-positive-r1".equals(env("COMPOSE_PROJECT_NAME")) ||
           !"api,worker,dev,e2e".equals(env("SPRING_PROFILES_ACTIVE")) ||
           !"127.0.0.1".equals(env("SERVER_ADDRESS")) || !"23106".equals(env("SERVER_PORT")) ||
           !"jdbc:postgresql://127.0.0.1:23108/thi360".equals(env("THI360_DB_URL")) ||
           !deadline.isAfter(Instant.now()) || deadline.isAfter(Instant.now().plusSeconds(3600)))
            throw new IllegalStateException("Expected disposable loopback stack");
        android=new Peer(VerifiedIntakeChannel.ANDROID,23841,Path.of(env("DEVICE_CERT")));
        if(withIos()){
            if(!interop())throw new IllegalStateException("iOS peer requires the isolated web/native run");
            ios=new Peer(VerifiedIntakeChannel.IOS,23842,Path.of(env("HT_IOS_CERT")));
            if(android.holder.computeThumbprint().equals(ios.holder.computeThumbprint()))
                throw new CertificateException("Native devices must have distinct enrolled keys");
        }else{ios=null;}
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=0)throw new IllegalArgumentException();
        var components=new ArrayList<Class<?>>(List.of(Thi360Application.class,NativeFixture.class,Class.forName("filefixture.PositiveFileConfiguration")));
        if(interop())components.add(Class.forName("policyfixture.NativeWebPeer"));
        new SpringApplication(components.toArray(Class<?>[]::new)).run();
        Files.writeString(Path.of("device-ready"),"ready",StandardOpenOption.CREATE_NEW);
    }
    @Bean ClientAuthority enrolledAuthority(){return android.authority();}
    @Bean @Conditional(WithIos.class) ClientAuthority enrolledIosAuthority(){return ios.authority();}
    @Bean @Primary OpsChannelPolicy testPolicy(){
        var e=new StandardEnvironment();
        e.getPropertySources().remove("systemProperties");e.getPropertySources().remove("systemEnvironment");
        e.getPropertySources().addFirst(new MapPropertySource("test",Map.of("thi360.operations.intake.android.enabled","true","thi360.operations.intake.android.version","fixture-1",
            "thi360.operations.intake.ios.enabled",Boolean.toString(ios!=null),"thi360.operations.intake.ios.version","fixture-1",
            "thi360.operations.intake.web.enabled",Boolean.toString(interop()),"thi360.operations.intake.web.version","fixture-1")));
        return new OpsChannelPolicy(e,Clock.systemUTC(),new ClassPathResource("ops-policy/fixture-publications.json"));
    }
    @Bean(destroyMethod="close") AutoCloseable deviceIssuer(UserAccountRepository users,SessionStore sessions,ClientChallenges challenges)throws Exception{
        return listen(android,users,sessions,challenges);
    }
    @Bean(destroyMethod="close") @Conditional(WithIos.class)
    AutoCloseable iosIssuer(UserAccountRepository users,SessionStore sessions,ClientChallenges challenges)throws Exception{
        return listen(ios,users,sessions,challenges);
    }
    private AutoCloseable listen(Peer peer,UserAccountRepository users,SessionStore sessions,ClientChallenges challenges)throws Exception{
        var keys=KeyStore.getInstance("PKCS12");
        char[] password=env("DEVICE_TLS_PASSWORD").toCharArray();
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        try(var in=Files.newInputStream(Path.of(env("DEVICE_TLS_STORE")))){keys.load(in,password);km.init(keys,password);}
        finally {Arrays.fill(password,'\0');}
        var pin=new X509TrustManager(){
            public void checkClientTrusted(X509Certificate[] chain,String alg)throws CertificateException{
                if(chain==null || chain.length!=1 || !peer.cert.equals(chain[0]))throw new CertificateException("Unenrolled device");
                chain[0].checkValidity();
            }
            public void checkServerTrusted(X509Certificate[] chain,String alg)throws CertificateException{throw new CertificateException();}
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[]{peer.cert};}
        };
        var tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),new TrustManager[]{pin},null);
        var server=HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),peer.port),4);
        server.setHttpsConfigurator(new HttpsConfigurator(tls){
            public void configure(HttpsParameters p){var params=tls.getDefaultSSLParameters();params.setProtocols(new String[]{"TLSv1.2"});params.setNeedClientAuth(true);p.setSSLParameters(params);}
        });
        var mapper=new ObjectMapper();
        server.createContext("/presentation",request->{
            try(request){
                try{
                    if(!deadline.isAfter(Instant.now()) || !"POST".equals(request.getRequestMethod()) ||
                       !"/presentation".equals(request.getRequestURI().toString()) ||
                       !peer.cert.equals(((HttpsExchange)request).getSSLSession().getPeerCertificates()[0]))throw new IllegalArgumentException();
                    byte[] body=request.getRequestBody().readNBytes(1025);
                    if(body.length>1024)throw new IllegalArgumentException();
                    var data=mapper.readTree(body);String method=data.path("method").asText(),path=data.path("path").asText(),sid="";
                    UUID owner;
                    if(login.equals(path) && method.equals("POST")){
                        String user=data.path("identifier").asText();
                        if(!learners.contains(user))throw new IllegalArgumentException();
                        owner=users.findActiveByUsernameNormalized(user).orElseThrow().getId();
                    }else{
                        if(!(refresh.equals(path)&&method.equals("POST")) &&
                           !(Set.of("PUT","POST","HEAD","GET","DELETE").contains(method) &&
                               path.matches("/api/v1/me/support/[a-zA-Z0-9_:/-]{1,220}") && !path.contains("//")))
                            throw new IllegalArgumentException();
                        sid=data.path("sid").asText();UUID.fromString(sid);
                        var session=sessions.findSession(sid).orElseThrow();
                        if(session.realm()!=Realm.APP || session.channel()!=LoginChannel.MOBILE ||
                           !peer.binding.equals(session.clientBinding()))throw new IllegalArgumentException();
                        owner=session.userId();
                        if(!learners.contains(users.findById(owner).orElseThrow().getUsernameNormalized()))throw new IllegalArgumentException();
                    }
                    var claims=new JWTClaimsSet.Builder().issuer(peer.issuerId).subject(appId).audience(audience)
                        .claim("channel",peer.channel.name()).claim("owner",owner.toString()).claim("sid",sid)
                        .claim("method",method).claim("path",path).claim("holder",peer.holder.toJSONObject())
                        .jwtID(challenges.issue().toString()).expirationTime(Date.from(Instant.now().plusSeconds(30))).build();
                    var token=new SignedJWT(new JWSHeader(JWSAlgorithm.ES256),claims);
                    token.sign(new ECDSASigner(peer.issuer));byte[] raw=token.serialize().getBytes(StandardCharsets.US_ASCII);
                    request.getResponseHeaders().set("Cache-Control","no-store");
                    request.sendResponseHeaders(200,raw.length);request.getResponseBody().write(raw);
                }catch(Exception denied){request.sendResponseHeaders(403,-1);}
            }
        });
        server.start();return ()->server.stop(0);
    }
}
