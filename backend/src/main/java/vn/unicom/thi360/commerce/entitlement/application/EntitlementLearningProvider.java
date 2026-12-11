package vn.unicom.thi360.commerce.entitlement.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.entitlement.access.domain.ExamAccessState;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository;
import vn.unicom.thi360.commerce.entitlement.access.infrastructure.ExamAccessReadRepository.ProductRef;
import vn.unicom.thi360.commerce.entitlement.domain.Entitlement;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementSource;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementRepository;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.StudentLearningProvider;

/**
 * The {@code entitlements} part of the learning profile (plan B1: one provider bean per module; the attempt
 * module supplies {@code attempts}). Batch-resolves exam code and name from {@code commerce.storefront_product}
 * with fallback to {@link PublishedExamPort#findServing(UUID)} for exams absent from the storefront projection.
 * An account without any entitlement returns {@link StudentLearningData#empty()}.
 */
@Component
public class EntitlementLearningProvider implements StudentLearningProvider {

    private static final Logger log = LoggerFactory.getLogger(EntitlementLearningProvider.class);

    private record ExamSummary(String code, String name) {
    }

    private final EntitlementRepository entitlementRepository;
    private final ExamAccessReadRepository examAccessReadRepository;
    private final PublishedExamPort publishedExamPort;
    private final ObjectMapper objectMapper;

    public EntitlementLearningProvider(
            EntitlementRepository entitlementRepository,
            ExamAccessReadRepository examAccessReadRepository,
            PublishedExamPort publishedExamPort,
            ObjectMapper objectMapper) {
        this.entitlementRepository = Objects.requireNonNull(entitlementRepository);
        this.examAccessReadRepository = Objects.requireNonNull(examAccessReadRepository);
        this.publishedExamPort = Objects.requireNonNull(publishedExamPort);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Override
    @Transactional(readOnly = true)
    public StudentLearningData loadForUser(UUID userId) {
        if (userId == null) {
            return StudentLearningData.empty();
        }
        List<Entitlement> entitlements = entitlementRepository.findByUserIdOrderByCreatedAtAscIdAsc(userId);
        if (entitlements.isEmpty()) {
            return StudentLearningData.empty();
        }

        Map<UUID, ExamSummary> examsById = resolveExamSummaries(entitlements);
        Map<UUID, List<Entitlement>> groupedByExam = new LinkedHashMap<>();
        for (Entitlement entitlement : entitlements) {
            groupedByExam
                    .computeIfAbsent(entitlement.getExamId(), ignored -> new ArrayList<>())
                    .add(entitlement);
        }
        List<EntitlementItem> items = new ArrayList<>(groupedByExam.size());
        for (Map.Entry<UUID, List<Entitlement>> entry : groupedByExam.entrySet()) {
            UUID examId = entry.getKey();
            List<Entitlement> group = entry.getValue();
            Entitlement first = group.getFirst();
            int attemptsTotal = 0;
            int attemptsUsed = 0;
            int attemptsReserved = 0;
            int attemptsRevoked = 0;
            int attemptsLeft = 0;
            for (Entitlement entitlement : group) {
                attemptsTotal += entitlement.getAttemptsTotal();
                attemptsUsed += entitlement.getAttemptsUsed();
                attemptsReserved += entitlement.getAttemptsReserved();
                attemptsRevoked += entitlement.getAttemptsRevoked();
                attemptsLeft += Math.max(0, entitlement.attemptsLeft());
            }
            ExamSummary summary = examsById.get(examId);
            items.add(new EntitlementItem(
                    first.getId(),
                    examId,
                    summary == null ? null : summary.code(),
                    summary == null ? null : summary.name(),
                    mapSource(first.getSource()),
                    attemptsTotal,
                    attemptsUsed,
                    attemptsReserved,
                    attemptsRevoked,
                    attemptsLeft,
                    computeStatus(attemptsUsed, attemptsReserved, attemptsRevoked, attemptsLeft)));
        }
        return new StudentLearningData(true, items, List.of(), List.of());
    }

    private Map<UUID, ExamSummary> resolveExamSummaries(List<Entitlement> entitlements) {
        Set<UUID> distinctExamIds = new LinkedHashSet<>(entitlements.size());
        for (Entitlement entitlement : entitlements) {
            if (entitlement.getExamId() != null) {
                distinctExamIds.add(entitlement.getExamId());
            }
        }
        if (distinctExamIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, ExamSummary> resolved = new HashMap<>(distinctExamIds.size() * 2);
        List<ProductRef> products = examAccessReadRepository.findProductsByExamIds(distinctExamIds);
        for (ProductRef product : products) {
            if (product.examId() != null && !resolved.containsKey(product.examId())) {
                resolved.put(
                        product.examId(),
                        new ExamSummary(nonBlankOrNull(product.code()), extractCardName(product.card())));
            }
        }

        for (UUID examId : distinctExamIds) {
            ExamSummary existing = resolved.get(examId);
            if (existing != null && existing.code() != null && existing.name() != null) {
                continue;
            }
            publishedExamPort.findServing(examId)
                    .map(PublishedExamPort.ServingExam::version)
                    .ifPresent(version -> resolved.put(
                            examId,
                            new ExamSummary(
                                    existing != null && existing.code() != null
                                            ? existing.code()
                                            : nonBlankOrNull(version.code()),
                                    existing != null && existing.name() != null
                                            ? existing.name()
                                            : nonBlankOrNull(version.name()))));
        }
        return resolved;
    }

    private String extractCardName(String cardJson) {
        if (cardJson == null || cardJson.isBlank()) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.readTree(cardJson);
            JsonNode nameNode = tree.path("name");
            if (nameNode.isTextual()) {
                return nonBlankOrNull(nameNode.asText());
            }
            return null;
        } catch (JsonProcessingException ex) {
            log.debug("Could not extract name from storefront_product.card JSON", ex);
            return null;
        }
    }

    private static String nonBlankOrNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static EntitlementLearningSource mapSource(EntitlementSource source) {
        return switch (source) {
            case PURCHASE -> EntitlementLearningSource.PURCHASE;
            case CLASS -> EntitlementLearningSource.CLASS;
        };
    }

    private static EntitlementLearningStatus computeStatus(
            int attemptsUsed, int attemptsReserved, int attemptsRevoked, int attemptsLeft) {
        ExamAccessState accessState = ExamAccessState.of(true, attemptsLeft, attemptsReserved > 0, false);
        return switch (accessState) {
            case IN_PROGRESS -> EntitlementLearningStatus.IN_USE;
            case CAN_START -> EntitlementLearningStatus.ACTIVE;
            case EXHAUSTED, CHECKING, NONE ->
                    attemptsUsed == 0 && attemptsRevoked > 0
                            ? EntitlementLearningStatus.REVOKED
                            : EntitlementLearningStatus.EXHAUSTED;
        };
    }
}
