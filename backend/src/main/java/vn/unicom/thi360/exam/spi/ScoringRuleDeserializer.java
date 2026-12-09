package vn.unicom.thi360.exam.spi;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Đọc {@link ScoringRule} từ JSON, đồng thời tương thích ngược với bản chụp cũ của UNI-3061
 * ({@code mode = "WHOLE_ITEM"} và {@code multiAnswer = {oneCorrect, missing, mixed}}) để lượt thi đang làm hoặc đã
 * nộp vẫn chấm ra cùng kết quả mà không cần lộ trường cũ trong OpenAPI.
 */
final class ScoringRuleDeserializer extends StdDeserializer<ScoringRule> {

    ScoringRuleDeserializer() {
        super(ScoringRule.class);
    }

    @Override
    public ScoringRule deserialize(JsonParser parser, DeserializationContext ctx) throws IOException {
        ObjectMapper mapper = (ObjectMapper) parser.getCodec();
        JsonNode node = mapper.readTree(parser);
        if (node == null || node.isNull()) return null;
        return readRule(node, parser);
    }

    private static ScoringRule readRule(JsonNode node, JsonParser parser) throws IOException {
        ScoringMode mode = readMode(node.get("mode"), parser);
        BigDecimal points = decimal(node.get("points"));
        BigDecimal unitPoints = decimal(node.get("unitPoints"));
        List<BigDecimal> levels = readList(node.get("levels"));
        BigDecimal wrongPoints = decimal(node.get("wrongPoints"));
        BigDecimal blankPoints = decimal(node.get("blankPoints"));
        ScoringRule.MultiAnswerConfig multiAnswer = readMultiAnswer(node.get("multiAnswer"), points, parser);
        Map<QuestionType, ScoringRule> children = readChildren(node.get("children"), parser);
        BigDecimal splitTotal = decimal(node.get("splitTotal"));
        Integer splitCount = node.hasNonNull("splitCount") && node.get("splitCount").canConvertToInt()
                ? node.get("splitCount").asInt() : null;
        return new ScoringRule(mode, points, unitPoints, levels, multiAnswer, wrongPoints, blankPoints,
                children, splitTotal, splitCount);
    }

    private static ScoringMode readMode(JsonNode node, JsonParser parser) throws IOException {
        if (node == null || node.isNull()) return null;
        if (!node.isTextual()) {
            InvalidFormatException ife = InvalidFormatException.from(
                    parser, "Invalid scoring mode", node.asText(), ScoringMode.class);
            ife.prependPath(null, "mode");
            throw ife;
        }
        String text = node.asText();
        if ("WHOLE_ITEM".equals(text)) return ScoringMode.FIXED_POINTS;
        try {
            return ScoringMode.valueOf(text);
        } catch (IllegalArgumentException ex) {
            InvalidFormatException ife = InvalidFormatException.from(
                    parser, "Invalid scoring mode: " + text, text, ScoringMode.class);
            ife.prependPath(null, "mode");
            throw ife;
        }
    }

