package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;

/** FTM R-16: no standard template of the nine kinds breaks the row and subject difficulty rule by itself. */
@Transactional
class SectionRowDifficultyTemplatesIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    @Test
    void everyStandardTemplateComplies() throws Exception {
        var codec = new ExamStructureCodec(mapper);
        List<Map<String, Object>> templates = jdbc.queryForList("SELECT code, kind_code, structure::text AS document "
                + "FROM exam.exam_template WHERE active AND build_mode = 'STANDARD' ORDER BY code");
        List<String> failures = new ArrayList<>();
        for (Map<String, Object> template : templates) {
            var found = SectionRowDifficulty.find(codec.read(mapper.readTree((String) template.get("document"))));
            if (!found.isEmpty()) failures.add(template.get("code") + " -> " + found);
        }
        assertThat(templates).extracting(template -> template.get("kind_code"))
                .contains("HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT", "TSA");
        assertThat(failures).isEmpty();
    }
}
