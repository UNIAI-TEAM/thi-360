package vn.unicom.thi360.exam.tsa;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.devdata.PublishedExamSetBuilder;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.exam.spi.PaperSolverPort.GeneratedPaper;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.tsa.TsaPaperReader.NumberedQuestion;
import vn.unicom.thi360.questionbank.devdata.PublishedQuestionPoolBuilder;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.PublishedExamSetSupport;

/**
 * UNI-3111 (BA 1797): verifies that upgrading an existing database with legacy QUESTION_SET rows
 * containing disallowed child types (a) retires them in place without losing ids, versions, usage
 * ledgers or historical attempt_item references, (b) recreates valid TSA reading sets with position
 * 10 SHORT_ANSWER under new ids/codes, and (c) generates full TSA_PART_READING papers.
 * Also verifies V202612092001 resets structure_hash, cleans options[].blocks, and maps TSA reading
 * position 10 MATCHING to SHORT_ANSWER.
 */
class RetireDisallowedSetChildrenMigrationIT extends AbstractIntegrationTest {

    private static final String RETIRE_MIGRATION =
            "db/migration/questionbank/V202612092000__retire_question_sets_with_disallowed_child_types.sql";
    private static final String STRUCTURE_MIGRATION =
            "db/migration/exam/V202612092001__thptqg_literature_reading_standalone_essay.sql";
    private static final String TSA_SEED = "db/devdata/R__seed_tsa_questionbank_dev_data.sql";

    private static final UUID SUBJECT_VAN = UUID.fromString("00000000-0000-7000-8200-000000000202");
    private static final UUID GRADE_G12 = UUID.fromString("00000000-0000-7000-8200-000000000303");
    private static final UUID LEVEL_TH = UUID.fromString("00000000-0000-7000-8200-000000000402");
    private static final UUID LEVEL_VD = UUID.fromString("00000000-0000-7000-8200-000000000403");
    private static final UUID KIND_THPTQG = UUID.fromString("00000000-0000-7000-8200-000000000107");
    private static final UUID KIND_TSA = UUID.fromString("00000000-0000-7000-8400-000000000110");

    private static boolean dbCreated;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url;
        synchronized (RetireDisallowedSetChildrenMigrationIT.class) {
            if (!dbCreated) {
                url = PublishedExamSetSupport.createDatabase(POSTGRES, "retire_set_children_upgrade");
                dbCreated = true;
            } else {
                url = PublishedExamSetSupport.urlOf(POSTGRES, "retire_set_children_upgrade");
            }
        }
        PublishedExamSetSupport.pointAt(registry, url);
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PublishedQuestionPoolBuilder questionPoolBuilder;
    @Autowired private PublishedExamSetBuilder examSetBuilder;
    @Autowired private PublishedExamPort publishedExams;
    @Autowired private PaperSolverPort solver;

