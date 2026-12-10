package vn.unicom.thi360.exam.domain.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.Map;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;

/**
 * Bản chụp biểu điểm đóng băng trong {@code exam_version.config->'scoring'} (UNI-1744 v2): biểu điểm đã soạn, quy tắc
 * hiệu lực theo mã nhóm (đã giải xong từ mẫu dùng lại + mặc định + ghi đè) và band.
 * Xem trước, sinh đề và chấm thật đọc cùng bản chụp này để đổi mặc định/mẫu sau này không ảnh hưởng đề đã công bố.
 */
public final class ScoringSnapshot {

    private ScoringSnapshot() {
    }

    public static ObjectNode write(ObjectMapper mapper, ExamStructureDocument doc, ExamScoringSheet sheet,
            ScoringCatalog catalog, ScoringEvaluation.Context ctx) {
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, sheet, catalog, ctx);
        ObjectNode node = mapper.createObjectNode();
        node.set("sheet", mapper.valueToTree(sheet));
        node.set("rules", mapper.valueToTree(result.rulesByBlock()));
        node.set("settings", mapper.valueToTree(sheet.settings()));
        return node;
    }

    /** Chữ ký cũ cho {@code V202612071001__ExamScoringBackfill}. */
    public static ObjectNode write(ObjectMapper mapper, ExamStructureDocument doc, ExamScoringSheet sheet) {
        String kindCode = sheet != null && sheet.source() != null ? sheet.source().kindCode() : null;
        return write(mapper, doc, sheet, ScoringCatalog.standard(), ScoringEvaluation.Context.minimal(kindCode));
    }

    public static PublishedExamPort.PublishedScoring read(ObjectMapper mapper, JsonNode scoring) {
        Map<String, ScoringRule> rules = new LinkedHashMap<>();
        JsonNode rulesNode = scoring.path("rules");
        rulesNode.fieldNames().forEachRemaining(blockId -> rules.put(blockId,
                mapper.convertValue(rulesNode.get(blockId), ScoringRule.class)));
        ScoringSettings settings = scoring.hasNonNull("settings")
                ? mapper.convertValue(scoring.get("settings"), ScoringSettings.class) : ScoringSettings.defaults();
        return new PublishedExamPort.PublishedScoring(rules, settings);
    }
}
