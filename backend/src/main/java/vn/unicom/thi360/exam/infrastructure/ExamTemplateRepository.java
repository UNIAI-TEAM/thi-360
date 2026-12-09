package vn.unicom.thi360.exam.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import vn.unicom.thi360.exam.domain.ExamTemplate;

public interface ExamTemplateRepository extends JpaRepository<ExamTemplate, String> {
    List<ExamTemplate> findByKindCodeAndScopeAndActiveTrue(String kindCode, String scope);
    List<ExamTemplate> findByKindCodeAndScopeAndPartCodeAndActiveTrue(String kindCode, String scope, String partCode);
    List<ExamTemplate> findByKindCodeAndScopeAndSubjectCodeAndActiveTrue(String kindCode, String scope, String subjectCode);

    /** Only the structure column, read by scoring defaults without loading the full entity. */
    @Query("select t.structure from ExamTemplate t where t.code = ?1")
    Optional<JsonNode> findStructureByCode(String code);
}
