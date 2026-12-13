package vn.unicom.thi360.attempt.application.essay;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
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
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiState;
import vn.unicom.thi360.attempt.domain.grading.GradingAccessPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemAccess;
import vn.unicom.thi360.attempt.domain.grading.RubricScale;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.EssayDraftSourcePort;
import vn.unicom.thi360.attempt.spi.ManualRunGate;
import vn.unicom.thi360.attempt.spi.SourceCriterion;
import vn.unicom.thi360.attempt.spi.SourceMedia;
import vn.unicom.thi360.exam.spi.ExamAiSettingsPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetMeta;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort.Attachment;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;

@Service
public class EssayDraftSourceAdapter implements EssayDraftSourcePort {

    private static final Pattern ADMIN_ASSET_URL_PATTERN = Pattern.compile(
            "(?:https?://[^/\"'\\s<>]+)?/api/v1/admin/question-assets/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:/content)?",
            Pattern.CASE_INSENSITIVE);

    private final AttemptItemRepository attemptItemRepository;
    private final AttemptRepository attemptRepository;
    private final EssayGradeRepository essayGradeRepository;
    private final EssayAiDraftRepository essayAiDraftRepository;
    private final EssayAssignmentRepository essayAssignmentRepository;
    private final QuestionSourcePort questionSourcePort;
    private final QuestionAttachmentPort questionAttachmentPort;
    private final QuestionAssetContentPort questionAssetContentPort;
    private final ExamAiSettingsPort examAiSettingsPort;
    private final CurrentUserProvider currentUserProvider;

    public EssayDraftSourceAdapter(
            AttemptItemRepository attemptItemRepository,
            AttemptRepository attemptRepository,
            EssayGradeRepository essayGradeRepository,
            EssayAiDraftRepository essayAiDraftRepository,
            EssayAssignmentRepository essayAssignmentRepository,
            QuestionSourcePort questionSourcePort,
            QuestionAttachmentPort questionAttachmentPort,
            QuestionAssetContentPort questionAssetContentPort,
            ExamAiSettingsPort examAiSettingsPort,
            CurrentUserProvider currentUserProvider) {
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.essayGradeRepository = Objects.requireNonNull(essayGradeRepository);
        this.essayAiDraftRepository = Objects.requireNonNull(essayAiDraftRepository);
        this.essayAssignmentRepository = Objects.requireNonNull(essayAssignmentRepository);
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.questionAttachmentPort = Objects.requireNonNull(questionAttachmentPort);
        this.questionAssetContentPort = Objects.requireNonNull(questionAssetContentPort);
        this.examAiSettingsPort = Objects.requireNonNull(examAiSettingsPort);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EssayDraftSource> load(UUID itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        AttemptItem item = attemptItemRepository.findById(itemId).orElse(null);
        if (item == null
                || !item.isInScope()
                || item.getQuestionType() != QuestionType.ESSAY
                || item.getOutcome() == ItemOutcome.BLANK) {
            return Optional.empty();
        }
        Attempt attempt = attemptRepository.findById(item.getAttemptId()).orElse(null);
        if (attempt == null) {
            return Optional.empty();
        }

        String answerHtml = item.getAnswer() instanceof AnswerValue.Essay essay ? essay.html() : null;
        String answerText = htmlToPlainText(answerHtml);
        if (answerText.isBlank()) {
            return Optional.empty();
        }
        int wordCount = item.getAnswer() instanceof AnswerValue.Essay essay && essay.wordCount() != null
                ? essay.wordCount()
                : countWords(answerHtml);

        AttemptItem parent = item.getParentItemId() != null
                ? attemptItemRepository.findById(item.getParentItemId()).orElse(null)
                : null;

        Map<VersionKey, JsonNode> snapshots = loadSnapshots(item, parent, questionSourcePort);
        VersionKey itemKey = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
        JsonNode snapshot = snapshots.get(itemKey);
        if (snapshot == null) {
            return Optional.empty();
        }
        JsonNode parentSnapshot = parent != null
                ? snapshots.get(new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()))
                : null;

        String sharedPassageHtml = extractParentPassageHtml(parentSnapshot);
        String stemHtml = textOrNull(snapshot, "content");
        JsonNode body = snapshot.path("body");
        String gradingGuide = textOrNull(body, "gradingGuide");
        String sampleAnswer = textOrNull(body, "sampleAnswer");
        Integer wordLimit = intOrNull(body, "wordLimit");

        List<RawCriterion> rawCriteria = parseRawCriteria(body);
        List<RubricScale.Weight> weights = rawCriteria.stream()
                .map(c -> new RubricScale.Weight(c.weight()))
                .toList();
        RubricScale.Scale scale = RubricScale.of(item.getPointsMax(), weights);
        List<SourceCriterion> criteria = new ArrayList<>(rawCriteria.size());
        for (int i = 0; i < rawCriteria.size(); i++) {
            RawCriterion raw = rawCriteria.get(i);
            criteria.add(new SourceCriterion(raw.id(), raw.description(), scale.max().get(i)));
        }

        List<SourceMedia> media = collectMedia(item, snapshot, parent, parentSnapshot, sharedPassageHtml, stemHtml);

        return Optional.of(new EssayDraftSource(
                item.getId(),
                attempt.getExamId(),
                attempt.getUserId(),
                item.getQuestionVersionNo(),
                stemHtml,
                sharedPassageHtml,
                gradingGuide,
                criteria,
                scale.unit(),
                sampleAnswer,
                wordLimit,
                item.getPointsMax(),
                answerText,
                wordCount,
                media));
    }