    @Test
    void retiringDisallowedSeedSetsPreservesLegacyAttemptsRecreatesValidSetsAndGeneratesTsaReadingPaper()
            throws Exception {
        // 1. Replace the freshly seeded v2 SEED-TSA-VAN-READ-001 with its pre-upgrade v1 state (pos 9 = MATCHING),
        //    plus a legacy DS-Q-TSA-VAN-001 set, both referenced by historical attempt.attempt_item & usage ledger rows.
        jdbc.update("""
                DELETE FROM questionbank.question_version
                WHERE question_id IN (
                    SELECT id FROM questionbank.question
                    WHERE code LIKE 'SEED-TSA-VAN-READ-001%'
                )""");
        jdbc.update("""
                DELETE FROM questionbank.question_knowledge
                WHERE question_id IN (
                    SELECT id FROM questionbank.question
                    WHERE code LIKE 'SEED-TSA-VAN-READ-001%'
                )""");
        jdbc.update("DELETE FROM questionbank.question WHERE parent_id IS NOT NULL AND code LIKE 'SEED-TSA-VAN-READ-001-%'");
        jdbc.update("DELETE FROM questionbank.question WHERE code = 'SEED-TSA-VAN-READ-001'");

        UUID legacySeedRootId = jdbc.queryForObject("SELECT md5('thi360-tsa-seed-van-1')::uuid", UUID.class);
        UUID legacySeedPos9ChildId = jdbc.queryForObject(
                "SELECT md5('thi360-tsa-seed-child-SEED-TSA-VAN-READ-001-9')::uuid", UUID.class);
        insertLegacyMatchingSet(
                legacySeedRootId, "SEED-TSA-VAN-READ-001", null,
                legacySeedPos9ChildId, "SEED-TSA-VAN-READ-001-9",
                "<p>Legacy SQL TSA VAN pos 10 matching</p>");

        UUID legacyDsRootId = UUID.randomUUID();
        UUID legacyDsPos9ChildId = UUID.randomUUID();
        insertLegacyMatchingSet(
                legacyDsRootId, "Q-LEGACY-DS-VAN-001", "DS-Q-TSA-VAN-001",
                legacyDsPos9ChildId, "Q-LEGACY-DS-VAN-001-9",
                "<p>Legacy DS TSA VAN pos 10 matching</p>");

        UUID legacyExamId = UUID.randomUUID();
        UUID legacyAttemptId = insertLegacyAttemptItem(legacyExamId, legacySeedRootId, legacySeedPos9ChildId);
        UUID legacyDsAttemptId = insertLegacyAttemptItem(legacyExamId, legacyDsRootId, legacyDsPos9ChildId);
        insertUsageLedger(legacySeedRootId, legacyExamId);
        insertUsageLedger(legacyDsRootId, legacyExamId);

        // 2. Run the retirement migration, repeatable SQL TSA seed, and Java DS builders as on a real demo upgrade.
        executeSqlFile(RETIRE_MIGRATION);
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                jdbc.execute((ConnectionCallback<Void>) connection -> {
                    ScriptUtils.executeSqlScript(connection, new ClassPathResource(TSA_SEED));
                    return null;
                }));
        PublishedExamSetSupport.ensureAccounts(jdbc, mapper);
        PublishedQuestionPoolBuilder.Report firstPoolReport = questionPoolBuilder.build();
        examSetBuilder.build();
        assertThat(firstPoolReport.created()).isPositive();

        // 3a. Legacy sets referenced by attempt_item keep their exact ids, versions, MATCHING body, and usage ledger.
        assertLegacySetPreserved(legacySeedRootId, legacySeedPos9ChildId, legacyAttemptId, legacyExamId,
                "SEED-TSA-VAN-READ-001", "<p>Legacy SQL TSA VAN pos 10 matching</p>");
        assertLegacySetPreserved(legacyDsRootId, legacyDsPos9ChildId, legacyDsAttemptId, legacyExamId,
                "Q-LEGACY-DS-VAN-001", "<p>Legacy DS TSA VAN pos 10 matching</p>");

        // 3b. New valid TSA reading sets exist under new ids/codes with position 10 (index 9) = SHORT_ANSWER.
        Map<String, Object> newSeedRoot = jdbc.queryForMap("""
                SELECT id, status FROM questionbank.question
                WHERE code = 'SEED-TSA-VAN-READ-001' AND parent_id IS NULL AND deleted_at IS NULL
                """);
        UUID newSeedRootId = (UUID) newSeedRoot.get("id");
        assertThat(newSeedRootId).isNotEqualTo(legacySeedRootId);
        assertThat(newSeedRoot.get("status")).isEqualTo("READY");

        Map<String, Object> newSeedPos9 = jdbc.queryForMap("""
                SELECT q.id, q.type, q.status, v.snapshot::text AS snapshot
                FROM questionbank.question q
                JOIN questionbank.question_version v ON v.question_id = q.id AND v.version_no = q.current_version_no
                WHERE q.parent_id = ? AND q.position = 9 AND q.deleted_at IS NULL
                """, newSeedRootId);
        assertThat(newSeedPos9.get("id")).isNotEqualTo(legacySeedPos9ChildId);
        assertThat(newSeedPos9.get("type")).isEqualTo("SHORT_ANSWER");
        assertThat(newSeedPos9.get("status")).isEqualTo("READY");
        assertThat(mapper.readTree((String) newSeedPos9.get("snapshot")).path("body").path("type").asText())
                .isEqualTo("SHORT_ANSWER");

