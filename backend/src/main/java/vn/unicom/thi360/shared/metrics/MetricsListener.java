package vn.unicom.thi360.shared.metrics;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cổng số đo riêng {@code THI360_METRICS_PORT} của API và worker (D-9, AC-41, AC-42): máy chủ HTTP
 * của JDK, ngoài Spring MVC, Spring Security và actuator; chỉ {@code GET /metrics}. Worker chạy
 * {@code web-application-type: none} nên không thể dùng cổng quản trị của actuator.
 */
public final class MetricsListener {

    /** Đúng khi {@code thi360.metrics.port} có giá trị; biến rỗng hay không đặt thì không mở cổng. */
    static final String PORT_SET = "!'${thi360.metrics.port:}'.isBlank()";

    static final String PATH = "/metrics";
    private static final String CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";
    private static final Logger log = LoggerFactory.getLogger(MetricsListener.class);

    private final HttpServer server;

    MetricsListener(int port, PrometheusMeterRegistry registry) {
        try {
            this.server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (IOException ex) {
            throw new UncheckedIOException(
                    "Không mở được cổng số đo THI360_METRICS_PORT=" + port + ": " + ex.getMessage(), ex);
        }
        server.createContext("/", exchange -> handle(exchange, registry));
    }

    void start() {
        server.start();
    }

    void stop() {
        server.stop(0);
    }

    private static void handle(HttpExchange exchange, PrometheusMeterRegistry registry) throws IOException {
        try (exchange) {
            if (!PATH.equals(exchange.getRequestURI().getRawPath())) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            byte[] body;
            try {
                body = registry.scrape(CONTENT_TYPE).getBytes(StandardCharsets.UTF_8);
            } catch (RuntimeException ex) {
                // HttpServer nuốt ngoại lệ của handler và cắt kết nối không trả lời; ghi lại để thấy nguyên nhân.
                log.error("Metrics scrape failed", ex);
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", CONTENT_TYPE);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnExpression(PORT_SET)
    static class ListenerConfiguration {

        @Bean(initMethod = "start", destroyMethod = "stop")
        MetricsListener metricsListener(
                @Value("${thi360.metrics.port}") int port, PrometheusMeterRegistry registry) {
            return new MetricsListener(port, registry);
        }
    }
}