    @Override
    @Transactional(readOnly = true)
    public ManualRunGate manualRunGate(UUID itemId) {
        if (itemId == null) {
            throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
        }
        AttemptItem item = attemptItemRepository.findById(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        if (!item.isInScope()
                || item.getQuestionType() != QuestionType.ESSAY
                || item.getOutcome() == ItemOutcome.BLANK) {
            throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
        }
        Attempt attempt = attemptRepository.findById(item.getAttemptId())
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));

        Optional<CurrentUser> caller = currentUserProvider.getCurrentUser();
        if (caller.isPresent()) {
            CurrentUser user = caller.get();
            boolean platformAdmin = user.realm() == Realm.MASTER;
            GradingAccessPolicy.Actor actor = new GradingAccessPolicy.Actor(
                    user.id(),
                    platformAdmin,
                    user.permissions().hasCode(Permissions.GRADING_VIEW),
                    user.permissions().hasCode(Permissions.GRADING_MODIFY),
                    user.permissions().hasCode(Permissions.GRADING_MANAGE));
            GradingAccessPolicy.Assignment assignment = essayAssignmentRepository.findById(itemId)
                    .map(a -> new GradingAccessPolicy.Assignment(a.getAssigneeId()))
                    .orElse(GradingAccessPolicy.Assignment.UNASSIGNED);
            if (GradingAccessPolicy.of(actor, assignment) == ItemAccess.HIDDEN) {
                throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
            }
        }

