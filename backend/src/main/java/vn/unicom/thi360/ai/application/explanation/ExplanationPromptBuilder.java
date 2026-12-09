package vn.unicom.thi360.ai.application.explanation;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Asset;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.AssetCategory;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.ClozeBlank;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.ExpectedPart;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.MatchingPair;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.MatchingSide;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Option;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Statement;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AssetPlace;

public final class ExplanationPromptBuilder {

    private static final Pattern ADMIN_ASSET_URL_PATTERN = Pattern.compile(
            "(?:https?://[^/\"'\\s<>]+)?/api/v1/admin/question-assets/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:/content)?",
            Pattern.CASE_INSENSITIVE);

    private ExplanationPromptBuilder() {}

    public static ModelRequest.TextPrompt build(ExplanationContext context, MediaTexts mediaTexts) {
        Objects.requireNonNull(context, "context must not be null");
        MediaTexts resolvedMedia = mediaTexts == null ? MediaTexts.empty() : mediaTexts;
        boolean english = "en".equals(context.locale());
        String systemPrompt = buildSystemPrompt(context, english);
        String userPrompt = buildUserPrompt(context, resolvedMedia, english);
        return new ModelRequest.TextPrompt(systemPrompt, userPrompt);
    }

    private static String buildSystemPrompt(ExplanationContext context, boolean english) {
        String outcomeName = context.outcome().name();
        boolean hasParts = !context.expectedParts().isEmpty();
        String jsonSchema = buildJsonSchema(outcomeName, hasParts, english);
        String outcomeRules = switch (context.outcome()) {
            case WRONG -> english
                    ? "Required fields for WRONG: outcome=\"WRONG\", whyCorrect (non-empty), whyChosenWrong (non-empty, directly contrasting the learner's chosen answer with the question)."
                    : "Bắt buộc cho WRONG: outcome=\"WRONG\", whyCorrect (vì sao đáp án đúng), whyChosenWrong (vì sao lựa chọn của học viên sai, đối chiếu trực tiếp với đề).";
            case CORRECT -> english
                    ? "Required fields for CORRECT: outcome=\"CORRECT\", basis (non-empty, key reasoning confirming the correct answer). Do NOT include whyChosenWrong."
                    : "Bắt buộc cho CORRECT: outcome=\"CORRECT\", basis (căn cứ để nhận ra đáp án đúng). KHÔNG được có trường whyChosenWrong.";
            case BLANK -> english
                    ? "Required fields for BLANK: outcome=\"BLANK\", howToStart (non-empty hint to start), howToSolve (non-empty solution steps). Do NOT include whyChosenWrong."
                    : "Bắt buộc cho BLANK: outcome=\"BLANK\", howToStart (gợi ý bắt đầu), howToSolve (cách tìm đáp án). KHÔNG được có trường whyChosenWrong.";
            case PARTIAL -> english
                    ? "Required fields for PARTIAL: outcome=\"PARTIAL\", parts (non-empty array covering every graded part label with exact status CORRECT/WRONG/MISSING and non-empty note explaining mistakes/missing parts)."
                    : "Bắt buộc cho PARTIAL: outcome=\"PARTIAL\", parts (mảng đầy đủ từng ý theo đúng nhãn và trạng thái CORRECT/WRONG/MISSING kèm note giải thích phần sai hoặc thiếu).";
            case PENDING_REVIEW -> "";
        };
        String singlePartRule = hasParts
                ? ""
                : (english
                        ? "\n- Do NOT include the parts field in the JSON output."
                        : "\n- KHÔNG trả trường parts trong JSON kết quả.");

        if (english) {
            return """
                    You are an academic exam tutor explaining one already-graded question to a learner.
                    Write strictly in English.
                    Return ONLY one valid JSON object matching schema v1:
                    %s
                    %s
                    Rules:
                    - Base your explanation strictly on the provided question, options (use the exact displayed labels), official key, learner answer, grading outcome, and official solution.
                    - Use plain text and LaTeX math \\(...\\) or \\[...\\] only. Never output HTML tags, URLs, or javascript: links.
                    - Never contradict the graded outcome. Set contentConflict.present=true with a clear description ONLY if there is an objective contradiction between the question stem and the official answer key/solution.%s
                    """.formatted(jsonSchema, outcomeRules, singlePartRule);
        }

        return """
                Bạn là gia sư luyện thi giải thích một câu hỏi đã chấm điểm cho học viên.
                Viết hoàn toàn bằng tiếng Việt rõ ràng, chính xác, đi thẳng vào dữ kiện quyết định.
                Chỉ trả về duy nhất một đối tượng JSON hợp lệ theo schema v1:
                %s
                %s
                Quy tắc:
                - Chỉ căn cứ vào đề bài, ngữ liệu, các phương án (gọi đúng nhãn hiển thị sau khi đảo), đáp án chuẩn, câu trả lời của học viên, kết quả chấm và lời giải chuyên môn được cung cấp.
                - Chỉ dùng văn bản thuần và công thức LaTeX \\(...\\) hoặc \\[...\\]. Tuyệt đối không dùng thẻ HTML, URL hay liên kết javascript:.
                - Không nói trái kết quả chấm. Chỉ đặt contentConflict.present=true kèm mô tả rõ ràng nếu phát hiện mâu thuẫn khách quan giữa đề bài và đáp án chuẩn/lời giải.%s
                """.formatted(jsonSchema, outcomeRules, singlePartRule);
    }

