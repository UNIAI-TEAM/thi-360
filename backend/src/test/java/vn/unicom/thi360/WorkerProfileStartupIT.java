package vn.unicom.thi360;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Tiến trình chỉ có profile {@code worker} ({@code web-application-type: none}) phải khởi động được: đặc tả
 * 4.7 và số đo của worker cần nó (P2-D-90). Repo, CI và demo chạy {@code api,worker} chung nên lỗi cấu hình
 * chỉ dành cho web không lộ ở chỗ khác.
 */
class WorkerProfileStartupIT {

    @Test
    void workerOnlyProfileStartsWithoutWebServer() {
        try (ConfigurableApplicationContext worker = WorkerContexts.start(Map.of())) {
            assertThat(worker.isActive()).isTrue();
            assertThat(worker).isNotInstanceOf(WebServerApplicationContext.class);
        }
    }
}
