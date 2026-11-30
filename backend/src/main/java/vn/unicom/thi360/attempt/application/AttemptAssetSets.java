package vn.unicom.thi360.attempt.application;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Asset set of each visible part: every asset id a learner may see through the part's in-scope
 * items (LT §7.3, F12). A part's items and their {@code in_scope} flags never change after the
 * part is generated, so the set is computed once from the database and kept in
 * {@link AttemptAssetSetStore} (spec R-6). A store that fails, returns garbage, or exceeds the
 * configured budget is ignored and the set is recomputed; nothing is ever allowed without a set.
 */
@Component
public class AttemptAssetSets {

    private static final Logger log = LoggerFactory.getLogger(AttemptAssetSets.class);

    // Redis cannot hold an empty set; every stored set carries this member so "no assets" is cacheable.
    private static final String PRESENT = "#";

    private static final Pattern ADMIN_ASSET_URL_PATTERN =
            Pattern.compile(
                    "/api/v1/admin/question-assets/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})",
                    Pattern.CASE_INSENSITIVE);

    private final AttemptAssetSetStore store;
    private final AttemptItemRepository attemptItemRepository;
    private final QuestionSourcePort questionSourcePort;
    private final TransactionTemplate readOnlyTx;
    private final AttemptAssetProperties properties;
    private final Clock clock;
    private final ExecutorService storeCalls = Executors.newVirtualThreadPerTaskExecutor();

    public AttemptAssetSets(
            AttemptAssetSetStore store,
            AttemptItemRepository attemptItemRepository,
            QuestionSourcePort questionSourcePort,
            PlatformTransactionManager transactionManager,
            AttemptAssetProperties properties,
            Clock clock) {
        this.store = store;
        this.attemptItemRepository = attemptItemRepository;
        this.questionSourcePort = questionSourcePort;
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
        this.properties = properties;
        this.clock = clock;
    }

    @PreDestroy
    void shutdown() {
        storeCalls.shutdownNow();
    }

    /** Asset set of every given part; each part must be {@code OPEN} or {@code CLOSED}. */
    public Map<UUID, Set<UUID>> forVisibleParts(Attempt attempt, List<AttemptPart> visibleParts) {
        List<UUID> partIds = new ArrayList<>(visibleParts.size());
        for (AttemptPart part : visibleParts) {
            if (part.getState() != PartState.OPEN && part.getState() != PartState.CLOSED) {
                throw new IllegalArgumentException("asset sets exist only for visible parts");
            }
            partIds.add(part.getId());
        }

        Optional<Map<UUID, Set<String>>> stored = bounded(() -> store.read(attempt.getId(), partIds));
        Map<UUID, Set<UUID>> sets = new HashMap<>();
        List<UUID> unusable = new ArrayList<>();
        List<UUID> absent = new ArrayList<>();
        for (UUID partId : partIds) {
            Set<String> members = stored.map(found -> found.get(partId)).orElse(null);
            Optional<Set<UUID>> decoded = members == null ? Optional.empty() : decode(members);
            if (decoded.isPresent()) {
                sets.put(partId, decoded.get());
            } else {
                unusable.add(partId);
                if (stored.isPresent() && members == null) {
                    absent.add(partId);
                }
            }
        }
        if (unusable.isEmpty()) {
            return sets;
        }

        Map<UUID, Set<UUID>> computed = readOnlyTx.execute(status -> compute(attempt.getId(), unusable));
        sets.putAll(computed);
        Duration ttl = setTtl(attempt);
        if (!absent.isEmpty() && ttl != null) {
            bounded(
                    () -> {
                        for (UUID partId : absent) {
                            store.write(attempt.getId(), partId, encode(computed.get(partId)), ttl);
                        }
                        return Boolean.TRUE;
                    });
        }
        return sets;
    }

    private Duration setTtl(Attempt attempt) {
        if (attempt.getDeadlineAt() == null) {
            return properties.setTtlWithoutDeadline();
        }
        Duration ttl = Duration.between(clock.instant(), attempt.getDeadlineAt().plus(Duration.ofHours(1)));
        return ttl.toMillis() > 0 ? ttl : null;
    }