    private static String buildJsonSchema(String outcomeName, boolean hasParts, boolean english) {
        String optional = english ? "string (optional unless required)" : "chuỗi (tuỳ chọn trừ khi bắt buộc)";
        String whyChosenWrongDesc = english
                ? "string (optional unless required; forbidden for CORRECT/BLANK)"
                : "chuỗi (tuỳ chọn trừ khi bắt buộc; cấm với CORRECT/BLANK)";
        String conflictDesc = english
                ? "string (required only when present is true)"
                : "chuỗi (chỉ bắt buộc khi present=true)";

        StringBuilder schema = new StringBuilder();
        schema.append("{\n");
        schema.append("  \"outcome\": \"").append(outcomeName).append("\",\n");
        schema.append("  \"whyCorrect\": \"").append(optional).append("\",\n");
        schema.append("  \"whyChosenWrong\": \"").append(whyChosenWrongDesc).append("\",\n");
        if (hasParts) {
            schema.append(english
                    ? "  \"parts\": [{\"label\": \"string\", \"status\": \"CORRECT|WRONG|MISSING\", \"note\": \"string\"}],\n"
                    : "  \"parts\": [{\"label\": \"nhãn ý\", \"status\": \"CORRECT|WRONG|MISSING\", \"note\": \"giải thích\"}],\n");
        }
        schema.append("  \"basis\": \"").append(optional).append("\",\n");
        schema.append("  \"howToStart\": \"").append(optional).append("\",\n");
        schema.append("  \"howToSolve\": \"").append(optional).append("\",\n");
        schema.append("  \"contentConflict\": {\"present\": false, \"description\": \"")
                .append(conflictDesc)
                .append("\"}\n");
        schema.append('}');
        return schema.toString();
    }

