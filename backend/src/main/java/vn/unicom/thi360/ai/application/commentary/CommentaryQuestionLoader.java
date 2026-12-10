package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.MediaTextKey;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.infrastructure.AiMediaTextRepository;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetContent;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAttachmentPort.Attachment;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Description;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;

@Component
public class CommentaryQuestionLoader {

    private final QuestionSourcePort questionSourcePort;
    private final QuestionAttachmentPort questionAttachmentPort;
    private final QuestionAssetContentPort assetContentPort;
    private final AiMediaTextRepository mediaTextRepository;

    public CommentaryQuestionLoader(
            QuestionSourcePort questionSourcePort,
            QuestionAttachmentPort questionAttachmentPort,
            QuestionAssetContentPort assetContentPort,
            AiMediaTextRepository mediaTextRepository) {
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.questionAttachmentPort = Objects.requireNonNull(questionAttachmentPort);
        this.assetContentPort = Objects.requireNonNull(assetContentPort);
        this.mediaTextRepository = Objects.requireNonNull(mediaTextRepository);
    }

    public Batch preload(Collection<BasisItem> items) {
        if (items == null || items.isEmpty()) {
            return Batch.empty(this);
        }
        Set<VersionKey> keys = new LinkedHashSet<>();
        Set<UUID> questionIds = new LinkedHashSet<>();
        for (BasisItem item : items) {
            if (item == null || item.questionId() == null) {
                continue;
            }
            keys.add(new VersionKey(item.questionId(), item.questionVersionNo()));
            questionIds.add(item.questionId());
        }
        if (keys.isEmpty()) {
            return Batch.empty(this);
        }

        Map<VersionKey, JsonNode> snapshots = new LinkedHashMap<>();
        loadVersionsInto(keys, snapshots);

        Map<UUID, Description> descriptions = questionSourcePort.describe(questionIds);
        Map<UUID, UUID> parentByQuestionId = new HashMap<>();
        Set<VersionKey> parentKeys = new LinkedHashSet<>();
        for (BasisItem item : items) {
            if (item == null || item.questionId() == null) {
                continue;
            }
            Description desc = descriptions.get(item.questionId());
            if (desc != null && desc.parentId() != null) {
                parentByQuestionId.put(item.questionId(), desc.parentId());
                parentKeys.add(new VersionKey(desc.parentId(), item.questionVersionNo()));
            }
        }
        if (!parentKeys.isEmpty()) {
            loadVersionsInto(parentKeys, snapshots);
        }

        Set<VersionKey> allKeys = new LinkedHashSet<>(keys);
        allKeys.addAll(parentKeys);
        Map<VersionKey, List<Attachment>> attachments =
                questionAttachmentPort.attachments(allKeys, false);

        return new Batch(this, snapshots, parentByQuestionId, attachments);
    }