    private <T> Optional<T> bounded(Supplier<T> storeCall) {
        Future<T> call = storeCalls.submit(storeCall::get);
        try {
            return Optional.ofNullable(call.get(properties.cacheTimeout().toMillis(), TimeUnit.MILLISECONDS));
        } catch (InterruptedException ex) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (TimeoutException | ExecutionException | RuntimeException ex) {
            call.cancel(true);
            log.warn("Attempt asset-set cache unavailable, using database: {}", ex.toString());
            return Optional.empty();
        }
    }

    private static Set<String> encode(Set<UUID> assetIds) {
        Set<String> members = new HashSet<>(assetIds.size() + 1);
        members.add(PRESENT);
        for (UUID assetId : assetIds) {
            members.add(assetId.toString());
        }
        return members;
    }

    private static Optional<Set<UUID>> decode(Set<String> members) {
        if (!members.contains(PRESENT)) {
            return Optional.empty();
        }
        Set<UUID> assetIds = new HashSet<>(members.size());
        for (String member : members) {
            if (PRESENT.equals(member)) {
                continue;
            }
            try {
                assetIds.add(UUID.fromString(member));
            } catch (IllegalArgumentException | NullPointerException ex) {
                return Optional.empty();
            }
        }
        return Optional.of(assetIds);
    }

    private Map<UUID, Set<UUID>> compute(UUID attemptId, List<UUID> partIds) {
        Map<UUID, Set<UUID>> sets = new HashMap<>();
        for (UUID partId : partIds) {
            sets.put(partId, new HashSet<>());
        }
        List<AttemptItem> partItems =
                attemptItemRepository.findByAttemptIdAndPartIdInOrderByPartIdAscOrdAsc(attemptId, partIds);
        if (partItems.isEmpty()) {
            return sets;
        }

        Map<UUID, AttemptItem> itemsById = new HashMap<>(partItems.size() * 2);
        Set<UUID> parentsWithChildren = new HashSet<>();
        Set<UUID> parentsWithInScopeChildren = new HashSet<>();
        for (AttemptItem item : partItems) {
            itemsById.put(item.getId(), item);
            if (item.getParentItemId() != null) {
                parentsWithChildren.add(item.getParentItemId());
                if (item.isInScope()) {
                    parentsWithInScopeChildren.add(item.getParentItemId());
                }
            }
        }

        List<AttemptItem> visibleItems =
                partItems.stream()
                        .filter(
                                item ->
                                        isItemStudentVisible(
                                                item,
                                                itemsById,
                                                parentsWithChildren,
                                                parentsWithInScopeChildren))
                        .toList();
        if (visibleItems.isEmpty()) {
            return sets;
        }

        Map<VersionKey, JsonNode> snapshots = loadSnapshots(visibleItems, itemsById);
        for (AttemptItem item : visibleItems) {
            JsonNode snapshot =
                    snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
            if (snapshot != null) {
                collectStudentVisibleAssets(item.getQuestionType(), snapshot, sets.get(item.getPartId()));
            }
        }
        return sets;
    }

    private static boolean isItemStudentVisible(
            AttemptItem item,
            Map<UUID, AttemptItem> itemsById,
            Set<UUID> parentsWithChildren,
            Set<UUID> parentsWithInScopeChildren) {
        if (!item.isInScope()) {
            return false;
        }
        if (item.getParentItemId() != null) {
            AttemptItem parent = itemsById.get(item.getParentItemId());
            if (parent != null && !parent.isInScope()) {
                return false;
            }
        }
        if (item.getQuestionType() == QuestionType.QUESTION_SET
                && parentsWithChildren.contains(item.getId())
                && !parentsWithInScopeChildren.contains(item.getId())) {
            return false;
        }
        return true;
    }

