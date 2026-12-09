package vn.unicom.thi360.attempt.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.application.AttemptReviewSupport.ReviewGate;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetMeta;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort.Attachment;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Service
public class ExplanationSourceAdapter implements ExplanationSourcePort {

    private static final Pattern ADMIN_ASSET_URL_PATTERN = Pattern.compile(
            "(?:https?://[^/\"'\\s<>]+)?/api/v1/admin/question-assets/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:/content)?",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> EXCLUDED_GRADING_KEYS = Set.of("comment", "criteria", "exactFraction");

    private final AttemptRepository attemptRepository;
    private final AttemptPartRepository attemptPartRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final QuestionSourcePort questionSourcePort;
    private final QuestionAttachmentPort questionAttachmentPort;
    private final QuestionAssetContentPort questionAssetContentPort;
    private final ObjectMapper objectMapper;

    public ExplanationSourceAdapter(
            AttemptRepository attemptRepository,
            AttemptPartRepository attemptPartRepository,
            AttemptItemRepository attemptItemRepository,
            QuestionSourcePort questionSourcePort,
            QuestionAttachmentPort questionAttachmentPort,
            QuestionAssetContentPort questionAssetContentPort,
            ObjectMapper objectMapper) {
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.attemptPartRepository = Objects.requireNonNull(attemptPartRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.questionAttachmentPort = Objects.requireNonNull(questionAttachmentPort);
        this.questionAssetContentPort = Objects.requireNonNull(questionAssetContentPort);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AttemptView> loadAttempt(UUID owner, UUID attemptId) {
        if (owner == null || attemptId == null) {
            return Optional.empty();
        }
        Optional<Attempt> attemptOpt = attemptRepository.findByIdAndUserId(attemptId, owner);
        if (attemptOpt.isEmpty()) {
            return Optional.empty();
        }
        Attempt attempt = attemptOpt.get();
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        List<AttemptItem> allItems = loadItemsInPaperOrder(attemptId, parts);
        ReviewGate gate = AttemptReviewSupport.evaluateReviewGate(attempt, allItems);
        if (!(gate instanceof ReviewGate.Reviewable reviewable)) {
            return Optional.of(new AttemptView(attemptId, false, List.of()));
        }
        List<ExplanationSource> sources = buildSources(attempt, allItems, reviewable.visibleItems());
        return Optional.of(new AttemptView(attemptId, true, sources));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ExplanationSource> load(UUID owner, UUID attemptId, UUID itemId) {
        if (owner == null || attemptId == null || itemId == null) {
            return Optional.empty();
        }
        Optional<Attempt> attemptOpt = attemptRepository.findByIdAndUserId(attemptId, owner);
        if (attemptOpt.isEmpty()) {
            return Optional.empty();
        }
        Attempt attempt = attemptOpt.get();
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId);
        List<AttemptItem> allItems = loadItemsInPaperOrder(attemptId, parts);
        ReviewGate gate = AttemptReviewSupport.evaluateReviewGate(attempt, allItems);
        if (!(gate instanceof ReviewGate.Reviewable reviewable)) {
            return Optional.empty();
        }
        Optional<AttemptItem> target = reviewable.visibleItems().stream()
                .filter(i -> itemId.equals(i.getId()))
                .findFirst();
        if (target.isEmpty()) {
            return Optional.empty();
        }
        List<ExplanationSource> sources = buildSources(attempt, allItems, List.of(target.get()));
        return sources.isEmpty() ? Optional.empty() : Optional.of(sources.getFirst());
    }

    private List<ExplanationSource> buildSources(
            Attempt attempt, List<AttemptItem> allItems, List<AttemptItem> targetItems) {
        if (targetItems.isEmpty()) {
            return List.of();
        }
        Map<UUID, AttemptItem> allById = new HashMap<>(allItems.size() * 2);
        for (AttemptItem item : allItems) {
            allById.put(item.getId(), item);
        }

        // Include parent items so AttemptReviewSupport.loadSnapshots always loads parent passages even for single-child queries.
        List<AttemptItem> snapshotTargets = new ArrayList<>(targetItems.size() * 2);
        Set<UUID> addedIds = new HashSet<>();
        for (AttemptItem item : targetItems) {
            if (addedIds.add(item.getId())) {
                snapshotTargets.add(item);
            }
            if (item.getParentItemId() != null) {
                AttemptItem parent = allById.get(item.getParentItemId());
                if (parent != null && addedIds.add(parent.getId())) {
                    snapshotTargets.add(parent);
                }
            }
        }

        Map<VersionKey, JsonNode> snapshots = AttemptReviewSupport.loadSnapshots(
                snapshotTargets, allById, attemptItemRepository, questionSourcePort);

        Set<VersionKey> versionKeys = new LinkedHashSet<>();
        for (AttemptItem item : snapshotTargets) {
            versionKeys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        }
        Map<UUID, String> questionCodes = loadQuestionCodes(versionKeys);
        Map<VersionKey, List<Attachment>> attachmentsByVersion = versionKeys.isEmpty()
                ? Map.of()
                : questionAttachmentPort.attachments(versionKeys, false);

        Map<UUID, Optional<AssetMeta>> assetMetaCache = new HashMap<>();
        boolean faultedAttempt = attempt.getFaultFlag() != null && !attempt.getFaultFlag().isBlank();

        List<ExplanationSource> result = new ArrayList<>(targetItems.size());
        for (AttemptItem item : targetItems) {
            VersionKey itemKey = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
            JsonNode snapshot = snapshots.get(itemKey);
            AttemptItem parent = item.getParentItemId() != null ? allById.get(item.getParentItemId()) : null;
            JsonNode parentSnapshot = parent != null
                    ? snapshots.get(new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()))
                    : null;

            Eligibility eligibility = computeEligibility(faultedAttempt, item);
            Outcome outcome = mapOutcome(item.getOutcome());
            String code = questionCodes.get(item.getQuestionId());

            if (eligibility == Eligibility.HIDDEN || snapshot == null) {
                result.add(new ExplanationSource(
                        attempt.getId(),
                        item.getId(),
                        attempt.getUserId(),
                        item.getQuestionId(),
                        item.getQuestionVersionNo(),
                        code,
                        item.getQuestionType(),
                        Eligibility.HIDDEN,
                        outcome,
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        null,
                        canonicalizeAnswer(item.getAnswer()),
                        canonicalizeGradingDetail(item.getGradingDetail()),
                        List.of()));
                continue;
            }

            result.add(buildEligibleSource(
                    attempt,
                    item,
                    snapshot,
                    parent,
                    parentSnapshot,
                    code,
                    outcome,
                    attachmentsByVersion,
                    assetMetaCache));
        }
        return result;
    }

    private ExplanationSource buildEligibleSource(
            Attempt attempt,
            AttemptItem item,
            JsonNode snapshot,
            AttemptItem parent,
            JsonNode parentSnapshot,
            String questionCode,
            Outcome outcome,
            Map<VersionKey, List<Attachment>> attachmentsByVersion,
            Map<UUID, Optional<AssetMeta>> assetMetaCache) {
        List<SourceAsset> assets = new ArrayList<>();
        Set<AssetKey> seenAssets = new LinkedHashSet<>();

        String parentPassageHtml = extractParentPassageHtml(parentSnapshot);
        if (parentPassageHtml != null) {
            collectInlineImages(parentPassageHtml, AssetPlace.PARENT_PASSAGE, null, assets, seenAssets, assetMetaCache);
        }
        if (parent != null) {
            VersionKey parentKey = new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo());
            collectAttachments(
                    parentKey,
                    parentSnapshot,
                    AssetPlace.PARENT_ATTACHMENT,
                    attachmentsByVersion,
                    assets,
                    seenAssets,
                    assetMetaCache);
        }

        JsonNode body = snapshot.path("body");
        String contentHtml = textOrNull(snapshot, "content");
        String clozePassage = item.getQuestionType() == QuestionType.CLOZE ? textOrNull(body, "passage") : null;
        String stemHtml = joinHtmlBlocks(contentHtml, clozePassage);
        if (stemHtml != null) {
            collectInlineImages(stemHtml, AssetPlace.STEM, null, assets, seenAssets, assetMetaCache);
        }

        VersionKey itemKey = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
        collectAttachments(
                itemKey, snapshot, AssetPlace.ATTACHMENT, attachmentsByVersion, assets, seenAssets, assetMetaCache);

        List<OptionItem> options = List.of();
        List<StatementItem> statements = List.of();
        List<ClozeBlankItem> blanks = List.of();
        List<MatchingSideItem> matchingLeft = List.of();
        List<MatchingSideItem> matchingRight = List.of();
        List<MatchingPairItem> matchingPairs = List.of();
        List<String> expectedShortAnswers = List.of();
        String studentShortAnswer = null;

        switch (item.getQuestionType()) {
            case SINGLE_CHOICE, MULTIPLE_CHOICE -> {
                options = buildOrderedOptions(item, body);
                for (OptionItem option : options) {
                    collectInlineImages(
                            option.contentHtml(), AssetPlace.OPTION, option.label(), assets, seenAssets, assetMetaCache);
                }
            }
            case TRUE_FALSE -> {
                statements = buildStatements(item, body);
                for (StatementItem stmt : statements) {
                    collectInlineImages(
                            stmt.contentHtml(), AssetPlace.STATEMENT, stmt.label(), assets, seenAssets, assetMetaCache);
                }
            }
            case CLOZE -> blanks = buildClozeBlanks(item, body);
            case MATCHING -> {
                matchingLeft = buildMatchingLeft(body);
                matchingRight = buildOrderedMatchingRight(item, body);
                for (MatchingSideItem left : matchingLeft) {
                    collectInlineImages(
                            left.contentHtml(), AssetPlace.MATCHING_LEFT, left.label(), assets, seenAssets, assetMetaCache);
                }
                for (MatchingSideItem right : matchingRight) {
                    collectInlineImages(
                            right.contentHtml(),
                            AssetPlace.MATCHING_RIGHT,
                            right.label(),
                            assets,
                            seenAssets,
                            assetMetaCache);
                }
                matchingPairs = buildMatchingPairs(item, body, matchingLeft, matchingRight);
            }
            case SHORT_ANSWER -> {
                expectedShortAnswers = readStringList(body.path("answers"));
                if (item.getAnswer() instanceof AnswerValue.ShortAnswer sa) {
                    studentShortAnswer = sa.text();
                }
            }
            case ESSAY, QUESTION_SET -> {}
        }

        String solutionHtml = textOrNull(snapshot, "solution");
        if (solutionHtml != null && !solutionHtml.isBlank()) {
            collectInlineImages(solutionHtml, AssetPlace.SOLUTION, null, assets, seenAssets, assetMetaCache);
        }

        return new ExplanationSource(
                attempt.getId(),
                item.getId(),
                attempt.getUserId(),
                item.getQuestionId(),
                item.getQuestionVersionNo(),
                questionCode,
                item.getQuestionType(),
                Eligibility.ELIGIBLE,
                outcome,
                parentPassageHtml,
                stemHtml,
                solutionHtml,
                options,
                statements,
                blanks,
                matchingLeft,
                matchingRight,
                matchingPairs,
                expectedShortAnswers,
                studentShortAnswer,
                canonicalizeAnswer(item.getAnswer()),
                canonicalizeGradingDetail(item.getGradingDetail()),
                assets);
    }

    private static Eligibility computeEligibility(boolean faultedAttempt, AttemptItem item) {
        if (faultedAttempt) {
            return Eligibility.HIDDEN;
        }
        if (item.getQuestionType() == QuestionType.ESSAY || item.getQuestionType() == QuestionType.QUESTION_SET) {
            return Eligibility.HIDDEN;
        }
        if (item.getOutcome() == null || item.getOutcome() == ItemOutcome.PENDING_REVIEW) {
            return Eligibility.HIDDEN;
        }
        return Eligibility.ELIGIBLE;
    }

    private static Outcome mapOutcome(ItemOutcome outcome) {
        if (outcome == null) {
            return null;
        }
        return Outcome.valueOf(outcome.name());
    }

    private Map<UUID, String> loadQuestionCodes(Set<VersionKey> keys) {
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> codes = new HashMap<>();
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            if (version == null) {
                continue;
            }
            if (version.code() != null && !version.code().isBlank()) {
                codes.put(version.key().questionId(), version.code());
            }
            if (version.childCodes() != null) {
                version.childCodes().forEach((childId, childCode) -> {
                    if (childId != null && childCode != null && !childCode.isBlank()) {
                        codes.putIfAbsent(childId, childCode);
                    }
                });
            }
        }
        return codes;
    }