    private void loadVersionsInto(Set<VersionKey> keys, Map<VersionKey, JsonNode> sink) {
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            sink.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    UUID childId = parseUuid(child.path("id").asText(null));
                    if (childId != null) {
                        sink.putIfAbsent(new VersionKey(childId, version.key().versionNo()), child);
                    }
                }
            }
        }
    }

    public static final class Batch {

        private final CommentaryQuestionLoader loader;
        private final Map<VersionKey, JsonNode> snapshots;
        private final Map<UUID, UUID> parentByQuestionId;
        private final Map<VersionKey, List<Attachment>> attachments;
        private final Map<UUID, Optional<ResolvedAsset>> assetCache = new HashMap<>();
        private final Map<MediaLookupKey, Optional<MediaTexts.Entry>> mediaTextCache = new HashMap<>();

        private Batch(
                CommentaryQuestionLoader loader,
                Map<VersionKey, JsonNode> snapshots,
                Map<UUID, UUID> parentByQuestionId,
                Map<VersionKey, List<Attachment>> attachments) {
            this.loader = loader;
            this.snapshots = snapshots;
            this.parentByQuestionId = parentByQuestionId;
            this.attachments = attachments;
        }

        static Batch empty(CommentaryQuestionLoader loader) {
            return new Batch(loader, Map.of(), Map.of(), Map.of());
        }

        public Optional<SelectedQuestion> resolve(BasisItem item) {
            VersionKey key = new VersionKey(item.questionId(), item.questionVersionNo());
            JsonNode snapshot = snapshots.get(key);
            if (snapshot == null) {
                return Optional.of(new SelectedQuestion(item, "", List.of()));
            }

            UUID parentId = parentByQuestionId.get(item.questionId());
            VersionKey parentKey = parentId != null ? new VersionKey(parentId, item.questionVersionNo()) : null;
            JsonNode parentSnapshot = parentKey != null ? snapshots.get(parentKey) : null;

            List<RequiredAsset> required = new ArrayList<>();
            Set<AssetRefKey> seenAssets = new LinkedHashSet<>();

            if (parentSnapshot != null) {
                collectInlineImages(parentSnapshot.path("content").asText(null), required, seenAssets);
                collectInlineImages(parentSnapshot.path("body").path("passage").asText(null), required, seenAssets);
                if (!collectAttachments(parentSnapshot, attachments.get(parentKey), required, seenAssets)) {
                    return Optional.empty();
                }
            }

            collectQuestionInlineImages(snapshot, required, seenAssets);
            if (!collectAttachments(snapshot, attachments.get(key), required, seenAssets)) {
                return Optional.empty();
            }

            Map<UUID, String> resolvedTextByAsset = new LinkedHashMap<>();
            List<MediaTextKey> mediaTextKeys = new ArrayList<>(required.size());
            for (RequiredAsset req : required) {
                Optional<ResolvedAsset> assetOpt = loadAssetCached(req.assetId());
                if (assetOpt.isEmpty()) {
                    return Optional.empty();
                }
                ResolvedAsset asset = assetOpt.get();
                String digest = MediaStepCoordinator.mediaDigest(asset.content(), req.kind());
                MediaLookupKey lookupKey = new MediaLookupKey(req.assetId(), digest, req.kind());
                Optional<MediaTexts.Entry> textOpt = mediaTextCache.computeIfAbsent(
                        lookupKey,
                        k -> loader.mediaTextRepository.find(k.assetId(), k.digest(), k.kind()));
                if (textOpt.isEmpty() || textOpt.get().text() == null || textOpt.get().text().isBlank()) {
                    return Optional.empty();
                }
                mediaTextKeys.add(new MediaTextKey(req.assetId(), digest, req.kind()));
                resolvedTextByAsset.put(req.assetId(), textOpt.get().text().trim());
            }

            String rendered = renderQuestionText(parentSnapshot, snapshot, required, resolvedTextByAsset);
            return Optional.of(new SelectedQuestion(item, rendered, mediaTextKeys));
        }

        private Optional<ResolvedAsset> loadAssetCached(UUID assetId) {
            return assetCache.computeIfAbsent(assetId, id -> {
                try {
                    Optional<AssetContent> loaded = loader.assetContentPort.loadContent(id);
                    if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
                        return Optional.empty();
                    }
                    return Optional.of(new ResolvedAsset(id, loaded.get().content(), loaded.get().mime()));
                } catch (RuntimeException ex) {
                    return Optional.empty();
                }
            });
        }

        private boolean collectAttachments(
                JsonNode snapshot,
                List<Attachment> portAttachments,
                List<RequiredAsset> out,
                Set<AssetRefKey> seen) {
            Map<UUID, String> mimeById = new LinkedHashMap<>();
            if (portAttachments != null) {
                for (Attachment att : portAttachments) {
                    if (att.id() != null) {
                        mimeById.put(att.id(), att.mime());
                    }
                }
            }
            JsonNode idsNode = snapshot.path("attachmentIds");
            if (idsNode.isArray()) {
                for (JsonNode idNode : idsNode) {
                    UUID assetId = parseUuid(idNode.asText(null));
                    if (assetId == null) {
                        continue;
                    }
                    String mime = mimeById.get(assetId);
                    if (mime == null) {
                        Optional<ResolvedAsset> fallback = loadAssetCached(assetId);
                        if (fallback.isEmpty()) {
                            return false;
                        }
                        mime = fallback.get().mime();
                    }
                    MediaKind kind = classifyAttachmentMime(mime);
                    if (kind == null) {
                        return false;
                    }
                    addRequired(assetId, kind, true, out, seen);
                }
            }
            return true;
        }
    }

    private record ResolvedAsset(UUID assetId, byte[] content, String mime) {}

    private record MediaLookupKey(UUID assetId, String digest, MediaKind kind) {}

    private record AssetRefKey(UUID assetId, MediaKind kind) {}

    private record RequiredAsset(UUID assetId, MediaKind kind, boolean attachment) {}

    private static void collectQuestionInlineImages(
            JsonNode snapshot, List<RequiredAsset> out, Set<AssetRefKey> seen) {
        collectInlineImages(snapshot.path("content").asText(null), out, seen);
        JsonNode body = snapshot.path("body");
        if (body != null && !body.isMissingNode() && !body.isNull()) {
            collectInlineImages(body.path("passage").asText(null), out, seen);
            collectInlineImages(body.path("inputHint").asText(null), out, seen);
            collectArrayInlineImages(body.path("options"), "content", out, seen);
            collectArrayInlineImages(body.path("statements"), "content", out, seen);
            collectArrayInlineImages(body.path("left"), "content", out, seen);
            collectArrayInlineImages(body.path("right"), "content", out, seen);
        }
        collectInlineImages(snapshot.path("solution").asText(null), out, seen);
    }

    private static void collectArrayInlineImages(
            JsonNode array, String field, List<RequiredAsset> out, Set<AssetRefKey> seen) {
        if (array == null || !array.isArray()) {
            return;
        }
        for (JsonNode element : array) {
            collectInlineImages(element.path(field).asText(null), out, seen);
        }
    }

    private static void collectInlineImages(
            String html, List<RequiredAsset> out, Set<AssetRefKey> seen) {
        if (html == null || html.isBlank() || !html.toLowerCase(Locale.ROOT).contains("data-asset-id")) {
            return;
        }
        Document doc = Jsoup.parseBodyFragment(html);
        for (Element img : doc.select("img[data-asset-id]")) {
            UUID assetId = parseUuid(img.attr("data-asset-id"));
            if (assetId != null) {
                addRequired(assetId, MediaKind.IMAGE_DESCRIPTION, false, out, seen);
            }
        }
    }

    private static void addRequired(
            UUID assetId, MediaKind kind, boolean attachment, List<RequiredAsset> out, Set<AssetRefKey> seen) {
        if (seen.add(new AssetRefKey(assetId, kind))) {
            out.add(new RequiredAsset(assetId, kind, attachment));
        }
    }

    private static MediaKind classifyAttachmentMime(String mime) {
        if (mime == null || mime.isBlank()) {
            return null;
        }
        String normalized = mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("image/")) {
            return MediaKind.IMAGE_DESCRIPTION;
        }
        if (normalized.startsWith("audio/")) {
            return MediaKind.AUDIO_TRANSCRIPT;
        }
        return null;
    }

    private static String renderQuestionText(
            JsonNode parentSnapshot,
            JsonNode snapshot,
            List<RequiredAsset> required,
            Map<UUID, String> mediaTextByAsset) {
        StringBuilder sb = new StringBuilder();
        if (parentSnapshot != null) {
            appendSection(sb, "Passage", renderHtml(parentSnapshot.path("content").asText(null), mediaTextByAsset));
            appendSection(sb, "Passage", renderHtml(parentSnapshot.path("body").path("passage").asText(null), mediaTextByAsset));
        }
        appendSection(sb, "Stem", renderHtml(snapshot.path("content").asText(null), mediaTextByAsset));
        JsonNode body = snapshot.path("body");
        if (body != null && !body.isMissingNode() && !body.isNull()) {
            appendSection(sb, "Passage", renderHtml(body.path("passage").asText(null), mediaTextByAsset));
            appendIndexed(sb, "Options", body.path("options"), "content", mediaTextByAsset);
            appendIndexed(sb, "Statements", body.path("statements"), "content", mediaTextByAsset);
            appendIndexed(sb, "Left", body.path("left"), "content", mediaTextByAsset);
            appendIndexed(sb, "Right", body.path("right"), "content", mediaTextByAsset);
        }
        for (RequiredAsset req : required) {
            if (!req.attachment()) {
                continue;
            }
            String text = mediaTextByAsset.get(req.assetId());
            if (text != null && !text.isBlank()) {
                String label = req.kind() == MediaKind.AUDIO_TRANSCRIPT ? "Audio transcript" : "Image description";
                appendSection(sb, label, text);
            }
        }
        return sb.toString().trim();
    }

    private static void appendSection(StringBuilder sb, String label, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        if (!sb.isEmpty()) {
            sb.append('\n');
        }
        sb.append(label).append(": ").append(text.trim());
    }

    private static void appendIndexed(
            StringBuilder sb, String label, JsonNode array, String field, Map<UUID, String> mediaTextByAsset) {
        if (array == null || !array.isArray() || array.isEmpty()) {
            return;
        }
        List<String> parts = new ArrayList<>();
        int idx = 1;
        for (JsonNode item : array) {
            String rendered = renderHtml(item.path(field).asText(null), mediaTextByAsset);
            if (!rendered.isBlank()) {
                parts.add(idx + ") " + rendered);
            }
            idx++;
        }
        if (!parts.isEmpty()) {
            appendSection(sb, label, String.join(" | ", parts));
        }
    }

    private static String renderHtml(String html, Map<UUID, String> mediaTextByAsset) {
        if (html == null || html.isBlank()) {
            return "";
        }
        Document doc = Jsoup.parseBodyFragment(html);
        for (Element img : doc.select("img[data-asset-id]")) {
            UUID assetId = parseUuid(img.attr("data-asset-id"));
            String alt = img.attr("alt").trim();
            String desc = assetId != null ? mediaTextByAsset.get(assetId) : null;
            StringBuilder replacement = new StringBuilder();
            if (desc != null && !desc.isBlank()) {
                replacement.append("[Image: ").append(desc).append(']');
            }
            if (!alt.isBlank()) {
                if (!replacement.isEmpty()) {
                    replacement.append(' ');
                }
                replacement.append(alt);
            }
            img.replaceWith(new org.jsoup.nodes.TextNode(replacement.toString()));
        }
        return doc.body().text().replaceAll("\\s+", " ").trim();
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
