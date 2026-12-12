package vn.unicom.thi360.exam.devdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.ExamCheckOrchestrator;
import vn.unicom.thi360.exam.application.ExamDiscontinueService;
import vn.unicom.thi360.exam.application.ExamListingService;
import vn.unicom.thi360.exam.application.ExamPublishService;
import vn.unicom.thi360.exam.application.ExamService;
import vn.unicom.thi360.exam.application.ExamTemplateService;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.questionbank.application.QuestionAssetService;
import vn.unicom.thi360.questionbank.application.QuestionService;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.questionbank.application.DevQuestionAssetSeeder;
import vn.unicom.thi360.questionbank.domain.QuestionAssetRefCollector;
import vn.unicom.thi360.questionbank.domain.QuestionSnapshot;
import vn.unicom.thi360.questionbank.devdata.PublishedQuestionPoolBuilder;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import vn.unicom.thi360.support.PublishedExamSetSupport;
import vn.unicom.thi360.support.PublishedExamSetSupport.Built;

/**
 * The published exam set (DS) in a database of its own: every exam published through the real services, each with a
 * valid check and a serving version. The set is built once per JVM by {@link PublishedExamSetSupport}.
 */
class PublishedExamSetIT extends AbstractIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PublishedExamPort port;
    @Autowired QuestionSourcePort source;
    @Autowired ObjectStorage storage;
    @Autowired ExamService exams;
    @Autowired ExamListingService listings;
    @Autowired ExamCheckOrchestrator checks;
    @Autowired ExamPublishService publisher;
    @Autowired ExamDiscontinueService discontinuer;
    @Autowired ExamTemplateService templates;
    @Autowired QuestionService questions;
    @Autowired QuestionAssetService assets;
    @Autowired DevQuestionAssetSeeder seeder;
    @Autowired UserDirectory users;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired vn.unicom.thi360.exam.application.ExamScoringService scoring;

    private PublishedExamSetDefinition definition;
    private Built built;

    @BeforeEach
    void build() {
        built = PublishedExamSetSupport.ensureBuilt(context);
        definition = PublishedExamSetDefinition.load(mapper);
    }

    @Test
    void everyExamIsPublishedWithValidCheck() throws Exception {
        for (var exam : definition.exams()) {
            UUID id = examId(exam.code());
            String expected = exam.code().equals(definition.discontinuedExam()) ? "DISCONTINUED" : "PUBLISHED";
            assertThat(jdbc.queryForObject("SELECT status FROM exam.exam WHERE id = ?", String.class, id))
                    .as("status of %s", exam.code()).isEqualTo(expected);
            JsonNode check = mapper.readTree(jdbc.queryForObject(
                    "SELECT result::text FROM exam.exam_check_run WHERE exam_id = ?", String.class, id));
            assertThat(check.path("status").asText()).as("check of %s", exam.code()).isEqualTo("VALID");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_version v JOIN exam.exam_check_run c "
                    + "ON c.id = v.check_run_id WHERE v.exam_id = ? AND v.state = 'SERVING'", Integer.class, id))
                    .as("serving version of %s", exam.code()).isPositive();
            assertThat(port.findServing(id)).as("port reads %s", exam.code()).isPresent();
        }
    }

    @Test
    void rerunCreatesNothing() {
        long exams = count("SELECT count(*) FROM exam.exam");
        long versions = count("SELECT count(*) FROM exam.exam_version");
        long questions = count("SELECT count(*) FROM questionbank.question");
        long seedTsaQuestions = count("SELECT count(*) FROM questionbank.question WHERE code LIKE 'SEED-TSA-%'");
        assertThat(seedTsaQuestions).isPositive();
        Map<UUID, Long> sourceRevisions = sourceRevisions();
        assertThat(sourceRevisions).isNotEmpty();
        long questionKnowledge = count("SELECT count(*) FROM questionbank.question_knowledge");
        long knowledgeNodes = count("SELECT count(*) FROM catalog.catalog_item "
                + "WHERE group_id = '00000000-0000-7000-8100-000000000009'");
        long knowledgeRefs = count("SELECT count(*) FROM catalog.catalog_item_ref r "
                + "JOIN catalog.catalog_item i ON i.id = r.item_id "
                + "WHERE i.group_id = '00000000-0000-7000-8100-000000000009'");
        long catalogRevision = count("SELECT revision FROM catalog.catalog_revision WHERE id = 1");
        var questionReport = context.getBean(PublishedQuestionPoolBuilder.class).build();
        var examReport = context.getBean(PublishedExamSetBuilder.class).build();
        // Wrap in one transaction because R__seed_tsa_questionbank_dev_data.sql uses ON COMMIT DROP temp tables.
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                jdbc.execute((ConnectionCallback<Void>) connection -> {
                    ScriptUtils.executeSqlScript(connection,
                            new ClassPathResource("db/devdata/R__seed_tsa_questionbank_dev_data.sql"));
                    return null;
                }));
        assertThat(questionReport.created()).isZero();
        assertThat(examReport.built()).isZero();
        assertThat(examReport.existing()).isEqualTo(definition.exams().size());
        assertThat(count("SELECT count(*) FROM exam.exam")).isEqualTo(exams);
        assertThat(count("SELECT count(*) FROM exam.exam_version")).isEqualTo(versions);
        assertThat(count("SELECT count(*) FROM questionbank.question")).isEqualTo(questions);
        assertThat(count("SELECT count(*) FROM questionbank.question WHERE code LIKE 'SEED-TSA-%'"))
                .isEqualTo(seedTsaQuestions);
        assertThat(sourceRevisions()).isEqualTo(sourceRevisions);
        assertThat(count("SELECT count(*) FROM questionbank.question_knowledge")).isEqualTo(questionKnowledge);
        assertThat(count("SELECT count(*) FROM catalog.catalog_item "
                + "WHERE group_id = '00000000-0000-7000-8100-000000000009'")).isEqualTo(knowledgeNodes);
        assertThat(count("SELECT count(*) FROM catalog.catalog_item_ref r "
                + "JOIN catalog.catalog_item i ON i.id = r.item_id "
                + "WHERE i.group_id = '00000000-0000-7000-8100-000000000009'")).isEqualTo(knowledgeRefs);
        assertThat(count("SELECT revision FROM catalog.catalog_revision WHERE id = 1")).isEqualTo(catalogRevision);
    }

    @Test
    void arabicLocaleRerunRetainsAsciiQuestionCodes() {
        List<String> before = jdbc.queryForList("SELECT source_code FROM questionbank.question "
                + "WHERE source_code LIKE 'DS-Q-%' ORDER BY source_code", String.class);
        assertThat(before).contains("DS-Q-HSCA-HOA-SA-001", "DS-Q-HSCA-HOA-SA-012");
        java.util.Locale previous = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"));
            assertThat(context.getBean(PublishedQuestionPoolBuilder.class).build().created()).isZero();
        } finally {
            java.util.Locale.setDefault(previous);
        }
        assertThat(jdbc.queryForList("SELECT source_code FROM questionbank.question "
                + "WHERE source_code LIKE 'DS-Q-%' ORDER BY source_code", String.class)).isEqualTo(before);
    }

    @Test
    void imageReadyFailureRollsBackAndDraftCanResume() {
        String code = "DS-Q-IMAGE-001";
        UUID original = jdbc.queryForObject("SELECT id FROM questionbank.question WHERE source_code = ?", UUID.class, code);
        var failingQuestions = Mockito.mock(QuestionService.class, org.mockito.AdditionalAnswers.delegatesTo(questions));
        Mockito.doAnswer(call -> {
            var request = (vn.unicom.thi360.questionbank.api.BulkQuestionStatusRequest) call.getArgument(1);
            return new vn.unicom.thi360.questionbank.api.BulkQuestionStatusResult(List.of(), List.of(
                    new vn.unicom.thi360.questionbank.api.BulkQuestionStatusResult.Skipped(
                            request.ids().getFirst(), "NOT_READY", "injected")));
        }).when(failingQuestions).bulkReady(Mockito.anyString(), Mockito.any());
        var builder = new PublishedQuestionPoolBuilder(failingQuestions, assets, seeder, storage, users, jdbc,
                mapper, transactionManager);
        try {
            jdbc.update("UPDATE questionbank.question SET source_code = ?, source_code_normalized = ? WHERE id = ?",
                    "TEMP-IMAGE", "TEMP-IMAGE", original);
            jdbc.update("UPDATE questionbank.question_source_code_claim SET source_code_normalized = ? "
                    + "WHERE question_id = ?", "TEMP-IMAGE", original);
            assertThatThrownBy(builder::build).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("cannot be taken to READY");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM questionbank.question WHERE source_code = ?",
                    Integer.class, code)).isZero();
        } finally {
            jdbc.update("UPDATE questionbank.question_source_code_claim SET source_code_normalized = ? "
                    + "WHERE question_id = ?", code, original);
            jdbc.update("UPDATE questionbank.question SET source_code = ?, source_code_normalized = ? WHERE id = ?",
                    code, code, original);
        }
        try {
            jdbc.update("UPDATE questionbank.question SET status = 'DRAFT' WHERE id = ?", original);
            context.getBean(PublishedQuestionPoolBuilder.class).build();
            assertThat(jdbc.queryForObject("SELECT status FROM questionbank.question WHERE id = ?",
                    String.class, original)).isEqualTo("READY");
        } finally {
            jdbc.update("UPDATE questionbank.question SET status = 'READY' WHERE id = ?", original);
        }
    }

    @Test
    void resumesAfterPartialRun() {
        // A run that stopped leaves a complete exam, a draft, or nothing: take one exam back to a draft and remove another.
        UUID draft = examId("DS-SPT-INFORMATICS-MINI");
        UUID gone = examId("DS-THPTQG-INFORMATICS-MINI");
        jdbc.update("DELETE FROM exam.exam_version WHERE exam_id IN (?, ?)", draft, gone);
        jdbc.update("DELETE FROM exam.exam_block_ref WHERE exam_id IN (?, ?) AND version_no IS NOT NULL", draft, gone);
        jdbc.update("DELETE FROM exam.exam_listing WHERE exam_id = ?", gone);
        jdbc.update("DELETE FROM exam.exam WHERE id = ?", gone);
        jdbc.update("UPDATE exam.exam SET status = 'DRAFT', serving_version = NULL, has_unpublished_changes = true "
                + "WHERE id = ?", draft);
        long exams = count("SELECT count(*) FROM exam.exam WHERE code LIKE 'DS-%'");

        PublishedExamSetBuilder.Report report;
        try {
            report = context.getBean(PublishedExamSetBuilder.class).build();
        } finally {
            // Leave the shared database complete for the other cases whatever happened.
            context.getBean(PublishedExamSetBuilder.class).build();
        }

        assertThat(report.built()).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM exam.exam WHERE code LIKE 'DS-%'")).isEqualTo(exams + 1);
        for (String code : List.of("DS-SPT-INFORMATICS-MINI", "DS-THPTQG-INFORMATICS-MINI")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam WHERE code = ? AND status = 'PUBLISHED'",
                    Integer.class, code)).as(code).isEqualTo(1);
            assertThat(port.findServing(examId(code))).as(code).isPresent();
        }
        assertThat(count("SELECT count(*) FROM (SELECT code FROM exam.exam GROUP BY code HAVING count(*) > 1) d")).isZero();
    }

    /**
     * AC-4, R1-6: a real build interrupted by a failing exam commits the exams before it, leaves no partial exam or
     * version behind for the failed one, and the next run finishes it with exactly one serving version.
     */
    @Test
    void interruptedBuildLeavesNoPartialExamAndResumes() {
        // Take the two exams the builder meets first back to nothing, so the next build really creates them.
        var first = definition.exams().get(0);
        var second = definition.exams().get(1);
        List<String> questionCodes = jdbc.queryForList("SELECT source_code FROM questionbank.question "
                + "WHERE source_code LIKE 'DS-Q-%' ORDER BY source_code", String.class);
        for (var exam : List.of(first, second)) {
            UUID id = examId(exam.code());
            jdbc.update("DELETE FROM exam.exam_version WHERE exam_id = ?", id);
            jdbc.update("DELETE FROM exam.exam_block_ref WHERE exam_id = ? AND version_no IS NOT NULL", id);
            jdbc.update("DELETE FROM exam.exam_listing WHERE exam_id = ?", id);
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", id);
        }
        // The check of the second exam fails: its transaction rolls back after the first exam has committed.
        ExamCheckOrchestrator spy = Mockito.spy(checks);
        var checkCalls = new java.util.concurrent.atomic.AtomicInteger();
        var failedId = new java.util.concurrent.atomic.AtomicReference<UUID>();
        Mockito.doAnswer(call -> {
            if (checkCalls.incrementAndGet() == 2) {
                failedId.set(call.getArgument(0));
                throw new IllegalStateException("injected check failure");
            }
            return call.callRealMethod();
        }).when(spy).check(Mockito.any(UUID.class), Mockito.any(), Mockito.any(), Mockito.isNull());
        var builder = new PublishedExamSetBuilder(exams, listings, spy, publisher, discontinuer, templates, users,
                jdbc, mapper, transactionManager, entityManager, scoring);
        try {
            assertThatThrownBy(builder::build)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining(second.code());
            // Immediately after the failure: the first exam is complete, the second left nothing behind.
            assertThat(jdbc.queryForObject("SELECT status FROM exam.exam WHERE code = ?", String.class, first.code()))
                    .as("first exam committed").isEqualTo("PUBLISHED");
            assertThat(count("SELECT count(*) FROM exam.exam WHERE code = '" + second.code() + "'"))
                    .as("no partial exam of %s", second.code()).isZero();
            assertThat(failedId.get()).isNotNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?",
                    Integer.class, failedId.get())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_listing WHERE exam_id = ?",
                    Integer.class, failedId.get())).isZero();
        } finally {
            // Resume with the real builder; the failed exam finishes, nothing is duplicated.
            context.getBean(PublishedExamSetBuilder.class).build();
        }
        for (var exam : definition.exams()) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = "
                    + "(SELECT id FROM exam.exam WHERE code = ?) AND state = 'SERVING'",
                    Integer.class, exam.code())).as("serving versions of %s", exam.code()).isEqualTo(1);
        }
        assertThat(jdbc.queryForList("SELECT source_code FROM questionbank.question "
                + "WHERE source_code LIKE 'DS-Q-%' ORDER BY source_code", String.class)).isEqualTo(questionCodes);
    }

    @Test
    void buildsWithinSixtySeconds() {
        assertThat(built.totalMillis()).as("questions %d ms, exams %d ms", built.questionMillis(), built.examMillis())
                .isLessThan(60_000L);
    }

    @Test
    void fullExamsServeEveryPath() throws Exception {
        ServingExam hsa = serving("DS-HSA-FULL");
        assertThat(hsa.servingPaths()).extracting(path -> path.choices().getFirst().code())
                .containsExactlyInAnyOrder("SCIENCE", "ANH");
        PublishedExamPort.Option science = hsa.version().parts().get(2).options().stream()
                .filter(option -> "SCIENCE".equals(option.code())).findFirst().orElseThrow();
        assertThat(science.countsByPick()).containsExactly(17, 17, 16);
        assertThat(science.sections()).extracting(PublishedExamPort.Section::subjectCode)
                .containsExactlyInAnyOrder("LY", "HOA", "SINH", "SU", "DIA");
        assertThat(science.sections()).allSatisfy(section -> assertThat(section.questionCount()).isEqualTo(17));
        assertThat(hsa.servingPaths()).allSatisfy(path -> assertThat(path.questionCount()).isEqualTo(150));

        ServingExam qda = serving("DS-QDA-FULL");
        Set<String> codes = qda.servingPaths().stream().flatMap(path -> path.combinations().stream())
                .map(PublishedExamPort.Combination::code).collect(Collectors.toSet());
        assertThat(codes).containsExactlyInAnyOrder("QD01", "QD02", "QD03", "QD04", "QD05");
    }

    @Test
    void bcaFullHasManualGrading() throws Exception {
        UUID id = examId("DS-BCA-FULL");
        assertThat(jdbc.queryForObject("SELECT result::text FROM exam.exam_check_run WHERE exam_id = ?", String.class, id))
                .contains("MANUAL_GRADING_REQUIRED");
        assertThat(jdbc.queryForObject("SELECT parts::text FROM exam.exam_version WHERE exam_id = ? ORDER BY version_no "
                + "DESC LIMIT 1", String.class, id)).contains("\"questionType\": \"ESSAY\"");
    }

    @Test
    void partialScopesFollowTheirTemplates() {
        record Expect(String exam, String template, int questions, String points) { }
        for (Expect expect : List.of(new Expect("DS-VACT-PART-LANGUAGE", "VACT_PART_LANGUAGE", 60, "600"),
                new Expect("DS-VACT-SUBJECT-TOAN", "VACT_SUBJECT_TOAN", 30, "300"),
                new Expect("DS-THPTQG-MATH-P1", "THPTQG_MATH_2025", 12, "3"))) {
            ServingExam serving = serving(expect.exam());
            assertThat(serving.version().scope()).as(expect.exam()).isEqualTo(
                    expect.exam().contains("PART") || expect.exam().endsWith("P1") ? "PART" : "SUBJECT");
            assertThat(jdbc.queryForObject("SELECT template_code FROM exam.exam WHERE code = ?", String.class, expect.exam()))
                    .isEqualTo(expect.template());
            var path = serving.servingPaths().getFirst();
            assertThat(path.questionCount()).as("questions of %s", expect.exam()).isEqualTo(expect.questions());
            assertThat(path.maxPoints()).as("points of %s", expect.exam()).isEqualByComparingTo(new BigDecimal(expect.points()));
        }
    }

    @Test
    void reviewExamIsPublished() {
        ServingExam review = serving(definition.reviewExam());
        assertThat(review.version().buildMode()).isEqualTo("REVIEW");
        assertThat(jdbc.queryForObject("SELECT build_mode FROM exam.exam WHERE code = ?", String.class,
                definition.reviewExam())).isEqualTo("REVIEW");
        assertThat(review.status()).isEqualTo("PUBLISHED");
    }

    @Test
    void informaticsServesBothBranches() {
        for (String code : List.of("DS-SPT-INFORMATICS", "DS-THPTQG-INFORMATICS")) {
            assertThat(serving(code).servingPaths()).as(code).extracting(path -> path.choices().getFirst().code())
                    .containsExactlyInAnyOrder("CS", "ICT");
        }
    }

    /**
     * E24 sale states plus E26 on the actual serving listings: the price, attempts and result view the EX-1 publish
     * froze are what the constants file declares (R1-8).
     */
    @Test
    void saleStatesMatchTheConstants() throws Exception {
        ServingExam discontinued = serving(definition.discontinuedExam());
        assertThat(discontinued.status()).isEqualTo("DISCONTINUED");
        ServingExam voucher = serving(definition.voucherExam());
        assertThat(voucher.status()).isEqualTo("PUBLISHED");
        assertThat(voucher.version().listing().listPriceVnd()).isGreaterThan(0L);
        JsonNode benefits;
        try (var in = new org.springframework.core.io.ClassPathResource(PublishedExamSetDefinition.RESOURCE)
                .getInputStream()) {
            benefits = mapper.readTree(in).path("listingBenefits");
        }
        assertThat(benefits.path("aiExplanation").isBoolean()).isTrue();
        assertThat(benefits.path("strengthWeakness").isBoolean()).isTrue();
        assertThat(benefits.has("practice")).isFalse();
        for (var exam : definition.exams()) {
            var listing = serving(exam.code()).version().listing();
            assertThat(listing).as("serving listing of %s", exam.code()).isNotNull();
            assertThat(listing.listPriceVnd()).as("price of %s", exam.code()).isEqualTo(exam.listing().priceVnd());
            assertThat(listing.attemptsGranted()).as("attempts of %s", exam.code())
                    .isEqualTo(exam.listing().attemptsGranted());
            assertThat(listing.benefitAiExplanation()).as("AI benefit of %s", exam.code())
                    .isEqualTo(benefits.path("aiExplanation").asBoolean());
            assertThat(listing.benefitStrengthWeakness()).as("analysis benefit of %s", exam.code())
                    .isEqualTo(benefits.path("strengthWeakness").asBoolean());
            if (listing.listPriceVnd() != null && listing.listPriceVnd() > 0) {
                assertThat(listing.listPriceVnd()).as("price of %s (E26)", exam.code())
                        .isGreaterThanOrEqualTo(10_000L);
            }
        }
    }

    @Test
    void miniCopiesExistExceptFixedCounts() {
        for (var exam : definition.exams()) {
            if (!"MAIN".equals(exam.purpose())) {
                continue;
            }
            if ("TSA".equals(exam.kind())) {
                assertThat(exam.miniCode()).as("TSA exam %s has no mini", exam.code()).isNull();
                assertThat(count("SELECT count(*) FROM exam.exam WHERE code = '" + exam.code() + "-MINI'")).isZero();
                continue;
            }
            // The set was built while some templates fixed their counts; it keeps those exams without a mini copy
            // after uniworkos 1765/1769 unlocked every template, so the definition (miniCode) decides.
            boolean locked = exam.miniCode() == null;
            if (locked) {
                assertThat(exam.miniCode()).as("locked template of %s has no mini", exam.code()).isNull();
                assertThat(count("SELECT count(*) FROM exam.exam WHERE code = '" + exam.code() + "-MINI'")).isZero();
                continue;
            }
            assertThat(exam.miniCode()).as("mini of %s", exam.code()).isEqualTo(exam.code() + "-MINI");
            ServingExam mini = serving(exam.miniCode());
            ServingExam main = serving(exam.code());
            assertThat(mini.status()).isEqualTo("PUBLISHED");
            assertThat(mini.servingPaths().getFirst().questionCount()).as("questions of %s", exam.miniCode())
                    .isLessThan(main.servingPaths().getFirst().questionCount());
            assertThat(mini.version().scope()).isEqualTo(main.version().scope());
        }
        assertThat(count("SELECT count(*) FROM exam.exam WHERE code = 'DS-VACT-FULL-MINI'")).isZero();
    }

    @Test
    void constantsMatchBuiltData() {
        Set<String> codes = new HashSet<>();
        for (var exam : definition.exams()) {
            codes.add(exam.code());
            assertThat(examId(exam.code())).isNotNull();
            assertThat(exam.productCode()).as("product code of %s is the exam code (TM E3)", exam.code())
                    .isEqualTo(exam.code());
        }
        assertThat(jdbc.queryForList("SELECT code FROM exam.exam WHERE code LIKE 'DS-%'", String.class))
                .as("every exam the builder made is in the constants file").containsExactlyInAnyOrderElementsOf(codes);
        for (var account : definition.accounts()) {
            assertThat(count("SELECT count(*) FROM identity.user_account WHERE username = '" + account.username() + "'"))
                    .as(account.username()).isEqualTo(1);
        }
        for (String special : List.of(definition.discontinuedExam(), definition.voucherExam(),
                definition.scoreOnlyExam(), definition.reviewExam())) {
            assertThat(codes).contains(special);
        }
    }

    @Test
    void scoreOnlyExamIsPublished() {
        ServingExam serving = serving(definition.scoreOnlyExam());
        assertThat(serving.status()).isEqualTo("PUBLISHED");
    }

    @Test
    void hscaVsatArePublished() {
        record Expect(String exam, String kind) { }
        for (Expect expect : List.of(new Expect("DS-HSCA-TOAN", "HSCA"), new Expect("DS-HSCA-ANH", "HSCA"),
                new Expect("DS-HSCA-HOA", "HSCA"), new Expect("DS-VSAT-TOAN", "VSAT"), new Expect("DS-VSAT-VAN", "VSAT"),
                new Expect("DS-VSAT-ANH", "VSAT"))) {
            ServingExam serving = serving(expect.exam());
            assertThat(serving.status()).as(expect.exam()).isEqualTo("PUBLISHED");
            assertThat(serving.version().kindCode()).as(expect.exam()).isEqualTo(expect.kind());
        }
        var vsatEnglish = serving("DS-VSAT-ANH").version().parts().getFirst().displaySegments();
        assertThat(vsatEnglish).extracting(PublishedExamPort.Segment::code).hasSize(4);
        Set<String> audio = serving("DS-HSCA-ANH").version().parts().stream()
                .flatMap(part -> part.sections().stream()).map(PublishedExamPort.Section::audioRequirement)
                .collect(Collectors.toSet());
        assertThat(audio).contains("REQUIRED", "FORBIDDEN");
    }

    @Test
    void tsaExamsArePublished() {
        record Expect(String exam, int parts, int questions) { }
        for (Expect expect : List.of(
                new Expect("DS-TSA-FULL", 3, 100),
                new Expect("DS-TSA-PART-READING", 1, 20),
                new Expect("DS-TSA-SUBJECT-HOA", 1, 13))) {
            ServingExam serving = serving(expect.exam());
            assertThat(serving.status()).as(expect.exam()).isEqualTo("PUBLISHED");
            assertThat(serving.version().kindCode()).as(expect.exam()).isEqualTo("TSA");
            assertThat(serving.version().parts()).as(expect.exam()).hasSize(expect.parts());
            var path = serving.servingPaths().getFirst();
            assertThat(path.questionCount()).as("questions of %s", expect.exam()).isEqualTo(expect.questions());
            assertThat(path.maxPoints()).as("points of %s", expect.exam())
                    .isEqualByComparingTo(BigDecimal.valueOf(expect.questions()));
        }
    }

    @Test
    void listeningAudioIsStoredInE2eProfile() {
        Profile profile = DevQuestionAssetSeeder.class.getAnnotation(Profile.class);
        assertThat(profile.value()).contains("e2e");
        context.getBean(DevQuestionAssetSeeder.class).seed();
        // Scope to the 2B dev-seed and DS pool audio assets: other ITs sharing the DS database
        // may retain soft-deleted synthetic question_asset rows (e.g. questions/test-audio/...)
        // whose bytes lived in a separate Spring context's in-memory ObjectStorage.
        List<String> keys = jdbc.queryForList("SELECT object_key FROM questionbank.question_asset "
                + "WHERE mime LIKE 'audio/%' "
                + "AND (starts_with(object_key, 'questions/dev-seed/') OR file_name = 'ds-listening.mp3')",
                String.class);
        assertThat(keys).isNotEmpty();
        assertThat(keys).anyMatch(key -> key.startsWith("questions/dev-seed/"));
        assertThat(keys).allSatisfy(key -> assertThat(storage.exists(key)).as(key).isTrue());
        // Every active question with a listening file (the 2B sample and the ones of the set) has it in the store.
        assertThat(count("SELECT count(DISTINCT r.question_id) FROM questionbank.question_asset_ref r "
                + "JOIN questionbank.question_asset a ON a.id = r.asset_id "
                + "JOIN questionbank.question q ON q.id = r.question_id "
                + "WHERE q.deleted_at IS NULL AND a.mime LIKE 'audio/%' "
                + "AND (starts_with(a.object_key, 'questions/dev-seed/') OR a.file_name = 'ds-listening.mp3')"))
                .isGreaterThanOrEqualTo(50);
    }

    /**
     * AC-21, R1-3: the pictured question is reachable through the serving version of the named exam — a real block of
     * {@code DS-HSA-SUBJECT-TOAN}, turned back into the source filter the solver would build, accepts it — and each
     * declared image is stored under its own role and reads bytes.
     */
    @Test
    void imageQuestionHasStoredAssets() throws Exception {
        JsonNode image = mapper.readTree(new org.springframework.core.io.ClassPathResource(
                PublishedExamSetDefinition.RESOURCE).getInputStream()).path("imageQuestion");
        String examCode = image.path("examCode").asText();
        assertThat(serving(examCode).status()).isEqualTo("PUBLISHED");
        UUID question = jdbc.queryForObject("SELECT id FROM questionbank.question WHERE source_code = ?", UUID.class,
                image.path("questionCode").asText());
        JsonNode snapshot = mapper.readTree(jdbc.queryForObject("SELECT v.snapshot::text FROM questionbank.question q "
                + "JOIN questionbank.question_version v ON v.question_id = q.id AND v.version_no = q.current_version_no "
                + "WHERE q.id = ?", String.class, question));
        String prompt = snapshot.path("content").asText();
        String solution = snapshot.path("solution").asText();
        Set<UUID> expectedIds = new HashSet<>();
        List<String> optionHtmls = new java.util.ArrayList<>();
        snapshot.path("body").path("options").forEach(node -> optionHtmls.add(node.path("content").asText()));
        // Each declared image sits in its own role in the snapshot and its bytes read back from storage.
        for (JsonNode asset : image.path("assets")) {
            String file = asset.path("fileName").asText();
            var row = jdbc.queryForMap("SELECT id, object_key FROM questionbank.question_asset WHERE file_name = ? "
                    + "AND kind = 'IMAGE'", file);
            UUID id = UUID.fromString(row.get("id").toString());
            byte[] expected = new org.springframework.core.io.ClassPathResource("devdata/assets/" + file)
                    .getInputStream().readAllBytes();
            assertThat(storage.get((String) row.get("object_key"))).as(file).isPresent()
                    .hasValueSatisfying(bytes -> assertThat(bytes).as(file).isEqualTo(expected));
            // Same parser and rule as QuestionAssetRefCollector: an img[data-asset-id] in the declared role,
            // not the bare UUID in the text (R2-1).
            List<String> fields = switch (asset.path("role").asText()) {
                case "PROMPT" -> List.of(prompt);
                case "OPTION" -> optionHtmls;
                case "SOLUTION" -> List.of(solution);
                default -> throw new IllegalStateException("role");
            };
            assertThat(fields.stream().anyMatch(html -> assetIdsIn(html).contains(id)))
                    .as("%s uses %s", asset.path("role").asText(), file).isTrue();
            expectedIds.add(id);
        }
        // The collector reads the stored snapshot as the runtime does and finds every declared image.
        assertThat(QuestionAssetRefCollector.assetIdsOf(mapper.readValue(snapshot.toString(), QuestionSnapshot.class)))
                .as("asset refs of %s", image.path("questionCode").asText()).containsAll(expectedIds);
        assertThat(candidates(examCode, "TOAN")).as("%s is eligible for a real serving block of %s",
                image.path("questionCode").asText(), examCode).contains(question.toString());
    }

    /** Ask the real solver input builder for candidates from the serving snapshot, not a hand-built filter. */
    private Set<String> candidates(String examCode, String subjectCode) {
        String parts = jdbc.queryForObject("SELECT v.parts::text FROM exam.exam_version v "
                + "JOIN exam.exam e ON e.id = v.exam_id WHERE e.code = ? AND v.state = 'SERVING'",
                String.class, examCode);
        var document = new vn.unicom.thi360.exam.domain.ExamStructureCodec(mapper).read(parts);
        var input = context.getBean(vn.unicom.thi360.exam.application.SolverInputBuilder.class)
                .build(serving(examCode).version().kindItemId(), document);
        return input.parts().stream()
                .filter(vn.unicom.thi360.exam.domain.solver.SolvePart.Fixed.class::isInstance)
                .map(vn.unicom.thi360.exam.domain.solver.SolvePart.Fixed.class::cast)
                .flatMap(part -> part.sections().stream())
                .filter(section -> subjectCode.equals(section.subjectCode()))
                .flatMap(section -> section.groups().stream())
                .flatMap(group -> input.candidates().candidatesFor(group).stream())
                .map(candidate -> candidate.questionId())
                .collect(Collectors.toSet());
    }


    @Test
    void hscaChemistryAnswersAreListedInTheConstants() throws Exception {
        JsonNode chemistry = mapper.readTree(new org.springframework.core.io.ClassPathResource(
                PublishedExamSetDefinition.RESOURCE).getInputStream()).path("hscaChemistry");
        assertThat(serving(chemistry.path("examCode").asText()).status()).isEqualTo("PUBLISHED");
        List<String> codes = java.util.stream.IntStream.rangeClosed(1, 30)
                .mapToObj(n -> "DS-Q-HSCA-HOA-SA-%03d".formatted(n)).toList();
        assertThat(chemistry.path("answers").size()).isEqualTo(codes.size());
        int index = 0;
        for (JsonNode answer : chemistry.path("answers")) {
            String code = codes.get(index++);
            JsonNode snapshot = mapper.readTree(jdbc.queryForObject("SELECT v.snapshot::text FROM questionbank.question q "
                    + "JOIN questionbank.question_version v ON v.question_id = q.id AND v.version_no = q.current_version_no "
                    + "WHERE q.source_code = ?", String.class, code));
            assertThat(snapshot.path("body").path("answers").get(0).asText()).as(code).isEqualTo(answer.asText());
            assertThat(snapshot.path("body").path("answerFormat").asText()).as(code)
                    .isEqualTo(chemistry.path("answerFormat").asText());
        }
        assertThat(index).isPositive();
        // UNI-3061: points no longer choose the questions of a group; the tag keeps every short answer the paper can
        // draw on the listed ions and symbols.
        List<String> drawable = jdbc.queryForList("SELECT source_code FROM questionbank.question "
                + "WHERE type = 'SHORT_ANSWER' AND id::text = ANY (?) ORDER BY source_code", String.class,
                (Object) candidates(chemistry.path("examCode").asText(), "HOA").toArray(String[]::new));
        assertThat(drawable).containsExactlyElementsOf(codes);
    }

    private ServingExam serving(String code) {
        Optional<ServingExam> serving = port.findServing(examId(code));
        assertThat(serving).as("serving state of %s", code).isPresent();
        return serving.get();
    }

    /** Asset refs of one HTML field through the real collector (Jsoup {@code img[data-asset-id]}). */
    private static Set<UUID> assetIdsIn(String html) {
        return QuestionAssetRefCollector.assetIdsOf(new QuestionSnapshot(null, null, null, null, null,
                null, null, html, null, null, null, null, null));
    }

    private UUID examId(String code) {
        return jdbc.queryForObject("SELECT id FROM exam.exam WHERE code = ?", UUID.class, code);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private Map<UUID, Long> sourceRevisions() {
        Map<UUID, Long> revisions = new LinkedHashMap<>();
        jdbc.query("SELECT subject_item_id, revision FROM questionbank.question_source_revision ORDER BY subject_item_id",
                rs -> {
                    revisions.put(rs.getObject("subject_item_id", UUID.class), rs.getLong("revision"));
                });
        return revisions;
    }
}