    private Map<VersionKey, JsonNode> loadSnapshots(
            List<AttemptItem> visibleItems, Map<UUID, AttemptItem> itemsById) {
        Set<VersionKey> keys = new LinkedHashSet<>();
        for (AttemptItem item : visibleItems) {
            keys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        }

        Map<VersionKey, JsonNode> map = new LinkedHashMap<>();
        loadVersionsInto(keys, map);

        Set<UUID> missingParentItemIds = new LinkedHashSet<>();
        Set<VersionKey> parentKeys = new LinkedHashSet<>();
        for (AttemptItem item : visibleItems) {
            VersionKey key = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
            if (!map.containsKey(key) && item.getParentItemId() != null) {
                AttemptItem parent = itemsById.get(item.getParentItemId());
                if (parent != null) {
                    parentKeys.add(
                            new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
                } else {
                    missingParentItemIds.add(item.getParentItemId());
                }
            }
        }
        if (!missingParentItemIds.isEmpty()) {
            for (AttemptItem parent : attemptItemRepository.findAllById(missingParentItemIds)) {
                parentKeys.add(
                        new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
            }
        }
        if (!parentKeys.isEmpty()) {
            loadVersionsInto(parentKeys, map);
        }
        return map;
    }

    private void loadVersionsInto(Set<VersionKey> keys, Map<VersionKey, JsonNode> map) {
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            map.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    String idText = child.path("id").asText(null);
                    if (idText != null && !idText.isBlank()) {
                        try {
                            map.putIfAbsent(
                                    new VersionKey(
                                            UUID.fromString(idText.trim()),
                                            version.key().versionNo()),
                                    child);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
            }
        }
    }

    private static void collectStudentVisibleAssets(
            QuestionType questionType, JsonNode snapshot, Set<UUID> out) {
        extractHtmlAssetIds(snapshot.path("content").asText(null), out);

        JsonNode attachments = snapshot.path("attachmentIds");
        if (attachments.isArray()) {
            for (JsonNode att : attachments) {
                addUuid(att.asText(null), out);
            }
        }

        JsonNode body = snapshot.path("body");
        if (body.isMissingNode() || body.isNull() || questionType == null) {
            return;
        }
        // Only student-visible body fields: never solution, gradingGuide, rubric, sampleAnswer,
        // commonMistakes, blanks[].answers, or children[].solution.
        switch (questionType) {
            case SINGLE_CHOICE, MULTIPLE_CHOICE -> collectArrayFieldHtml(body, "options", "content", out);
            case SHORT_ANSWER -> extractHtmlAssetIds(body.path("inputHint").asText(null), out);
            case CLOZE, QUESTION_SET -> extractHtmlAssetIds(body.path("passage").asText(null), out);
            case TRUE_FALSE -> collectArrayFieldHtml(body, "statements", "content", out);
            case MATCHING -> {
                collectArrayFieldHtml(body, "left", "content", out);
                collectArrayFieldHtml(body, "right", "content", out);
            }
            case ESSAY -> {
                // Intentionally empty: gradingGuide, rubric, and sampleAnswer are confidential.
            }
        }
    }

    private static void collectArrayFieldHtml(
            JsonNode body, String arrayField, String htmlField, Set<UUID> out) {
        JsonNode array = body.path(arrayField);
        if (!array.isArray()) {
            return;
        }
        for (JsonNode elem : array) {
            extractHtmlAssetIds(elem.path(htmlField).asText(null), out);
        }
    }

    private static void extractHtmlAssetIds(String html, Set<UUID> out) {
        if (html == null || html.isBlank()) {
            return;
        }
        String lower = html.toLowerCase(Locale.ROOT);
        if (!lower.contains("data-asset-id")
                && !lower.contains("/api/v1/admin/question-assets/")) {
            return;
        }
        Document doc = Jsoup.parseBodyFragment(html);
        for (Element el : doc.select("[data-asset-id]")) {
            addUuid(el.attr("data-asset-id"), out);
        }
        for (Element element : doc.body().getAllElements()) {
            for (Attribute attr : element.attributes()) {
                Matcher attrMatcher = ADMIN_ASSET_URL_PATTERN.matcher(attr.getValue());
                while (attrMatcher.find()) {
                    addUuid(attrMatcher.group(1), out);
                }
            }
        }
        Matcher matcher = ADMIN_ASSET_URL_PATTERN.matcher(html);
        while (matcher.find()) {
            addUuid(matcher.group(1), out);
        }
    }

    private static void addUuid(String raw, Set<UUID> out) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        try {
            out.add(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException ignored) {
        }
    }
}
