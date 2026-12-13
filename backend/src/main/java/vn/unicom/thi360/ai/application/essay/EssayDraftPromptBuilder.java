package vn.unicom.thi360.ai.application.essay;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import vn.unicom.thi360.ai.application.explanation.ExplanationPromptBuilder;
import vn.unicom.thi360.ai.domain.IdentityMask;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.SourceCriterion;
import vn.unicom.thi360.attempt.spi.SourceMedia;

public final class EssayDraftPromptBuilder {

    private static final Pattern INLINE_ASSET_PATTERN = Pattern.compile(
            "data-asset-id\\s*=\\s*[\"']([0-9a-fA-F-]{36})[\"']|/api/v1/admin/question-assets/([0-9a-fA-F-]{36})",
            Pattern.CASE_INSENSITIVE);

    private EssayDraftPromptBuilder() {}

    public static ModelRequest.TextPrompt build(EssayDraftContext context, MediaTexts mediaTexts) {
        Objects.requireNonNull(context, "context must not be null");
        MediaTexts resolvedMedia = mediaTexts == null ? MediaTexts.empty() : mediaTexts;
        EssayDraftSource source = context.source();
        String systemPrompt = buildSystemPrompt(source);
        String userPrompt = buildUserPrompt(context, resolvedMedia);
        return new ModelRequest.TextPrompt(systemPrompt, userPrompt);
    }

    private static String buildSystemPrompt(EssayDraftSource source) {
        String unitText = formatDecimal(source.unit());
        String maxText = formatDecimal(source.pointsMax());
        String criteriaRule = source.criteria().isEmpty()
                ? "- Câu không có tiêu chí: trả \"criteria\": [] và 0 <= points <= " + maxText + "."
                : "- Câu có tiêu chí: \"criteria\" phải liệt kê đúng đủ từng id tiêu chí đúng một lần, 0 <= điểm từng tiêu chí <= điểm tối đa đã quy đổi, tổng điểm các tiêu chí bằng đúng \"points\".";
        return """
                Bạn là trợ lý chấm nháp câu hỏi tự luận cho giáo viên.
                Viết toàn bộ lý do và nhận xét bằng tiếng Việt rõ ràng, khách quan, ngắn gọn.
                Chỉ trả về duy nhất một đối tượng JSON hợp lệ theo schema v1:
                {
                  "criteria": [{"id": "mã tiêu chí", "points": 0, "reason": "lý do chấm bằng tiếng Việt (tối đa 500 ký tự)"}],
                  "points": 0,
                  "summary": "nhận xét chung bằng tiếng Việt (tối đa 1000 ký tự)",
                  "confidence": "HIGH|MEDIUM|LOW"
                }
                Quy tắc:
                %s
                - Mọi điểm số phải là bội của %s và points <= %s.
                - Chỉ dùng văn bản thuần, tuyệt đối không dùng thẻ HTML, URL hay liên kết javascript:.
                - Chỉ căn cứ vào đề bài, ngữ liệu, hướng dẫn chấm, tiêu chí, bài mẫu và bài làm được cung cấp.
                """.formatted(criteriaRule, unitText, maxText);
    }

    private static String buildUserPrompt(EssayDraftContext context, MediaTexts mediaTexts) {
        EssayDraftSource source = context.source();
        StringBuilder sb = new StringBuilder();

        Set<UUID> inlinedAssets = new HashSet<>();
        collectInlinedAssetIds(source.sharedPassageHtml(), inlinedAssets);
        collectInlinedAssetIds(source.stemHtml(), inlinedAssets);

        String passage = ExplanationPromptBuilder.htmlToPlainText(source.sharedPassageHtml(), mediaTexts, false);
        if (!passage.isEmpty()) {
            sb.append("Ngữ liệu chung:\n").append(passage).append("\n\n");
        }

        String stem = ExplanationPromptBuilder.htmlToPlainText(source.stemHtml(), mediaTexts, false);
        sb.append("Đề bài:\n").append(stem).append('\n');
        appendAttachmentMediaTexts(sb, source, mediaTexts, inlinedAssets);

        sb.append("\nĐiểm tối đa của câu: ").append(formatDecimal(source.pointsMax()))
                .append(" (đơn vị điểm: ").append(formatDecimal(source.unit())).append(")\n");

        if (source.wordLimit() != null) {
            sb.append("Giới hạn số chữ: ").append(source.wordLimit()).append('\n');
        }

        String guide = ExplanationPromptBuilder.htmlToPlainText(source.gradingGuide(), mediaTexts, false);
        if (!guide.isEmpty()) {
            sb.append("\nHướng dẫn chấm:\n").append(guide).append('\n');
        }

        if (!source.criteria().isEmpty()) {
            sb.append("\nTiêu chí chấm (điểm tối đa đã quy đổi):\n");
            for (SourceCriterion criterion : source.criteria()) {
                sb.append("- id=")
                        .append(criterion.id())
                        .append(" | ")
                        .append(criterion.description() == null ? "" : criterion.description().trim())
                        .append(" (/ ")
                        .append(formatDecimal(criterion.max()))
                        .append(")\n");
            }
        }

        String sample = ExplanationPromptBuilder.htmlToPlainText(source.sampleAnswer(), mediaTexts, false);
        if (!sample.isEmpty()) {
            sb.append("\nBài mẫu:\n").append(sample).append('\n');
        }

        String maskedAnswer = IdentityMask.mask(source.answerText(), context.maskIdentity());
        sb.append("\nBài làm của học viên (số chữ: ").append(source.wordCount()).append("):\n");
        sb.append(maskedAnswer == null ? "" : maskedAnswer);
        return sb.toString().trim();
    }

    private static void appendAttachmentMediaTexts(
            StringBuilder sb, EssayDraftSource source, MediaTexts mediaTexts, Set<UUID> inlinedAssets) {
        for (SourceMedia media : source.media()) {
            Optional<MediaKind> kindOpt = EssayDraftMediaSupport.parseMediaKind(media.kind());
            if (kindOpt.isEmpty()) {
                continue;
            }
            MediaKind kind = kindOpt.get();
            if (kind == MediaKind.IMAGE_DESCRIPTION && inlinedAssets.contains(media.assetId())) {
                continue;
            }
            Optional<MediaTexts.Entry> entry = mediaTexts.get(media.assetId(), kind);
            if (entry.isEmpty()) {
                continue;
            }
            String label = kind == MediaKind.AUDIO_TRANSCRIPT
                    ? "[Bản chép lời âm thanh: "
                    : "[Mô tả ảnh đính kèm: ";
            sb.append(label).append(entry.get().text()).append("]\n");
        }
    }

    private static void collectInlinedAssetIds(String html, Set<UUID> out) {
        if (html == null || html.isBlank()) {
            return;
        }
        Matcher matcher = INLINE_ASSET_PATTERN.matcher(html);
        while (matcher.find()) {
            String raw = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            try {
                out.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    static String formatDecimal(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        if (value.signum() == 0) {
            return "0";
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0).toPlainString() : stripped.toPlainString();
    }
}
