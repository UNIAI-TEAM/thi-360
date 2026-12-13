package vn.unicom.thi360.notification.announcement.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
        Objects.requireNonNull(audience, "audience must not be null");
        return switch (audience) {
            case Audience.AllStudents ignored -> Math.toIntExact(studentDirectory.countActiveStudents());
            case Audience.Buyers b -> resolveBuyers(b).size();
            case Audience.Selected s -> studentDirectory.retainActiveStudents(s.userIds()).size();
        };
    }

    public List<UUID> resolve(Audience audience) {
        List<UUID> resolved = new ArrayList<>();
        resolveInBatches(audience, DEFAULT_BATCH_SIZE, resolved::addAll);
        return List.copyOf(resolved);
    }

    public void resolveInBatches(Audience audience, int batchSize, Consumer<List<UUID>> batchConsumer) {
        Objects.requireNonNull(audience, "audience must not be null");
        Objects.requireNonNull(batchConsumer, "batchConsumer must not be null");
        int effectiveBatch = Math.max(1, batchSize);

        switch (audience) {
            case Audience.AllStudents ignored -> {
                UUID cursor = null;
                while (true) {
                    List<UUID> page = studentDirectory.activeStudentIdsAfter(cursor, effectiveBatch);
                    if (page.isEmpty()) {
                        break;
                    }
                    batchConsumer.accept(page);
                    cursor = page.getLast();
                    if (page.size() < effectiveBatch) {
                        break;
                    }
                }
            }
            case Audience.Buyers b -> emitInBatches(resolveBuyers(b), effectiveBatch, batchConsumer);
            case Audience.Selected s -> {
                Set<UUID> active = studentDirectory.retainActiveStudents(s.userIds());
                List<UUID> ordered = s.userIds().stream()
                        .distinct()
                        .filter(active::contains)
                        .toList();
                emitInBatches(ordered, effectiveBatch, batchConsumer);
            }
        }
    }

    private List<UUID> resolveBuyers(Audience.Buyers buyers) {
        List<UUID> candidates = productAudiencePort.buyerIds(buyers.productType(), buyers.productId());
        if (candidates.isEmpty()) {
            return List.of();
        }
        Set<UUID> active = studentDirectory.retainActiveStudents(candidates);
        return candidates.stream().filter(active::contains).toList();
    }

    private static void emitInBatches(List<UUID> ids, int batchSize, Consumer<List<UUID>> consumer) {
        for (int start = 0; start < ids.size(); start += batchSize) {
            consumer.accept(ids.subList(start, Math.min(start + batchSize, ids.size())));
        }
    }
}