        Optional<EssayGrade> activeGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId);
        if (item.getOutcome() != ItemOutcome.PENDING_REVIEW
                || (activeGrade.isPresent() && activeGrade.get().getState() == EssayGradeState.FINAL)) {
            return ManualRunGate.FINALIZED;
        }

        EssayAiDraftRecord record = essayAiDraftRepository.findById(itemId).orElse(null);
        if (record != null) {
            if (record.getState() == EssayAiState.GENERATING) {
                return ManualRunGate.IN_PROGRESS;
            }
            if (record.getState() == EssayAiState.READY) {
                return ManualRunGate.ALREADY_READY;
            }
            if (record.getAutoDecision() == EssayAiAutoDecision.SKIPPED_MEDIA) {
                return ManualRunGate.MEDIA_UNREADABLE;
            }
        }

        if (!examAiSettingsPort.essayDraftEnabled(attempt.getExamId())) {
            return ManualRunGate.AI_PAUSED;
        }
        return ManualRunGate.RUNNABLE;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean acceptsResult(UUID itemId, String resultKey) {
        if (itemId == null || resultKey == null || resultKey.isBlank()) {
            return false;
        }
        // P-15: intentionally does not check whether the essay item has been finalized.
        return essayAiDraftRepository.findById(itemId)
                .map(record -> record.getState() == EssayAiState.GENERATING
                        && Objects.equals(record.getResultKey(), resultKey))
                .orElse(false);
    }

    static Map<VersionKey, JsonNode> loadSnapshots(
            AttemptItem item, AttemptItem parent, QuestionSourcePort questionSourcePort) {
        Set<VersionKey> keys = new LinkedHashSet<>();
        keys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        if (parent != null) {
            keys.add(new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
        }
        Map<VersionKey, JsonNode> map = new LinkedHashMap<>(keys.size() * 2);
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            if (version == null || version.snapshot() == null) {
                continue;
            }
            map.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    String idText = child.path("id").asText(null);
                    if (idText != null && !idText.isBlank()) {
                        try {
                            map.putIfAbsent(
                                    new VersionKey(UUID.fromString(idText.trim()), version.key().versionNo()),
                                    child);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
            }
        }
        return map;
    }

    static List<RawCriterion> parseRawCriteria(JsonNode body) {
        if (body == null || body.isMissingNode() || body.isNull()) {
            return List.of();
        }
        JsonNode rubricNode = body.path("rubric");
        if (!rubricNode.isArray() || rubricNode.isEmpty()) {
            return List.of();
        }
        List<RawCriterion> criteria = new ArrayList<>(rubricNode.size());
        for (JsonNode node : rubricNode) {
            String id = textOrNull(node, "id");
            if (id == null || id.isBlank()) {
                continue;
            }
            String description = textOrNull(node, "description");
            BigDecimal weight = decimalOrNull(node.get("points"));
            if (weight == null || weight.signum() <= 0) {
                continue;
            }
            criteria.add(new RawCriterion(id, description == null ? "" : description, weight));
        }
        return List.copyOf(criteria);
    }

    private List<SourceMedia> collectMedia(
            AttemptItem item,
            JsonNode snapshot,
            AttemptItem parent,
            JsonNode parentSnapshot,
            String sharedPassageHtml,
            String stemHtml) {
        Set<VersionKey> versionKeys = new LinkedHashSet<>();
        VersionKey itemKey = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
        versionKeys.add(itemKey);
        VersionKey parentKey = parent != null
                ? new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo())
                : null;
        if (parentKey != null) {
            versionKeys.add(parentKey);
        }

        Map<VersionKey, List<Attachment>> attachmentsByVersion = questionAttachmentPort.attachments(versionKeys, false);
        Map<UUID, Optional<AssetMeta>> metaCache = new HashMap<>();
        Map<UUID, SourceMedia> collected = new LinkedHashMap<>();

        collectInlineImages(sharedPassageHtml, collected, metaCache);
        if (parentKey != null) {
            collectAttachments(parentKey, parentSnapshot, attachmentsByVersion, collected, metaCache);
        }
        collectInlineImages(stemHtml, collected, metaCache);
        collectAttachments(itemKey, snapshot, attachmentsByVersion, collected, metaCache);

        return List.copyOf(collected.values());
    }

    private void collectInlineImages(
            String html,
            Map<UUID, SourceMedia> out,
            Map<UUID, Optional<AssetMeta>> metaCache) {
        if (html == null || html.isBlank()) {
            return;
        }
        String lower = html.toLowerCase(Locale.ROOT);
        if (!lower.contains("data-asset-id") && !lower.contains("/api/v1/admin/question-assets/")) {
            return;
        }
        Document doc = Jsoup.parseBodyFragment(html);
        Set<UUID> ids = new LinkedHashSet<>();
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
            String mime = lookupMeta(assetId, metaCache)
                    .map(AssetMeta::mime)
                    .filter(m -> m != null && !m.isBlank())
                    .orElse("image/unknown");
            out.putIfAbsent(assetId, new SourceMedia(assetId, mapMimeToKind(mime)));
        }
    }

    private void collectAttachments(
            VersionKey key,
            JsonNode snapshot,
            Map<VersionKey, List<Attachment>> attachmentsByVersion,
            Map<UUID, SourceMedia> out,
            Map<UUID, Optional<AssetMeta>> metaCache) {
        List<Attachment> resolved = attachmentsByVersion.get(key);
        Set<UUID> resolvedIds = new HashSet<>();
        if (resolved != null) {
            for (Attachment att : resolved) {
                if (att == null || att.id() == null) {
                    continue;
                }
                resolvedIds.add(att.id());
                out.putIfAbsent(att.id(), new SourceMedia(att.id(), mapMimeToKind(att.mime())));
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
            String mime = lookupMeta(assetId, metaCache)
                    .map(AssetMeta::mime)
                    .orElse(textOrNull(node, "mime"));
            out.putIfAbsent(assetId, new SourceMedia(assetId, mapMimeToKind(mime)));
        }
    }

    private Optional<AssetMeta> lookupMeta(UUID assetId, Map<UUID, Optional<AssetMeta>> cache) {
        return cache.computeIfAbsent(assetId, questionAssetContentPort::findMeta);
    }

    private static String mapMimeToKind(String mime) {
        if (mime == null || mime.isBlank()) {
            return "UNSUPPORTED";
        }
        String normalized = mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("image/")) {
            return "IMAGE_DESCRIPTION";
        }
        if (normalized.startsWith("audio/")) {
            return "AUDIO_TRANSCRIPT";
        }
        return "UNSUPPORTED";
    }

    private static String extractParentPassageHtml(JsonNode parentSnapshot) {
        if (parentSnapshot == null || parentSnapshot.isMissingNode() || parentSnapshot.isNull()) {
            return null;
        }
        String parentContent = textOrNull(parentSnapshot, "content");
        String parentPassage = textOrNull(parentSnapshot.path("body"), "passage");
        boolean hasFirst = parentContent != null && !parentContent.isBlank();
        boolean hasSecond = parentPassage != null && !parentPassage.isBlank();
        if (hasFirst && hasSecond) {
            return parentContent + "\n" + parentPassage;
        }
        if (hasFirst) {
            return parentContent;
        }
        return hasSecond ? parentPassage : null;
    }

    private static String htmlToPlainText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        Document doc = Jsoup.parseBodyFragment(html);
        doc.select("script, style, template").remove();
        String text = doc.body().text();
        return text.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    }

    private static int countWords(String html) {
        if (html == null || html.isBlank()) {
            return 0;
        }
        Document doc = Jsoup.parseBodyFragment(html);
        doc.select("span.math-inline, span.math-block")
                .forEach(el -> el.replaceWith(new TextNode(" ")));
        String plain = doc.body().text();
        if (plain.isEmpty()) {
            return 0;
        }
        String nfc = Normalizer.normalize(plain, Normalizer.Form.NFC);
        StringBuilder normalized = new StringBuilder(nfc.length());
        nfc.codePoints().forEach(cp -> {
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                normalized.append(' ');
            } else {
                normalized.appendCodePoint(cp);
            }
        });
        String trimmed = normalized.toString().trim();
        if (trimmed.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String token : trimmed.split(" +")) {
            if (token.codePoints().anyMatch(Character::isLetterOrDigit)) {
                count++;
            }
        }
        return count;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    private static Integer intOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode val = node.get(field);
        return val.isNumber() ? val.intValue() : null;
    }

    private static BigDecimal decimalOrNull(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual()) {
            try {
                return new BigDecimal(node.asText().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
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

    record RawCriterion(String id, String description, BigDecimal weight) {}
}