    private static String buildUserPrompt(ExplanationContext context, MediaTexts mediaTexts, boolean english) {
        StringBuilder sb = new StringBuilder();
        sb.append(english ? "Question type: " : "Dạng câu hỏi: ").append(context.questionType().name()).append('\n');
        sb.append(english ? "Grading outcome: " : "Kết quả chấm: ").append(context.outcome().name()).append('\n');

        String parentPassage = htmlToPlainText(context.parentPassageHtml(), mediaTexts, english);
        List<Asset> parentAttachments = assetsAt(context.assets(), AssetPlace.PARENT_ATTACHMENT);
        if (!parentPassage.isEmpty() || !parentAttachments.isEmpty()) {
            sb.append('\n').append(english ? "Shared passage:" : "Ngữ liệu chung:").append('\n');
            if (!parentPassage.isEmpty()) {
                sb.append(parentPassage).append('\n');
            }
            appendAttachmentTexts(sb, parentAttachments, mediaTexts, english);
        }

        String stem = htmlToPlainText(context.stemHtml(), mediaTexts, english);
        List<Asset> itemAttachments = assetsAt(context.assets(), AssetPlace.ATTACHMENT);
        sb.append('\n').append(english ? "Question stem:" : "Đề bài:").append('\n');
        sb.append(stem).append('\n');
        appendAttachmentTexts(sb, itemAttachments, mediaTexts, english);

        switch (context.questionType()) {
            case SINGLE_CHOICE, MULTIPLE_CHOICE -> appendChoiceSection(sb, context, mediaTexts, english);
            case TRUE_FALSE -> appendTrueFalseSection(sb, context, mediaTexts, english);
            case CLOZE -> appendClozeSection(sb, context, english);
            case MATCHING -> appendMatchingSection(sb, context, mediaTexts, english);
            case SHORT_ANSWER -> appendShortAnswerSection(sb, context, english);
            case ESSAY, QUESTION_SET -> {}
        }

        List<ExpectedPart> expectedParts = context.expectedParts();
        if (!expectedParts.isEmpty()) {
            sb.append('\n')
                    .append(english ? "Per-part grading results (must match exactly in parts[]):" : "Kết quả chấm từng ý (parts[] phải khớp chính xác):")
                    .append('\n');
            for (ExpectedPart part : expectedParts) {
                sb.append("- ").append(part.label()).append(": ").append(part.status().name()).append('\n');
            }
        }

        String solution = htmlToPlainText(context.solutionHtml(), mediaTexts, english);
        if (!solution.isEmpty()) {
            sb.append('\n').append(english ? "Official solution:" : "Lời giải chuyên môn:").append('\n');
            sb.append(solution).append('\n');
        }
        return sb.toString().trim();
    }

    private static void appendChoiceSection(
            StringBuilder sb, ExplanationContext context, MediaTexts mediaTexts, boolean english) {
        sb.append('\n')
                .append(english ? "Options (in exact order displayed to learner):" : "Các phương án (theo đúng thứ tự hiển thị cho học viên):")
                .append('\n');
        List<String> correctLabels = context.options().stream()
                .filter(Option::correct)
                .map(Option::label)
                .toList();
        List<String> chosenLabels = context.options().stream()
                .filter(Option::chosen)
                .map(Option::label)
                .toList();
        for (Option opt : context.options()) {
            String optText = htmlToPlainText(opt.contentHtml(), mediaTexts, english);
            sb.append("- ").append(opt.label()).append(": ").append(optText).append('\n');
        }
        sb.append(english ? "Official answer: " : "Đáp án chuẩn: ")
                .append(String.join(", ", correctLabels))
                .append('\n');
        sb.append(english ? "Learner answer: " : "Câu trả lời của học viên: ")
                .append(chosenLabels.isEmpty() ? (english ? "(blank)" : "(bỏ trống)") : String.join(", ", chosenLabels))
                .append('\n');
    }

    private static void appendTrueFalseSection(
            StringBuilder sb, ExplanationContext context, MediaTexts mediaTexts, boolean english) {
        sb.append('\n').append(english ? "Statements:" : "Các mệnh đề:").append('\n');
        for (Statement stmt : context.statements()) {
            String text = htmlToPlainText(stmt.contentHtml(), mediaTexts, english);
            sb.append("- ")
                    .append(stmt.label())
                    .append(": ")
                    .append(text)
                    .append(" | ")
                    .append(english ? "Expected=" : "Đáp án=")
                    .append(formatBool(stmt.expected(), english))
                    .append(", ")
                    .append(english ? "Learner=" : "Học viên=")
                    .append(stmt.chosen() == null ? (english ? "(blank)" : "(bỏ trống)") : formatBool(stmt.chosen(), english))
                    .append('\n');
        }
    }

