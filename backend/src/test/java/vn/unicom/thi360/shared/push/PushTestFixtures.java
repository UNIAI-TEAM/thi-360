package vn.unicom.thi360.shared.push;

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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.coyote.http2.Http2Protocol;

final class PushTestFixtures {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PushTestFixtures() {}

    static String randomToken() {
        return "test-token-" + UUID.randomUUID();
    }

    static KeyPair generateEcP256KeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    static String toPkcs8Pem(PrivateKey privateKey) {
        String encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(privateKey.getEncoded());
        String dashes = "-".repeat(5);
        return dashes + "BEGIN PRIVATE KEY" + dashes + "\n"
                + encoded + "\n"
                + dashes + "END PRIVATE KEY" + dashes + "\n";
    }

    static Path writeEcP256KeyFile(Path path, KeyPair keyPair) throws IOException {
        Files.writeString(path, toPkcs8Pem(keyPair.getPrivate()), StandardCharsets.UTF_8);
        return path;
    }

    static Path writeServiceAccountFile(
            Path path, String projectId, String clientEmail, String tokenUri, KeyPair rsaKeyPair)
            throws IOException {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", "service_account");
        json.put("project_id", projectId);
        json.put("private_key_id", "test-key-id-01");
        json.put("private_key", toPkcs8Pem(rsaKeyPair.getPrivate()));
        json.put("client_email", clientEmail);
        json.put("token_uri", tokenUri);
        Files.writeString(path, MAPPER.writeValueAsString(json), StandardCharsets.UTF_8);
        return path;
    }

    static final class StepClock extends Clock {
        private final AtomicReference<Instant> current;

        StepClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(now -> now.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    record CapturedRequest(
            String protocol, String method, String path, Map<String, String> headers, String body) {
        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        @Override
        public String toString() {
            return "CapturedRequest[protocol=" + protocol + ", method=" + method + "]";
        }
    }

    record ScriptedResponse(
            int status, Map<String, String> headers, String body, long delayMillis, long bodyDelayMillis) {
        static ScriptedResponse okJson(String body) {
            return new ScriptedResponse(200, Map.of("Content-Type", "application/json"), body, 0, 0);
        }

        static ScriptedResponse statusJson(int status, String body) {
            return new ScriptedResponse(status, Map.of("Content-Type", "application/json"), body, 0, 0);
        }

        static ScriptedResponse statusJson(int status, Map<String, String> extraHeaders, String body) {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/json");
            headers.putAll(extraHeaders);
            return new ScriptedResponse(status, headers, body, 0, 0);
        }

        static ScriptedResponse delayed(int status, String body, long delayMillis) {
            return new ScriptedResponse(status, Map.of("Content-Type", "application/json"), body, delayMillis, 0);
        }

        static ScriptedResponse delayedBody(int status, String body, long bodyDelayMillis) {
            return new ScriptedResponse(
                    status, Map.of("Content-Type", "application/json"), body, 0, bodyDelayMillis);
        }

        static ScriptedResponse delayedBody(
                int status, Map<String, String> extraHeaders, String body, long bodyDelayMillis) {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/json");
            headers.putAll(extraHeaders);
            return new ScriptedResponse(status, headers, body, 0, bodyDelayMillis);
        }
    }

    static final class EmbeddedH2cServer implements AutoCloseable {

        private final Tomcat tomcat;
        private final Path baseDir;
        private final List<CapturedRequest> requests = new CopyOnWriteArrayList<>();
        private volatile Function<CapturedRequest, ScriptedResponse> handler =
                req -> ScriptedResponse.okJson("{}");

        EmbeddedH2cServer() throws Exception {
            this.baseDir = Files.createTempDirectory("thi360-push-tomcat-");
            this.tomcat = new Tomcat();
            tomcat.setBaseDir(baseDir.toString());

            Connector connector = new Connector("org.apache.coyote.http11.Http11NioProtocol");
            connector.setPort(0);
            connector.setProperty("address", "127.0.0.1");
            connector.setProperty("maxHttpHeaderSize", "16384");
            connector.addUpgradeProtocol(new Http2Protocol());
            tomcat.setConnector(connector);

            Context context = tomcat.addContext("", baseDir.toString());
            Tomcat.addServlet(context, "mockPush", new HttpServlet() {
                @Override
                protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                    Map<String, String> headers = new LinkedHashMap<>();
                    for (String name : Collections.list(req.getHeaderNames())) {
                        headers.put(name.toLowerCase(Locale.ROOT), req.getHeader(name));
                    }
                    String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    CapturedRequest captured =
                            new CapturedRequest(req.getProtocol(), req.getMethod(), req.getRequestURI(), headers, body);
                    requests.add(captured);

                    ScriptedResponse scripted = handler.apply(captured);
                    if (scripted.delayMillis() > 0) {
                        try {
                            Thread.sleep(scripted.delayMillis());
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    resp.setStatus(scripted.status());
                    for (Map.Entry<String, String> entry : scripted.headers().entrySet()) {
                        resp.setHeader(entry.getKey(), entry.getValue());
                    }
                    byte[] bytes = scripted.body() == null
                            ? new byte[0]
                            : scripted.body().getBytes(StandardCharsets.UTF_8);
                    if (scripted.bodyDelayMillis() > 0) {
                        resp.flushBuffer();
                        if (bytes.length > 1) {
                            resp.getOutputStream().write(bytes, 0, 1);
                            resp.flushBuffer();
                        }
                        try {
                            Thread.sleep(scripted.bodyDelayMillis());
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        try {
                            if (bytes.length > 1) {
                                resp.getOutputStream().write(bytes, 1, bytes.length - 1);
                            } else if (bytes.length == 1) {
                                resp.getOutputStream().write(bytes);
                            }
                            resp.flushBuffer();
                        } catch (IOException ignored) {
                        }
                    } else {
                        resp.getOutputStream().write(bytes);
                    }
                }
            });
            context.addServletMappingDecoded("/*", "mockPush");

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

        @Override
        public void close() throws Exception {
            try {
                tomcat.stop();
                tomcat.destroy();
            } finally {
                deleteRecursively(baseDir);
            }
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
}
