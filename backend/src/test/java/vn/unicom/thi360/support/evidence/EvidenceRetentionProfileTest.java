package vn.unicom.thi360.support.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.support.realtime.SupportSignals;

class EvidenceRetentionProfileTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EvidenceRetention.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(TransactionTemplate.class, () -> mock(TransactionTemplate.class))
            .withBean(EvidenceService.class, () -> mock(EvidenceService.class))
            .withBean(SupportSignals.class, () -> mock(SupportSignals.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void apiDoesNotStartTheRetentionJob() {
        runner.withInitializer(c -> c.getEnvironment().setActiveProfiles("api"))
                .run(c -> assertThat(c).doesNotHaveBean(EvidenceRetention.class));
    }

    @Test
    void workerRunsRetentionUnlessItHasBeenStoppedForRecovery() {
        var worker = runner.withInitializer(c -> c.getEnvironment().setActiveProfiles("worker"));
        worker.run(c -> assertThat(c).hasSingleBean(EvidenceRetention.class));
        worker.withPropertyValues("thi360.support.evidence.retention-enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(EvidenceRetention.class));
    }
}
