package vn.unicom.thi360.notification.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.coyote.http2.Http2Protocol;

final class EmbeddedPushHttpServer implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    record CapturedRequest(String method, String path, Map<String, String> headers, String body) {}

    record ScriptedResponse(int status, Map<String, String> headers, String body) {
        static ScriptedResponse okJson(String body) {
            return new ScriptedResponse(200, Map.of("Content-Type", "application/json"), body);
        }

        static ScriptedResponse statusJson(int status, String body) {
            return new ScriptedResponse(status, Map.of("Content-Type", "application/json"), body);
        }
    }

    private final Tomcat tomcat;
    private final Path baseDir;
    private final CopyOnWriteArrayList<CapturedRequest> requests = new CopyOnWriteArrayList<>();
    private volatile Function<CapturedRequest, ScriptedResponse> handler =
            req -> ScriptedResponse.okJson("{}");

    EmbeddedPushHttpServer() throws Exception {
        this.baseDir = Files.createTempDirectory("thi360-push-t4-srv-");
        this.tomcat = new Tomcat();
        tomcat.setBaseDir(baseDir.toString());

        Connector connector = new Connector("org.apache.coyote.http11.Http11NioProtocol");
        connector.setPort(0);
        connector.setProperty("address", "127.0.0.1");
        connector.setProperty("maxHttpHeaderSize", "16384");
        connector.addUpgradeProtocol(new Http2Protocol());
        tomcat.setConnector(connector);

        Context context = tomcat.addContext("", baseDir.toString());
        Tomcat.addServlet(context, "mock", new HttpServlet() {
            @Override
            protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                Map<String, String> headers = new LinkedHashMap<>();
                for (String name : Collections.list(req.getHeaderNames())) {
                    headers.put(name.toLowerCase(Locale.ROOT), req.getHeader(name));
                }
                String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                CapturedRequest captured = new CapturedRequest(req.getMethod(), req.getRequestURI(), headers, body);
                requests.add(captured);

                ScriptedResponse scripted = handler.apply(captured);
                resp.setStatus(scripted.status());
                for (Map.Entry<String, String> entry : scripted.headers().entrySet()) {
                    resp.setHeader(entry.getKey(), entry.getValue());
                }
                if (scripted.body() != null) {
                    resp.getOutputStream().write(scripted.body().getBytes(StandardCharsets.UTF_8));
                }
            }
        });
        context.addServletMappingDecoded("/*", "mock");
        tomcat.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + tomcat.getConnector().getLocalPort();
    }

    void setHandler(Function<CapturedRequest, ScriptedResponse> handler) {
        this.handler = handler;
    }

    List<CapturedRequest> requests() {
        return List.copyOf(requests);
    }

    void clearRequests() {
        requests.clear();
    }

    @Override
    public void close() throws Exception {
        try {
            tomcat.stop();
            tomcat.destroy();
        } finally {
            deleteRecursively(baseDir);
        }
    }

    static Path writeEcP256KeyFile(Path path) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair keyPair = generator.generateKeyPair();
        Files.writeString(path, toPkcs8Pem(keyPair.getPrivate()), StandardCharsets.UTF_8);
        return path;
    }

    static Path writeServiceAccountFile(Path path, String projectId, String tokenUri) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", "service_account");
        json.put("project_id", projectId);
        json.put("private_key_id", "test-key-t4");
        json.put("private_key", toPkcs8Pem(keyPair.getPrivate()));
        json.put("client_email", "push-t4@example.invalid");
        json.put("token_uri", tokenUri);
        Files.writeString(path, MAPPER.writeValueAsString(json), StandardCharsets.UTF_8);
        return path;
    }

    private static String toPkcs8Pem(PrivateKey privateKey) {
        String encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(privateKey.getEncoded());
        String dashes = "-".repeat(5);
        return dashes + "BEGIN PRIVATE KEY" + dashes + "\n"
                + encoded + "\n"
                + dashes + "END PRIVATE KEY" + dashes + "\n";
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            List<Path> paths = stream.sorted((a, b) -> b.compareTo(a)).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }
}