        List<Map<String, Object>> newDsVanSets = jdbc.queryForList("""
                SELECT q.id, q.source_code, c.type AS pos9_type
                FROM questionbank.question q
                JOIN questionbank.question c ON c.parent_id = q.id AND c.position = 9 AND c.deleted_at IS NULL
                WHERE q.source_code LIKE 'DS-Q-TSA-VAN-V2-%'
                  AND q.parent_id IS NULL AND q.status = 'READY' AND q.deleted_at IS NULL
                ORDER BY q.source_code
                """);
        assertThat(newDsVanSets).hasSize(6);
        assertThat(newDsVanSets).allSatisfy(row -> assertThat(row.get("pos9_type")).isEqualTo("SHORT_ANSWER"));

        // Re-running migration + seeders is a strict no-op.
        int totalBeforeRerun = jdbc.queryForObject("SELECT count(*) FROM questionbank.question", Integer.class);
        executeSqlFile(RETIRE_MIGRATION);
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                jdbc.execute((ConnectionCallback<Void>) connection -> {
                    ScriptUtils.executeSqlScript(connection, new ClassPathResource(TSA_SEED));
                    return null;
                }));
        assertThat(questionPoolBuilder.build().created()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM questionbank.question", Integer.class))
                .isEqualTo(totalBeforeRerun);

        // 3c. Generating a TSA_PART_READING paper succeeds with 20 questions (2 passages x 10), pos 10 SHORT_ANSWER.
        UUID readingExamId = TsaPaperReader.lookupExamId(jdbc, "DS-TSA-PART-READING");
        ServingExam serving = publishedExams.findServing(readingExamId).orElseThrow();
        String partId = serving.version().parts().getFirst().id();
        GeneratedPaper paper = solver.generate(
                readingExamId, serving.version().versionNo(), List.of(partId), List.of(), 20261209L, Set.of());
        List<NumberedQuestion> units = TsaPaperReader.readPaper(jdbc, mapper, paper);
        assertThat(units).hasSize(20);
        assertThat(units).noneMatch(u -> u.rootQuestionId().equals(legacySeedRootId)
                || u.rootQuestionId().equals(legacyDsRootId));
        assertThat(units.get(9).type()).isEqualTo(QuestionType.SHORT_ANSWER);
        assertThat(units.get(19).type()).isEqualTo(QuestionType.SHORT_ANSWER);
    }

    @Test
    void migration2001ResetsStructureHashCleansOptionBlocksAndMapsTsaPos10MatchingToShortAnswer() throws Exception {
        // 1. THPTQG Literature Reading block: QUESTION_SET(ESSAY) -> standalone ESSAY, structure_hash = NULL, block_ref updated.
        UUID vanExamId = insertDraftExam("MIG2001-VAN-" + shortId(), KIND_THPTQG, "SUBJECT", null, "VAN");
        String vanBlockId = UUID.randomUUID().toString();
        String vanParts = """
                {"parts":[{"id":"p1","order":1,"name":"Ngữ văn","sections":[{"id":"s1","subjectCode":"VAN","blocks":[
                  {"id":"%s","name":"Đọc hiểu","questionType":"QUESTION_SET","questionCount":5,"setCount":1,"setSize":5,
                   "childAnswerType":"ESSAY","templateGroupCode":"THPTQG_VAN_READING"}
                ]}]}]}
                """.formatted(vanBlockId);
        insertExamStructure(vanExamId, vanParts, "pass-hash-van");
        insertBlockRef(vanExamId, vanBlockId, "p1", "s1", "QUESTION_SET", new String[] {"QUESTION_SET", "ESSAY"});

        // 2. Legacy TSA_VAN_READING draft with position 10 MATCHING -> SHORT_ANSWER (not null), structure_hash = NULL.
        UUID tsaExamId = insertDraftExam("MIG2001-TSA-" + shortId(), KIND_TSA, "PART", "READING", null);
        String tsaBlockId = UUID.randomUUID().toString();
        String tsaParts = """
                {"parts":[{"id":"p1","order":1,"name":"Đọc hiểu","sections":[{"id":"s1","subjectCode":"VAN","blocks":[
                  {"id":"%s","name":"Bài đọc","questionType":"QUESTION_SET","questionCount":20,"setCount":2,"setSize":10,
                   "templateGroupCode":"TSA_VAN_READING","childConditions":[
                     {"from":1,"to":9,"answerType":"SINGLE_CHOICE"},
                     {"from":10,"to":10,"answerType":"MATCHING","difficultyCode":"VD","label":"Hoàn thành đoạn tóm tắt"}
                   ]}
                ]}]}]}
                """.formatted(tsaBlockId);
        insertExamStructure(tsaExamId, tsaParts, "pass-hash-tsa");
        insertBlockRef(tsaExamId, tsaBlockId, "p1", "s1", "QUESTION_SET",
                new String[] {"QUESTION_SET", "SINGLE_CHOICE", "MATCHING"});

        // 3. Draft with disallowed childAnswerType inside parts[].options[].blocks[].
        UUID optExamId = insertDraftExam("MIG2001-OPT-" + shortId(), KIND_THPTQG, "FULL", null, null);
        String optBlockId = UUID.randomUUID().toString();
        String optParts = """
                {"parts":[{"id":"p1","order":1,"name":"Tự chọn","sections":[],"options":[
                  {"id":"opt1","code":"OPT1","name":"Nhánh 1","sections":[],"blocks":[
                    {"id":"%s","name":"Chùm cũ","questionType":"QUESTION_SET","questionCount":4,"setCount":1,"setSize":4,
                     "childAnswerType":"MULTIPLE_CHOICE"}
                  ]}
                ]}]}
                """.formatted(optBlockId);
        insertExamStructure(optExamId, optParts, "pass-hash-opt");
        insertBlockRef(optExamId, optBlockId, "p1", "opt1", "QUESTION_SET",
                new String[] {"QUESTION_SET", "MULTIPLE_CHOICE"});

        executeSqlFile(STRUCTURE_MIGRATION);

        // Verify THPTQG Van
        Map<String, Object> vanAfter = jdbc.queryForMap(
                "SELECT parts::text AS parts, structure_hash FROM exam.exam_structure WHERE exam_id = ?", vanExamId);
        assertThat(vanAfter.get("structure_hash")).isNull();
        JsonNode vanBlock = mapper.readTree((String) vanAfter.get("parts")).at("/parts/0/sections/0/blocks/0");
        assertThat(vanBlock.path("questionType").asText()).isEqualTo("ESSAY");
        assertThat(vanBlock.path("childAnswerType").isNull()).isTrue();
        Map<String, Object> vanRef = jdbc.queryForMap(
                "SELECT question_type, answer_types::text AS answer_types FROM exam.exam_block_ref WHERE exam_id = ? AND block_id = ?",
                vanExamId, vanBlockId);
        assertThat(vanRef.get("question_type")).isEqualTo("ESSAY");
        assertThat(vanRef.get("answer_types")).isEqualTo("{ESSAY}");

        // Verify TSA Reading position 10 -> SHORT_ANSWER
        Map<String, Object> tsaAfter = jdbc.queryForMap(
                "SELECT parts::text AS parts, structure_hash FROM exam.exam_structure WHERE exam_id = ?", tsaExamId);
        assertThat(tsaAfter.get("structure_hash")).isNull();
        JsonNode tsaPos10 = mapper.readTree((String) tsaAfter.get("parts"))
                .at("/parts/0/sections/0/blocks/0/childConditions/1");
        assertThat(tsaPos10.path("answerType").asText()).isEqualTo("SHORT_ANSWER");
        String tsaRefTypes = jdbc.queryForObject(
                "SELECT answer_types::text FROM exam.exam_block_ref WHERE exam_id = ? AND block_id = ?",
                String.class, tsaExamId, tsaBlockId);
        assertThat(tsaRefTypes).isEqualTo("{QUESTION_SET,SINGLE_CHOICE,SHORT_ANSWER}");

        // Verify options[].blocks[] cleaned & structure_hash reset
        Map<String, Object> optAfter = jdbc.queryForMap(
                "SELECT parts::text AS parts, structure_hash FROM exam.exam_structure WHERE exam_id = ?", optExamId);
        assertThat(optAfter.get("structure_hash")).isNull();
        JsonNode optBlock = mapper.readTree((String) optAfter.get("parts")).at("/parts/0/options/0/blocks/0");
        assertThat(optBlock.path("childAnswerType").isNull()).isTrue();
        String optRefTypes = jdbc.queryForObject(
                "SELECT answer_types::text FROM exam.exam_block_ref WHERE exam_id = ? AND block_id = ?",
                String.class, optExamId, optBlockId);
        assertThat(optRefTypes).isEqualTo("{QUESTION_SET}");
    }

    private void insertLegacyMatchingSet(
            UUID rootId, String rootCode, String sourceCode,
            UUID pos9ChildId, String pos9ChildCode, String pos9Content) {
        String matchingBody = """
                {"type":"MATCHING","reuseRight":false,
                 "left":[{"id":"l1","content":"<p>L1</p>"}],
                 "right":[{"id":"r1","content":"<p>R1</p>"}],
                 "pairs":[{"leftId":"l1","rightId":"r1","points":1}]}
                """;
        String setBody = """
                {"type":"QUESTION_SET","passage":"<p>Legacy passage</p>","children":[
                  {"id":"%s","type":"MATCHING","content":"%s","body":%s,"points":1,
                   "gradeItemId":"%s","levelItemId":"%s","knowledgeItemIds":[]}
                ]}
                """.formatted(pos9ChildId, pos9Content, matchingBody, GRADE_G12, LEVEL_VD);

        jdbc.update("""
                INSERT INTO questionbank.question
                    (id, code, type, status, parent_id, position, subject_item_id, grade_item_id, level_item_id,
                     points, current_version_no, source_code, source_code_normalized, content_text, search_text)
                VALUES (?, ?, 'QUESTION_SET', 'READY', NULL, NULL, ?, ?, ?, 1, 1, ?, ?, 'legacy set', ?)
                """,
                rootId, rootCode, SUBJECT_VAN, GRADE_G12, LEVEL_TH,
                sourceCode, sourceCode == null ? null : sourceCode.toUpperCase(), rootCode.toLowerCase());
        jdbc.update("""
                INSERT INTO questionbank.question
                    (id, code, type, status, parent_id, position, subject_item_id, grade_item_id, level_item_id,
                     points, current_version_no, content_text, search_text)
                VALUES (?, ?, 'MATCHING', 'READY', ?, 9, ?, ?, ?, 1, 1, 'legacy matching', ?)
                """,
                pos9ChildId, pos9ChildCode, rootId, SUBJECT_VAN, GRADE_G12, LEVEL_VD, pos9ChildCode.toLowerCase());
        jdbc.update("""
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot, ready_at)
                VALUES (?, 1, jsonb_build_object('subjectItemId', ?::uuid, 'gradeItemId', ?::uuid,
                    'levelItemId', ?::uuid, 'points', 1, 'content', '<p>Legacy set</p>', 'body', ?::jsonb), now())
                """,
                rootId, SUBJECT_VAN, GRADE_G12, LEVEL_TH, setBody);
        jdbc.update("""
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot, ready_at)
                VALUES (?, 1, jsonb_build_object('subjectItemId', ?::uuid, 'gradeItemId', ?::uuid,
                    'levelItemId', ?::uuid, 'points', 1, 'content', ?, 'body', ?::jsonb), now())
                """,
                pos9ChildId, SUBJECT_VAN, GRADE_G12, LEVEL_VD, pos9Content, matchingBody);
    }

    private UUID insertLegacyAttemptItem(UUID examId, UUID rootId, UUID childId) {
        UUID attemptId = UUID.randomUUID();
        UUID partId = UUID.randomUUID();
        UUID parentItemId = UUID.randomUUID();
        UUID childItemId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO attempt.attempt
                    (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name, exam_kind_code,
                     scope, timing, navigation_mode, seed, generation_token, state, result_view)
                VALUES (?, ?, ?, 1, ?, ?, 'Legacy TSA Attempt', 'TSA', 'PART', 'PER_PART', 'FREE', 1, ?, 'SCORED', 'SCORE_AND_ANSWERS')
                """,
                attemptId, UUID.randomUUID(), examId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        jdbc.update("""
                INSERT INTO attempt.attempt_part
                    (id, attempt_id, part_code, part_name, ord, state, seed)
                VALUES (?, ?, 'READING', 'Đọc hiểu', 1, 'CLOSED', 1)
                """,
                partId, attemptId);
        jdbc.update("""
                INSERT INTO attempt.attempt_item
                    (id, attempt_id, part_id, section_id, block_id, ord, unit_count, question_id, question_version_no,
                     question_type, points_max)
                VALUES (?, ?, ?, 'sec-1', 'blk-1', 1, 1, ?, 1, 'QUESTION_SET', 1)
                """,
                parentItemId, attemptId, partId, rootId);
        jdbc.update("""
                INSERT INTO attempt.attempt_item
                    (id, attempt_id, part_id, section_id, block_id, parent_item_id, ord, display_no, unit_count,
                     question_id, question_version_no, question_type, points_max)
                VALUES (?, ?, ?, 'sec-1', 'blk-1', ?, 2, 10, 1, ?, 1, 'MATCHING', 1)
                """,
                childItemId, attemptId, partId, parentItemId, childId);
        return attemptId;
    }

    private void insertUsageLedger(UUID rootId, UUID examId) {
        jdbc.update("""
                INSERT INTO questionbank.question_usage_ledger
                    (question_id, version_no, kind, exam_id, first_at)
                VALUES (?, 1, 'ATTEMPT', ?, now())
                """,
                rootId, examId);
    }

    private void assertLegacySetPreserved(
            UUID legacyRootId, UUID legacyChildId, UUID attemptId, UUID examId,
            String originalRootCode, String expectedChildContent) throws Exception {
        Map<String, Object> root = jdbc.queryForMap(
                "SELECT code, status FROM questionbank.question WHERE id = ?", legacyRootId);
        assertThat(root.get("status")).isEqualTo("RETIRED");
        assertThat((String) root.get("code"))
                .startsWith("RETIRED-")
                .endsWith("-" + originalRootCode);

        Map<String, Object> resolvedAttemptItem = jdbc.queryForMap("""
                SELECT q.id, q.type, q.status, v.version_no, v.snapshot::text AS snapshot
                FROM attempt.attempt_item ai
                JOIN questionbank.question q ON q.id = ai.question_id
                JOIN questionbank.question_version v
                  ON v.question_id = ai.question_id AND v.version_no = ai.question_version_no
                WHERE ai.attempt_id = ? AND ai.parent_item_id IS NOT NULL
                """, attemptId);
        assertThat(resolvedAttemptItem.get("id")).isEqualTo(legacyChildId);
        assertThat(resolvedAttemptItem.get("type")).isEqualTo("MATCHING");
        assertThat(resolvedAttemptItem.get("status")).isEqualTo("RETIRED");
        assertThat(resolvedAttemptItem.get("version_no")).isEqualTo(1);
        JsonNode snapshot = mapper.readTree((String) resolvedAttemptItem.get("snapshot"));
        assertThat(snapshot.path("content").asText()).isEqualTo(expectedChildContent);
        assertThat(snapshot.path("body").path("type").asText()).isEqualTo("MATCHING");

        Integer ledgerRows = jdbc.queryForObject(
                "SELECT count(*) FROM questionbank.question_usage_ledger WHERE question_id = ? AND version_no = 1 AND kind = 'ATTEMPT' AND exam_id = ?",
                Integer.class, legacyRootId, examId);
        assertThat(ledgerRows).isEqualTo(1);
    }

    private UUID insertDraftExam(String code, UUID examKindId, String scope, String partCode, String subjectCode) {
        UUID id = UUID.randomUUID();
        UUID subjectId = "VAN".equals(subjectCode) ? SUBJECT_VAN : null;
        jdbc.update("""
                INSERT INTO exam.exam
                    (id, code, code_normalized, name, kind_item_id, scope, part_code, subject_item_id,
                     timing, duration_minutes, max_score, status, check_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'SHARED', 60, 10, 'DRAFT', 'VALID')
                """,
                id, code, code.toLowerCase(), code, examKindId, scope, partCode, subjectId);
        return id;
    }

    private void insertExamStructure(UUID examId, String partsJson, String structureHash) {
        jdbc.update("""
                INSERT INTO exam.exam_structure (exam_id, parts, structure_hash, edited)
                VALUES (?, ?::jsonb, ?, true)
                """,
                examId, partsJson, structureHash);
    }

    private void insertBlockRef(
            UUID examId, String blockId, String partId, String sectionId,
            String questionType, String[] answerTypes) {
        jdbc.update("""
                INSERT INTO exam.exam_block_ref
                    (id, exam_id, version_no, block_id, part_id, section_id, subject_item_id, question_type, answer_types)
                VALUES (?, ?, NULL, ?, ?, ?, ?, ?, ?::text[])
                """,
                UUID.randomUUID(), examId, blockId, partId, sectionId, SUBJECT_VAN, questionType,
                "{" + String.join(",", answerTypes) + "}");
    }

    private void executeSqlFile(String classpathLocation) throws Exception {
        try (var in = new ClassPathResource(classpathLocation).getInputStream()) {
            jdbc.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