    private static void appendClozeSection(StringBuilder sb, ExplanationContext context, boolean english) {
        sb.append('\n').append(english ? "Blanks:" : "Các chỗ trống:").append('\n');
        for (ClozeBlank blank : context.blanks()) {
            String studentVal = blank.studentAnswer() == null || blank.studentAnswer().isBlank()
                    ? (english ? "(blank)" : "(bỏ trống)")
                    : blank.studentAnswer().trim();
            sb.append("- ")
                    .append(blank.label())
                    .append(": ")
                    .append(english ? "Expected=" : "Đáp án=")
                    .append(String.join(" / ", blank.expectedAnswers()))
                    .append(", ")
                    .append(english ? "Learner=" : "Học viên=")
                    .append(studentVal)
                    .append('\n');
        }
    }

    private static void appendMatchingSection(
            StringBuilder sb, ExplanationContext context, MediaTexts mediaTexts, boolean english) {
        sb.append('\n').append(english ? "Left column:" : "Cột trái:").append('\n');
        for (MatchingSide left : context.matchingLeft()) {
            sb.append("- ")
                    .append(left.label())
                    .append(": ")
                    .append(htmlToPlainText(left.contentHtml(), mediaTexts, english))
                    .append('\n');
        }
        sb.append(english ? "Right column (in displayed order):" : "Cột phải (theo thứ tự hiển thị):").append('\n');
        for (MatchingSide right : context.matchingRight()) {
            sb.append("- ")
                    .append(right.label())
                    .append(": ")
                    .append(htmlToPlainText(right.contentHtml(), mediaTexts, english))
                    .append('\n');
        }
        sb.append(english ? "Pairs:" : "Cặp ghép:").append('\n');
        for (MatchingPair pair : context.matchingPairs()) {
            sb.append("- ")
                    .append(pair.leftLabel())
                    .append(": ")
                    .append(english ? "Expected=" : "Đáp án=")
                    .append(pair.expectedRightLabel() == null ? "-" : pair.expectedRightLabel())
                    .append(", ")
                    .append(english ? "Learner=" : "Học viên=")
                    .append(pair.chosenRightLabel() == null ? (english ? "(blank)" : "(bỏ trống)") : pair.chosenRightLabel())
                    .append('\n');
        }
    }

    private static void appendShortAnswerSection(StringBuilder sb, ExplanationContext context, boolean english) {
        sb.append('\n')
                .append(english ? "Accepted answers: " : "Đáp án chuẩn: ")
                .append(String.join(" / ", context.expectedShortAnswers()))
                .append('\n');
        String student = context.studentShortAnswer() == null || context.studentShortAnswer().isBlank()
                ? (english ? "(blank)" : "(bỏ trống)")
                : context.studentShortAnswer().trim();
        sb.append(english ? "Learner answer: " : "Câu trả lời của học viên: ").append(student).append('\n');
    }

    private static void appendAttachmentTexts(
            StringBuilder sb, List<Asset> attachments, MediaTexts mediaTexts, boolean english) {
        for (Asset asset : attachments) {
            if (asset.category() == AssetCategory.UNSUPPORTED) {
                continue;
            }
            MediaKind kind = asset.mediaKind();
            Optional<MediaTexts.Entry> entry = mediaTexts.get(asset.assetId(), kind);
            if (entry.isEmpty()) {
                continue;
            }
            String label = kind == MediaKind.AUDIO_TRANSCRIPT
                    ? (english ? "[Audio transcript: " : "[Bản chép lời âm thanh: ")
                    : (english ? "[Attached image description: " : "[Mô tả ảnh đính kèm: ");
            sb.append(label).append(entry.get().text()).append("]\n");
        }
    }

