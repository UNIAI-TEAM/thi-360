package vn.unicom.thi360.notification.announcement.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.commerce.spi.ProductAudiencePort;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.notification.announcement.domain.Audience;

@Service
public class AudienceResolver {

    public static final int DEFAULT_BATCH_SIZE = 1000;

    private final StudentDirectory studentDirectory;
    private final ProductAudiencePort productAudiencePort;

    public AudienceResolver(StudentDirectory studentDirectory, ProductAudiencePort productAudiencePort) {
        this.studentDirectory = Objects.requireNonNull(studentDirectory);
        this.productAudiencePort = Objects.requireNonNull(productAudiencePort);
    }

    public int estimate(Audience audience) {
        return 0;
    }

    public List<UUID> resolve(Audience audience) {
        return List.of();
    }

    public void resolveInBatches(Audience audience, int batchSize, Consumer<List<UUID>> batchConsumer) {
    }
}