    private static ScoringRule.MultiAnswerConfig readMultiAnswer(JsonNode node, BigDecimal points, JsonParser parser)
            throws IOException {
        if (node == null || node.isNull() || !node.isObject()) return null;
        if (node.has("tables") || node.has("wrongPolicy") || node.has("wrongPenalty")) {
            Map<Integer, List<BigDecimal>> tables = null;
            JsonNode tablesNode = node.get("tables");
            if (tablesNode != null && tablesNode.isObject()) {
                tables = new LinkedHashMap<>();
                Iterator<Map.Entry<String, JsonNode>> fields = tablesNode.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> entry = fields.next();
                    try {
                        int key = Integer.parseInt(entry.getKey());
                        tables.put(key, readList(entry.getValue()));
                    } catch (NumberFormatException ignored) {
                        // Bỏ khóa không phải số nguyên.
                    }
                }
            }
            ScoringRule.WrongSelectionPolicy policy = null;
            JsonNode policyNode = node.get("wrongPolicy");
            if (policyNode != null && !policyNode.isNull()) {
                if (!policyNode.isTextual()) {
                    InvalidFormatException ife = InvalidFormatException.from(
                            parser, "Invalid wrongPolicy", policyNode.asText(), ScoringRule.WrongSelectionPolicy.class);
                    ife.prependPath(null, "wrongPolicy");
                    ife.prependPath(null, "multiAnswer");
                    throw ife;
                }
                String raw = policyNode.asText();
                try {
                    policy = ScoringRule.WrongSelectionPolicy.valueOf(raw);
                } catch (IllegalArgumentException ex) {
                    InvalidFormatException ife = InvalidFormatException.from(
                            parser, "Invalid wrongPolicy: " + raw, raw, ScoringRule.WrongSelectionPolicy.class);
                    ife.prependPath(null, "wrongPolicy");
                    ife.prependPath(null, "multiAnswer");
                    throw ife;
                }
            }
            BigDecimal penalty = decimal(node.get("wrongPenalty"));
            return new ScoringRule.MultiAnswerConfig(tables, policy, penalty);
        }
        // Tương thích ngược với bản chụp UNI-3061: {oneCorrect, missing, mixed}.
        BigDecimal oneCorrect = decimal(node.get("oneCorrect"));
        BigDecimal missing = decimal(node.get("missing"));
        BigDecimal mixed = decimal(node.get("mixed"));
        if (oneCorrect == null && missing == null && mixed == null) {
            return new ScoringRule.MultiAnswerConfig(Map.of(), null, null);
        }
        Map<Integer, List<BigDecimal>> tables = new LinkedHashMap<>();
        tables.put(2, listWithNulls(oneCorrect, points));
        tables.put(3, listWithNulls(oneCorrect, missing, points));
        tables.put(4, listWithNulls(oneCorrect, missing, missing, points));
        ScoringRule.WrongSelectionPolicy policy = mixed == null ? null : ScoringRule.WrongSelectionPolicy.ZERO_QUESTION;
        return new ScoringRule.MultiAnswerConfig(tables, policy, null);
    }

    private static List<BigDecimal> listWithNulls(BigDecimal... values) {
        List<BigDecimal> list = new ArrayList<>(values.length);
        for (BigDecimal v : values) list.add(v);
        return list;
    }

    private static List<BigDecimal> readList(JsonNode node) {
        if (node == null || node.isNull() || !node.isArray()) return null;
        List<BigDecimal> list = new ArrayList<>(node.size());
        for (JsonNode item : node) list.add(decimal(item));
        return list;
    }

    private static Map<QuestionType, ScoringRule> readChildren(JsonNode node, JsonParser parser) throws IOException {
        if (node == null || node.isNull() || !node.isObject() || node.isEmpty()) return null;
        Map<QuestionType, ScoringRule> out = new EnumMap<>(QuestionType.class);
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            QuestionType type;
            try {
                type = QuestionType.valueOf(entry.getKey());
            } catch (IllegalArgumentException ex) {
                InvalidFormatException ife = InvalidFormatException.from(
                        parser, "Invalid child questionType: " + entry.getKey(), entry.getKey(), QuestionType.class);
                ife.prependPath(null, entry.getKey());
                ife.prependPath(null, "children");
                throw ife;
            }
            try {
                ScoringRule child = readRule(entry.getValue(), parser);
                if (child != null) out.put(type, child);
            } catch (InvalidFormatException ife) {
                ife.prependPath(null, entry.getKey());
                ife.prependPath(null, "children");
                throw ife;
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static BigDecimal decimal(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (node.isNumber()) return node.decimalValue();
        if (node.isTextual()) {
            String text = node.asText().trim();
            return text.isEmpty() ? null : new BigDecimal(text);
        }
        return null;
    }
}