    private List<OptionItem> buildOrderedOptions(AttemptItem item, JsonNode body) {
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        JsonNode optionsNode = body.path("options");
        if (optionsNode.isArray()) {
            for (JsonNode opt : optionsNode) {
                String id = textOrNull(opt, "id");
                if (id != null) {
                    byId.put(id, opt);
                }
            }
        }
        List<JsonNode> ordered = reorderById(byId, item.getOptionOrder());
        Set<String> chosenIds = new HashSet<>();
        if (item.getAnswer() instanceof AnswerValue.SingleChoice sc && sc.optionId() != null) {
            chosenIds.add(sc.optionId());
        } else if (item.getAnswer() instanceof AnswerValue.MultipleChoice mc && mc.optionIds() != null) {
            chosenIds.addAll(mc.optionIds());
        }
        List<OptionItem> result = new ArrayList<>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            JsonNode opt = ordered.get(i);
            String id = textOrNull(opt, "id");
            String label = optionLetter(i);
            String content = textOrNull(opt, "content");
            boolean correct = opt.path("correct").asBoolean(false);
            boolean chosen = id != null && chosenIds.contains(id);
            result.add(new OptionItem(id, label, content, correct, chosen));
        }
        return result;
    }

    private List<StatementItem> buildStatements(AttemptItem item, JsonNode body) {
        JsonNode stmtsNode = body.path("statements");
        if (!stmtsNode.isArray()) {
            return List.of();
        }
        Map<String, Boolean> chosenById =
                item.getAnswer() instanceof AnswerValue.TrueFalse tf && tf.statements() != null
                        ? tf.statements()
                        : Map.of();
        Map<String, Boolean> matchedById = new HashMap<>();
        Map<String, Object> detail = item.getGradingDetail();
        if (detail != null && detail.get("statementResults") instanceof List<?> rawResults) {
            for (Object entry : rawResults) {
                if (entry instanceof Map<?, ?> map && map.get("id") != null) {
                    matchedById.put(map.get("id").toString(), Boolean.TRUE.equals(map.get("matched")));
                }
            }
        }
        List<StatementItem> result = new ArrayList<>(stmtsNode.size());
        int index = 0;
        for (JsonNode stmt : stmtsNode) {
            String id = textOrNull(stmt, "id");
            String label = lowerLetter(index++);
            String content = textOrNull(stmt, "content");
            Boolean expected = stmt.has("answer") && !stmt.get("answer").isNull()
                    ? stmt.get("answer").asBoolean()
                    : null;
            Boolean chosen = id != null ? chosenById.get(id) : null;
            Boolean matched = id != null && matchedById.containsKey(id)
                    ? matchedById.get(id)
                    : (chosen != null && expected != null ? chosen.equals(expected) : null);
            result.add(new StatementItem(id, label, content, expected, chosen, matched));
        }
        return result;
    }

    private List<ClozeBlankItem> buildClozeBlanks(AttemptItem item, JsonNode body) {
        JsonNode blanksNode = body.path("blanks");
        if (!blanksNode.isArray()) {
            return List.of();
        }
        Map<String, String> studentBlanks =
                item.getAnswer() instanceof AnswerValue.Cloze cloze && cloze.blanks() != null
                        ? cloze.blanks()
                        : Map.of();
        Map<String, String> outcomeById = new HashMap<>();
        Map<String, Object> detail = item.getGradingDetail();
        if (detail != null && detail.get("blankResults") instanceof List<?> rawResults) {
            for (Object entry : rawResults) {
                if (entry instanceof Map<?, ?> map && map.get("id") != null && map.get("outcome") != null) {
                    outcomeById.put(map.get("id").toString(), map.get("outcome").toString());
                }
            }
        }
        List<ClozeBlankItem> result = new ArrayList<>(blanksNode.size());
        int index = 0;
        for (JsonNode blank : blanksNode) {
            String id = textOrNull(blank, "id");
            String label = String.valueOf(++index);
            List<String> expectedAnswers = readStringList(blank.path("answers"));
            String studentAnswer = id != null ? studentBlanks.get(id) : null;
            String blankOutcome = id != null ? outcomeById.get(id) : null;
            result.add(new ClozeBlankItem(id, label, expectedAnswers, studentAnswer, blankOutcome));
        }
        return result;
    }

    private List<MatchingSideItem> buildMatchingLeft(JsonNode body) {
        JsonNode leftNode = body.path("left");
        if (!leftNode.isArray()) {
            return List.of();
        }
        List<MatchingSideItem> list = new ArrayList<>(leftNode.size());
        int index = 0;
        for (JsonNode node : leftNode) {
            String id = textOrNull(node, "id");
            list.add(new MatchingSideItem(id, String.valueOf(++index), textOrNull(node, "content")));
        }
        return list;
    }

    private List<MatchingSideItem> buildOrderedMatchingRight(AttemptItem item, JsonNode body) {
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        JsonNode rightNode = body.path("right");
        if (rightNode.isArray()) {
            for (JsonNode node : rightNode) {
                String id = textOrNull(node, "id");
                if (id != null) {
                    byId.put(id, node);
                }
            }
        }
        List<JsonNode> ordered = reorderById(byId, item.getOptionOrder());
        List<MatchingSideItem> list = new ArrayList<>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            JsonNode node = ordered.get(i);
            list.add(new MatchingSideItem(textOrNull(node, "id"), lowerLetter(i), textOrNull(node, "content")));
        }
        return list;
    }

    private List<MatchingPairItem> buildMatchingPairs(
            AttemptItem item,
            JsonNode body,
            List<MatchingSideItem> leftItems,
            List<MatchingSideItem> rightItems) {
        Map<String, String> rightLabelById = new HashMap<>();
        for (MatchingSideItem r : rightItems) {
            if (r.id() != null) {
                rightLabelById.put(r.id(), r.label());
            }
        }
        Map<String, String> expectedRightIdByLeftId = new HashMap<>();
        JsonNode pairsNode = body.path("pairs");
        if (pairsNode.isArray()) {
            for (JsonNode pair : pairsNode) {
                String leftId = textOrNull(pair, "leftId");
                String rightId = textOrNull(pair, "rightId");
                if (leftId != null && rightId != null) {
                    expectedRightIdByLeftId.put(leftId, rightId);
                }
            }
        }
        Map<String, String> chosenRightIdByLeftId =
                item.getAnswer() instanceof AnswerValue.Matching m && m.pairs() != null
                        ? m.pairs()
                        : Map.of();
        Map<String, Boolean> matchedByLeftId = new HashMap<>();
        Map<String, Object> detail = item.getGradingDetail();
        if (detail != null && detail.get("pairResults") instanceof List<?> rawPairs) {
            for (Object entry : rawPairs) {
                if (entry instanceof Map<?, ?> map && map.get("leftId") != null) {
                    matchedByLeftId.put(map.get("leftId").toString(), Boolean.TRUE.equals(map.get("matched")));
                }
            }
        }

        List<MatchingPairItem> result = new ArrayList<>(leftItems.size());
        for (MatchingSideItem left : leftItems) {
            String leftId = left.id();
            String expectedRightId = leftId != null ? expectedRightIdByLeftId.get(leftId) : null;
            String chosenRightId = leftId != null ? chosenRightIdByLeftId.get(leftId) : null;
            String expectedLabel = expectedRightId != null ? rightLabelById.get(expectedRightId) : null;
            String chosenLabel = chosenRightId != null ? rightLabelById.get(chosenRightId) : null;
            Boolean matched = leftId != null && matchedByLeftId.containsKey(leftId)
                    ? matchedByLeftId.get(leftId)
                    : (chosenRightId != null && expectedRightId != null
                            ? chosenRightId.equals(expectedRightId)
                            : null);
            result.add(new MatchingPairItem(left.label(), expectedLabel, chosenLabel, matched));
        }
        return result;
    }

    private void collectInlineImages(
            String html,
            AssetPlace place,
            String placeLabel,
            List<SourceAsset> out,
            Set<AssetKey> seen,
            Map<UUID, Optional<AssetMeta>> assetMetaCache) {
        if (html == null || html.isBlank()) {
            return;
        }
        String lower = html.toLowerCase(Locale.ROOT);
        if (!lower.contains("data-asset-id") && !lower.contains("/api/v1/admin/question-assets/")) {
            return;
        }
        Document doc = Jsoup.parseBodyFragment(html);
        List<UUID> ids = new ArrayList<>();
        for (Element img : doc.select("img[data-asset-id]")) {
            UUID id = parseUuidOrNull(img.attr("data-asset-id"));
            if (id != null) {
                ids.add(id);
            }
        }
        for (Element el : doc.body().getAllElements()) {
            for (Attribute attr : el.attributes()) {
                Matcher matcher = ADMIN_ASSET_URL_PATTERN.matcher(attr.getValue());
                while (matcher.find()) {
                    UUID id = parseUuidOrNull(matcher.group(1));
                    if (id != null) {
                        ids.add(id);
                    }
                }
            }
        }
        for (UUID assetId : ids) {
            if (seen.add(new AssetKey(assetId, place, placeLabel))) {
                String mime = lookupMeta(assetId, assetMetaCache)
                        .map(AssetMeta::mime)
                        .filter(m -> m != null && !m.isBlank())
                        .orElse("image/unknown");
                out.add(new SourceAsset(assetId, place, placeLabel, mime));
            }
        }
    }

    private void collectAttachments(
            VersionKey key,
            JsonNode snapshot,
            AssetPlace place,
            Map<VersionKey, List<Attachment>> attachmentsByVersion,
            List<SourceAsset> out,
            Set<AssetKey> seen,
            Map<UUID, Optional<AssetMeta>> assetMetaCache) {
        List<Attachment> resolved = attachmentsByVersion.get(key);
        Set<UUID> resolvedIds = new HashSet<>();
        if (resolved != null) {
            for (Attachment att : resolved) {
                if (att == null || att.id() == null) {
                    continue;
                }
                resolvedIds.add(att.id());
                if (seen.add(new AssetKey(att.id(), place, null))) {
                    out.add(new SourceAsset(att.id(), place, null, att.mime()));
                }
            }
        }
        if (snapshot == null) {
            return;
        }
        JsonNode attachmentIds = snapshot.path("attachmentIds");
        if (!attachmentIds.isArray()) {
            return;
        }
        for (JsonNode node : attachmentIds) {
            UUID assetId = parseUuidOrNull(node.isTextual() ? node.asText() : textOrNull(node, "id"));
            if (assetId == null || resolvedIds.contains(assetId)) {
                continue;
            }
            if (seen.add(new AssetKey(assetId, place, null))) {
                String mime = lookupMeta(assetId, assetMetaCache)
                        .map(AssetMeta::mime)
                        .orElse(textOrNull(node, "mime"));
                out.add(new SourceAsset(assetId, place, null, mime));
            }
        }
    }

    private Optional<AssetMeta> lookupMeta(UUID assetId, Map<UUID, Optional<AssetMeta>> cache) {
        return cache.computeIfAbsent(assetId, questionAssetContentPort::findMeta);
    }

    private List<AttemptItem> loadItemsInPaperOrder(UUID attemptId, List<AttemptPart> parts) {
        List<AttemptItem> items =
                new ArrayList<>(attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attemptId));
        Map<UUID, Integer> partOrdById = new HashMap<>(parts.size());
        for (AttemptPart part : parts) {
            partOrdById.put(part.getId(), part.getOrd());
        }
        items.sort(Comparator
                .comparingInt((AttemptItem i) -> partOrdById.getOrDefault(i.getPartId(), Integer.MAX_VALUE))
                .thenComparingInt(AttemptItem::getOrd));
        return items;
    }

    private String canonicalizeAnswer(AnswerValue answer) {
        if (answer == null) {
            return "";
        }
        JsonNode tree = objectMapper.valueToTree(answer);
        return writeCanonicalJson(sortJson(tree));
    }

    private String canonicalizeGradingDetail(Map<String, Object> gradingDetail) {
        if (gradingDetail == null || gradingDetail.isEmpty()) {
            return "";
        }
        Map<String, Object> filtered = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : gradingDetail.entrySet()) {
            if (entry.getKey() != null && !EXCLUDED_GRADING_KEYS.contains(entry.getKey())) {
                filtered.put(entry.getKey(), entry.getValue());
            }
        }
        if (filtered.isEmpty()) {
            return "";
        }
        JsonNode tree = objectMapper.valueToTree(filtered);
        return writeCanonicalJson(sortJson(tree));
    }

    private String writeCanonicalJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to canonicalize JSON", ex);
        }
    }

    private static JsonNode sortJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return JsonNodeFactory.instance.nullNode();
        }
        if (node.isObject()) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            TreeMap<String, JsonNode> map = new TreeMap<>();
            node.properties().forEach(e -> map.put(e.getKey(), sortJson(e.getValue())));
            map.forEach(sorted::set);
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode arr = JsonNodeFactory.instance.arrayNode(node.size());
            for (JsonNode child : node) {
                arr.add(sortJson(child));
            }
            return arr;
        }
        return node;
    }

    private static String extractParentPassageHtml(JsonNode parentSnapshot) {
        if (parentSnapshot == null || parentSnapshot.isMissingNode() || parentSnapshot.isNull()) {
            return null;
        }
        String parentContent = textOrNull(parentSnapshot, "content");
        String parentPassage = textOrNull(parentSnapshot.path("body"), "passage");
        return joinHtmlBlocks(parentContent, parentPassage);
    }

    private static String joinHtmlBlocks(String first, String second) {
        boolean hasFirst = first != null && !first.isBlank();
        boolean hasSecond = second != null && !second.isBlank();
        if (hasFirst && hasSecond) {
            return first + "\n" + second;
        }
        if (hasFirst) {
            return first;
        }
        if (hasSecond) {
            return second;
        }
        return null;
    }

    private static <T> List<T> reorderById(Map<String, T> byId, List<String> order) {
        if (byId.isEmpty()) {
            return List.of();
        }
        if (order == null || order.isEmpty()) {
            return List.copyOf(byId.values());
        }
        List<T> ordered = new ArrayList<>(byId.size());
        Set<String> seen = new HashSet<>(byId.size());
        for (String id : order) {
            T val = byId.get(id);
            if (val != null && seen.add(id)) {
                ordered.add(val);
            }
        }
        for (Map.Entry<String, T> entry : byId.entrySet()) {
            if (seen.add(entry.getKey())) {
                ordered.add(entry.getValue());
            }
        }
        return ordered;
    }

    private static List<String> readStringList(JsonNode arrayNode) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> list = new ArrayList<>(arrayNode.size());
        for (JsonNode n : arrayNode) {
            if (n.isTextual()) {
                list.add(n.asText());
            }
        }
        return list;
    }

    private static String optionLetter(int index) {
        return String.valueOf((char) ('A' + (index % 26)));
    }

    private static String lowerLetter(int index) {
        return String.valueOf((char) ('a' + (index % 26)));
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private record AssetKey(UUID assetId, AssetPlace place, String placeLabel) {}
}