    public static String htmlToPlainText(String html, MediaTexts mediaTexts, boolean english) {
        if (html == null || html.isBlank()) {
            return "";
        }
        Document doc = Jsoup.parseBodyFragment(html);
        doc.select("script, style, template").remove();

        for (Element img : doc.select("img")) {
            UUID assetId = extractImageAssetId(img);
            String alt = img.attr("alt").trim();
            String description = null;
            if (assetId != null && mediaTexts != null) {
                description = mediaTexts
                        .get(assetId, MediaKind.IMAGE_DESCRIPTION)
                        .map(MediaTexts.Entry::text)
                        .orElse(null);
            }
            StringBuilder replacement = new StringBuilder();
            if (description != null && !description.isBlank()) {
                replacement
                        .append(english ? "[Image description: " : "[Mô tả ảnh: ")
                        .append(description.trim())
                        .append(']');
            }
            if (!alt.isEmpty()) {
                if (!replacement.isEmpty()) {
                    replacement.append(' ');
                }
                replacement.append('(').append(alt).append(')');
            }
            img.replaceWith(new TextNode(replacement.isEmpty() ? "" : " " + replacement + " "));
        }

        for (Element anchor : doc.select("a")) {
            anchor.replaceWith(new TextNode(anchor.text()));
        }

        String text = doc.body().text();
        return text.replaceAll("\\s+", " ").trim();
    }

    public static String formatLearnerAnswerSummary(ExplanationContext context) {
        return switch (context.questionType()) {
            case SINGLE_CHOICE, MULTIPLE_CHOICE -> {
                String joined = context.options().stream()
                        .filter(Option::chosen)
                        .map(Option::label)
                        .collect(Collectors.joining(", "));
                yield joined.isEmpty() ? null : joined;
            }
            case SHORT_ANSWER -> context.studentShortAnswer();
            case TRUE_FALSE -> context.statements().stream()
                    .filter(s -> s.chosen() != null)
                    .map(s -> s.label() + ":" + (s.chosen() ? "T" : "F"))
                    .collect(Collectors.joining(", "));
            case CLOZE -> context.blanks().stream()
                    .filter(b -> b.studentAnswer() != null && !b.studentAnswer().isBlank())
                    .map(b -> b.label() + ":" + b.studentAnswer().trim())
                    .collect(Collectors.joining(", "));
            case MATCHING -> context.matchingPairs().stream()
                    .filter(p -> p.chosenRightLabel() != null && !p.chosenRightLabel().isBlank())
                    .map(p -> p.leftLabel() + "-" + p.chosenRightLabel())
                    .collect(Collectors.joining(", "));
            default -> null;
        };
    }

    public static String formatCorrectAnswerSummary(ExplanationContext context) {
        return switch (context.questionType()) {
            case SINGLE_CHOICE, MULTIPLE_CHOICE -> context.options().stream()
                    .filter(Option::correct)
                    .map(Option::label)
                    .collect(Collectors.joining(", "));
            case SHORT_ANSWER -> String.join(" / ", context.expectedShortAnswers());
            case TRUE_FALSE -> context.statements().stream()
                    .filter(s -> s.expected() != null)
                    .map(s -> s.label() + ":" + (s.expected() ? "T" : "F"))
                    .collect(Collectors.joining(", "));
            case CLOZE -> context.blanks().stream()
                    .map(b -> b.label() + ":" + String.join("/", b.expectedAnswers()))
                    .collect(Collectors.joining(", "));
            case MATCHING -> context.matchingPairs().stream()
                    .filter(p -> p.expectedRightLabel() != null)
                    .map(p -> p.leftLabel() + "-" + p.expectedRightLabel())
                    .collect(Collectors.joining(", "));
            default -> null;
        };
    }

    private static List<Asset> assetsAt(List<Asset> assets, AssetPlace place) {
        return assets.stream().filter(a -> a.place() == place).toList();
    }

    private static UUID extractImageAssetId(Element img) {
        UUID fromAttr = parseUuidOrNull(img.attr("data-asset-id"));
        if (fromAttr != null) {
            return fromAttr;
        }
        String src = img.attr("src");
        if (src != null && !src.isBlank()) {
            Matcher matcher = ADMIN_ASSET_URL_PATTERN.matcher(src);
            if (matcher.find()) {
                return parseUuidOrNull(matcher.group(1));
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

    private static String formatBool(Boolean value, boolean english) {
        if (value == null) {
            return "-";
        }
        if (english) {
            return value ? "True" : "False";
        }
        return value ? "Đúng" : "Sai";
    }
}
