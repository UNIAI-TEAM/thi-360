package vn.unicom.thi360.reporting.export;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("worker")
@ConditionalOnProperty(name="thi360.reporting.export.scheduling-enabled",havingValue="true",matchIfMissing=true)
class ExportWorker {
    private final ReportExports jobs;
    ExportWorker(ReportExports jobs) {this.jobs=jobs;}
    @Scheduled(fixedDelayString="${thi360.reporting.export.poll-ms:5000}")
    void work() {jobs.runOne();}
    @Scheduled(fixedDelayString="${thi360.reporting.export.cleanup-ms:5000}")
    void cleanup() {jobs.cleanOne();}
}
