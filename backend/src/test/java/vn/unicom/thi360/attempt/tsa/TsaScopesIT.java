package vn.unicom.thi360.attempt.tsa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.exam.api.CreateExamRequest;
import vn.unicom.thi360.exam.api.DuplicateExamRequest;
import vn.unicom.thi360.exam.api.ExamOverviewRequest;
import vn.unicom.thi360.exam.api.ExamPublishRequest;
import vn.unicom.thi360.exam.api.UpdateExamInfoRequest;
import vn.unicom.thi360.exam.api.UpdateExamListingRequest;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.support.ForbiddenKeysAssert;

/**
 * Integration tests for TSA scopes (PART, SUBJECT, edited FULL), real republish versioning, real
 * attempt display numbering, and storefront card/detail parity (T18 AC-4; TSA AC 40, 41, 89; T5
 * AC-6, AC-8).
 */
class TsaScopesIT extends AbstractTsaAttemptIT {

    @Test
    void readingPartScopeMatchesAc40AndStorefront() throws Exception {
        String readingCode = tsaExamCode("readingExam");
        ensureStorefrontProductExists(readingCode);

        JsonNode card = listStorefrontCard(readingCode);
        assertThat(card.path("code").asText()).isEqualTo(readingCode);
        assertThat(card.path("format").asText()).isEqualTo("PART");
        assertIntRange(card.path("questionCount"), 20, 20);
        assertIntRange(card.path("durationMinutes"), 30, 30);
        assertThat(card.path("maxPoints").decimalValue()).isEqualByComparingTo("20");
        assertThat(card.path("parts")).hasSize(1);
        assertCardPart(card.path("parts").get(0), "Tư duy Đọc hiểu", 20, 30);

        JsonNode detail = getStorefrontDetail(readingCode);
        assertIntRange(detail.path("questionCount"), 20, 20);
        assertIntRange(detail.path("durationMinutes"), 30, 30);
        assertDecimalRange(detail.path("maxPoints"), "20", "20");
        assertThat(detail.path("parts")).hasSize(1);
        assertDetailPart(detail.path("parts").get(0), "Tư duy Đọc hiểu", 20, 30, "20");
        assertThat(answerTypes(detail.path("parts").get(0)))
                .containsExactly(tuple("QUESTION_SET", 20));

        UUID student = createStudent("tsa-scope-reading");
        GrantOrderResult.Line line = grant(student, readingCode, 2);

        JsonNode prepare = json(performPrepare(student, line.entitlementId()));
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(prepare);
        assertThat(prepare.path("scope").asText()).isEqualTo("PART");
        assertThat(prepare.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(prepare.path("parts")).hasSize(1);
        assertThat(prepare.path("parts").get(0).path("questionCount").asInt()).isEqualTo(20);
        assertThat(prepare.path("parts").get(0).path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(prepare.path("parts").get(0).path("maxPoints").decimalValue())
                .isEqualByComparingTo("20");

        Attempt attempt = startAndAwaitOpen(student, "tsa-reading", line.entitlementId());
        JsonNode state = json(performGetState(student, attempt.getId()));
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(state);
        assertThat(state.path("maxScore").decimalValue()).isEqualByComparingTo("20");
        assertThat(state.path("parts")).hasSize(1);

        JsonNode partView = state.path("parts").get(0);
        assertThat(partView.path("durationMinutes").asInt()).isEqualTo(30);
        assertThat(partView.path("questionCount").asInt()).isEqualTo(20);
        assertThat(java.time.Instant.parse(partView.path("deadlineAt").asText()))
                .isEqualTo(
                        java.time.Instant.parse(partView.path("startedAt").asText())
                                .plus(Duration.ofMinutes(30)));

        List<AttemptItem> allItems =
                attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        List<AttemptItem> sets =
                allItems.stream().filter(i -> i.getQuestionType() == QuestionType.QUESTION_SET).toList();
        List<AttemptItem> answerable =
                allItems.stream().filter(i -> i.getQuestionType() != QuestionType.QUESTION_SET).toList();
        assertThat(sets).hasSize(2).allSatisfy(s -> assertThat(s.getDisplayNo()).isNull());
        assertThat(answerable).hasSize(20);
        assertContiguousDisplayNumbers(answerable, 1, 20);
        assertThat(answerable).allSatisfy(item -> assertThat(item.getComponentCode()).isEqualTo("VAN"));

        submitAllCorrectAndAssertScore(student, attempt.getId(), allItems, answerable, "tsa-reading-sub-", "20.00");
    }

    @Test
    void subjectHoaScopeMatchesAc41AndStorefront() throws Exception {
        String hoaCode = tsaExamCode("hoaExam");
        ensureStorefrontProductExists(hoaCode);

        JsonNode card = listStorefrontCard(hoaCode);
        assertThat(card.path("code").asText()).isEqualTo(hoaCode);
        assertThat(card.path("format").asText()).isEqualTo("SUBJECT");
        assertIntRange(card.path("questionCount"), 13, 13);
        assertIntRange(card.path("durationMinutes"), 20, 20);
        assertThat(card.path("maxPoints").decimalValue()).isEqualByComparingTo("13");
        assertThat(card.path("parts")).hasSize(1);
        assertThat(card.path("parts").get(0).path("questionCount").asInt()).isEqualTo(13);
        assertThat(card.path("parts").get(0).path("durationMinutes").asInt()).isEqualTo(20);

        JsonNode detail = getStorefrontDetail(hoaCode);
        assertIntRange(detail.path("questionCount"), 13, 13);
        assertIntRange(detail.path("durationMinutes"), 20, 20);
        assertDecimalRange(detail.path("maxPoints"), "13", "13");
        assertThat(detail.path("parts")).hasSize(1);
        assertThat(answerTypes(detail.path("parts").get(0)))
                .containsExactly(tuple("QUESTION_SET", 13));

        UUID student = createStudent("tsa-scope-hoa");
        GrantOrderResult.Line line = grant(student, hoaCode, 2);

        JsonNode prepare = json(performPrepare(student, line.entitlementId()));
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(prepare);
        assertThat(prepare.path("scope").asText()).isEqualTo("SUBJECT");
        assertThat(prepare.path("subject").path("code").asText()).isEqualTo("HOA");
        assertThat(prepare.path("durationMinutes").asInt()).isEqualTo(20);
        assertThat(prepare.path("parts")).hasSize(1);
        assertThat(prepare.path("parts").get(0).path("questionCount").asInt()).isEqualTo(13);
        assertThat(prepare.path("parts").get(0).path("durationMinutes").asInt()).isEqualTo(20);
        assertThat(prepare.path("parts").get(0).path("maxPoints").decimalValue())
                .isEqualByComparingTo("13");

        Attempt attempt = startAndAwaitOpen(student, "tsa-hoa", line.entitlementId());
        JsonNode state = json(performGetState(student, attempt.getId()));
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(state);
        assertThat(state.path("maxScore").decimalValue()).isEqualByComparingTo("13");
        assertThat(state.path("parts")).hasSize(1);

        JsonNode partView = state.path("parts").get(0);
        assertThat(partView.path("durationMinutes").asInt()).isEqualTo(20);
        assertThat(partView.path("questionCount").asInt()).isEqualTo(13);
        assertThat(java.time.Instant.parse(partView.path("deadlineAt").asText()))
                .isEqualTo(
                        java.time.Instant.parse(partView.path("startedAt").asText())
                                .plus(Duration.ofMinutes(20)));

        List<AttemptItem> allItems =
                attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attempt.getId());
        List<AttemptItem> answerable =
                allItems.stream().filter(i -> i.getQuestionType() != QuestionType.QUESTION_SET).toList();
        assertThat(answerable).hasSize(13);
        assertContiguousDisplayNumbers(answerable, 1, 13);
        assertThat(answerable).allSatisfy(item -> assertThat(item.getComponentCode()).isEqualTo("HOA"));

        // Verify via JDBC that every issued item question belongs to subject HOA in questionbank
        for (AttemptItem item : allItems) {
            String subjectCode =
                    jdbc.queryForObject(
                            """
                            SELECT s.code
                            FROM questionbank.question q
                            JOIN questionbank.question root ON root.id = COALESCE(q.parent_id, q.id)
                            JOIN catalog.catalog_item s ON s.id = root.subject_item_id
                            WHERE q.id = ?
                            """,
                            String.class,
                            item.getQuestionId());
            assertThat(subjectCode).isEqualTo("HOA");
        }

        submitAllCorrectAndAssertScore(student, attempt.getId(), allItems, answerable, "tsa-hoa-sub-", "13.00");
    }

    @Test
    void editedFullAndRepublishFollowAc89AndT5Ac6() throws Exception {
        String fullCode = tsaExamCode("fullExam");
        UUID dsFullId = dsExamId(fullCode);

        String dupKey = "tsa-ac89-dup-" + UUID.randomUUID();
        createdIdempotencyKeys.add(dupKey);
        MvcResult dupRes =
                mockMvc.perform(
                                post("/api/v1/admin/exams/{id}/duplicate", dsFullId)
                                        .with(asExamAdmin())
                                        .header("Idempotency-Key", dupKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new DuplicateExamRequest("TSA AC-89 FULL đã sửa"))))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode duplicated = json(dupRes);
        UUID editedExamId = UUID.fromString(duplicated.path("id").asText());
        createdExamIds.add(editedExamId);
        String editedCode = duplicated.path("code").asText();

        // Drop 1 Math question (40 -> 39) and set Math part duration to 55 minutes. Since UNI-3060 Math is a matrix
        // like HSA Math: one question less on the first row and on the first non-zero value of each matrix dimension.
        JsonNode structJson = readAdminStructure(editedExamId);
        assertThat(structJson.path("parts")).hasSize(3);
        ObjectNode part0 = (ObjectNode) structJson.path("parts").get(0);
        assertThat(part0.path("durationMinutes").asInt()).isEqualTo(60);
        assertThat(part0.path("questionCount").asInt()).isEqualTo(40);

        ObjectNode mathSection = (ObjectNode) part0.path("sections").get(0);
        ArrayNode blocks = (ArrayNode) mathSection.path("blocks");
        assertThat(blocks).hasSize(4);
        ObjectNode firstBlock = (ObjectNode) blocks.get(0);
        firstBlock.put("questionCount", firstBlock.path("questionCount").asInt() - 1);
        for (String dimension : List.of("byGrade", "byDifficulty")) {
            for (JsonNode cell : mathSection.path("matrix").path(dimension)) {
                if (cell.path("value").asInt() > 0) {
                    ((ObjectNode) cell).put("value", cell.path("value").asInt() - 1);
                    break;
                }
            }
        }
        mathSection.put("questionCount", 39);
        part0.put("questionCount", 39);
        part0.put("questionCountOnPaper", 39);
        part0.put("questionCountRequired", 39);
        part0.put("maxPoints", 39);
        part0.put("durationMinutes", 55);

        ObjectNode putStructBody = objectMapper.createObjectNode();
        putStructBody.set("parts", structJson.path("parts"));
        putStructBody.set("examQuotas", structJson.path("examQuotas"));
        putStructBody.put("expectedRevision", structJson.path("revision").asLong());
        mockMvc.perform(
                        put("/api/v1/admin/exams/{id}/structure", editedExamId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(putStructBody.toString()))
                .andExpect(status().isOk());

        long revAfterStruct = readAdminDetail(editedExamId).path("revision").asLong();
        MvcResult patchV1 =
                mockMvc.perform(
                                patch("/api/v1/admin/exams/{id}", editedExamId)
                                        .with(asExamAdmin())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new UpdateExamInfoRequest(
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                145,
                                                                BigDecimal.valueOf(99),
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                null,
                                                                revAfterStruct))))
                        .andExpect(status().isOk())
                        .andReturn();
        assertThat(json(patchV1).path("questionCount").asInt()).isEqualTo(99);
        assertThat(json(patchV1).path("maxScore").decimalValue()).isEqualByComparingTo("99");

        confirmScoringReview(editedExamId);
        int v1 = checkAndPublish(editedExamId, "AC-89 v1 (39q Math, 55m)");
        assertThat(v1).isEqualTo(1);
        drainOutbox();

        JsonNode cardV1 = listStorefrontCard(editedCode);
        assertThat(cardV1.path("versionNo").asInt()).isEqualTo(1);
        assertIntRange(cardV1.path("questionCount"), 99, 99);
        assertIntRange(cardV1.path("durationMinutes"), 145, 145);
        assertThat(cardV1.path("maxPoints").decimalValue()).isEqualByComparingTo("99");
        assertThat(cardV1.path("parts")).hasSize(3);
        assertCardPart(cardV1.path("parts").get(0), "Tư duy Toán học", 39, 55);
        assertCardPart(cardV1.path("parts").get(1), "Tư duy Đọc hiểu", 20, 30);
        assertCardPart(cardV1.path("parts").get(2), "Tư duy Khoa học", 40, 60);

        JsonNode detailV1 = getStorefrontDetail(editedCode);
        assertThat(detailV1.path("versionNo").asInt()).isEqualTo(1);
        assertIntRange(detailV1.path("questionCount"), 99, 99);
        assertIntRange(detailV1.path("durationMinutes"), 145, 145);
        assertDecimalRange(detailV1.path("maxPoints"), "99", "99");
        assertThat(detailV1.path("parts")).hasSize(3);
        assertDetailPart(detailV1.path("parts").get(0), "Tư duy Toán học", 39, 55, "39");
        assertThat(answerTypes(detailV1.path("parts").get(0)))
                .containsExactly(
                        tuple("SINGLE_CHOICE", 19),
                        tuple("SHORT_ANSWER", 11),
                        tuple("TRUE_FALSE", 7),
                        tuple("MATCHING", 2));
        assertDetailPart(detailV1.path("parts").get(1), "Tư duy Đọc hiểu", 20, 30, "20");
        assertThat(answerTypes(detailV1.path("parts").get(1)))
                .containsExactly(tuple("QUESTION_SET", 20));
        assertDetailPart(detailV1.path("parts").get(2), "Tư duy Khoa học", 40, 60, "40");
        assertThat(answerTypes(detailV1.path("parts").get(2)))
                .containsExactly(tuple("QUESTION_SET", 40));

        // Student 1 starts attempt1 on v1 (55 min Math) and keeps it in progress
        UUID student1 = createStudent("tsa-ac89-s1");
        GrantOrderResult.Line line1 = grantExamId(student1, editedExamId, 2);
        JsonNode prepareV1 = json(performPrepare(student1, line1.entitlementId()));
        assertThat(prepareV1.path("durationMinutes").asInt()).isEqualTo(145);
        assertThat(prepareV1.path("parts").get(0).path("questionCount").asInt()).isEqualTo(39);
        assertThat(prepareV1.path("parts").get(0).path("durationMinutes").asInt()).isEqualTo(55);

        Attempt attempt1 = startAndAwaitOpen(student1, "tsa-ac89-a1", line1.entitlementId());
        JsonNode state1Initial = json(performGetState(student1, attempt1.getId()));
        assertThat(state1Initial.path("examVersionNo").asInt()).isEqualTo(1);
        assertThat(state1Initial.path("parts").get(0).path("durationMinutes").asInt()).isEqualTo(55);

        // Republish v2 with Math changed from 55 -> 50 minutes (total 140 minutes)
        JsonNode beforeOverview = readAdminStructure(editedExamId);
        String mathPartId = beforeOverview.path("parts").get(0).path("id").asText();
        long revBeforeOverview = beforeOverview.path("revision").asLong();
        mockMvc.perform(
                        put("/api/v1/admin/exams/{id}/overview", editedExamId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ExamOverviewRequest(
                                                        List.of(
                                                                new ExamOverviewRequest.Row(
                                                                        mathPartId,
                                                                        null,
                                                                        null,
                                                                        null,
                                                                        null,
                                                                        50,
                                                                        null)),
                                                        revBeforeOverview))))
                .andExpect(status().isOk());

        long revAfterOverview = readAdminDetail(editedExamId).path("revision").asLong();
        mockMvc.perform(
                        patch("/api/v1/admin/exams/{id}", editedExamId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new UpdateExamInfoRequest(
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        140,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        revAfterOverview))))
                .andExpect(status().isOk());

        int v2 = checkAndPublish(editedExamId, "AC-89 v2 (50m Math)");
        assertThat(v2).isEqualTo(2);
        drainOutbox();

        JsonNode cardV2 = listStorefrontCard(editedCode);
        assertThat(cardV2.path("versionNo").asInt()).isEqualTo(2);
        assertIntRange(cardV2.path("questionCount"), 99, 99);
        assertIntRange(cardV2.path("durationMinutes"), 140, 140);
        assertThat(cardV2.path("maxPoints").decimalValue()).isEqualByComparingTo("99");
        assertCardPart(cardV2.path("parts").get(0), "Tư duy Toán học", 39, 50);

        JsonNode detailV2 = getStorefrontDetail(editedCode);
        assertThat(detailV2.path("versionNo").asInt()).isEqualTo(2);
        assertIntRange(detailV2.path("durationMinutes"), 140, 140);
        assertDetailPart(detailV2.path("parts").get(0), "Tư duy Toán học", 39, 50, "39");

        // In-progress attempt1 STILL runs on v1 with 55-minute Math clock
        JsonNode state1AfterRepublish = json(performGetState(student1, attempt1.getId()));
        assertThat(state1AfterRepublish.path("examVersionNo").asInt()).isEqualTo(1);
        JsonNode a1P0 = state1AfterRepublish.path("parts").get(0);
        assertThat(a1P0.path("durationMinutes").asInt()).isEqualTo(55);
        assertThat(java.time.Instant.parse(a1P0.path("deadlineAt").asText()))
                .isEqualTo(
                        java.time.Instant.parse(a1P0.path("startedAt").asText())
                                .plus(Duration.ofMinutes(55)));

        // Advance attempt1 across all 3 parts and check exact real display numbering 1..39, 40..59, 60..73, 74..86, 87..99
        UUID sid1 = claimSession(student1, attempt1.getId());
        List<AttemptPart> a1Parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt1.getId());
        assertThat(performFinishPart(student1, attempt1.getId(), a1Parts.get(0).getId(), sid1, null)
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(performFinishPart(student1, attempt1.getId(), a1Parts.get(1).getId(), sid1, null)
                .getResponse().getStatus()).isEqualTo(200);

        JsonNode allOpenState1 = json(performGetState(student1, attempt1.getId()));
        assertThat(allOpenState1.path("parts")).hasSize(3);
        List<Integer> allDisplayNos = new ArrayList<>();
        Map<String, List<Integer>> displayNosBySubject = new LinkedHashMap<>();
        for (JsonNode partNode : allOpenState1.path("parts")) {
            for (JsonNode itemNode : partNode.path("items")) {
                if ("QUESTION_SET".equals(itemNode.path("questionType").asText())) {
                    assertThat(itemNode.path("displayNo").isNull()).isTrue();
                    continue;
                }
                int displayNo = itemNode.path("displayNo").asInt();
                String subjectCode = itemNode.path("componentCode").asText();
                allDisplayNos.add(displayNo);
                displayNosBySubject.computeIfAbsent(subjectCode, k -> new ArrayList<>()).add(displayNo);
            }
        }
        assertThat(allDisplayNos).containsExactlyElementsOf(IntStream.rangeClosed(1, 99).boxed().toList());
        assertThat(displayNosBySubject.get("TOAN"))
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 39).boxed().toList());
        assertThat(displayNosBySubject.get("VAN"))
                .containsExactlyElementsOf(IntStream.rangeClosed(40, 59).boxed().toList());
        assertThat(displayNosBySubject.get("LY"))
                .containsExactlyElementsOf(IntStream.rangeClosed(60, 73).boxed().toList());
        assertThat(displayNosBySubject.get("HOA"))
                .containsExactlyElementsOf(IntStream.rangeClosed(74, 86).boxed().toList());
        assertThat(displayNosBySubject.get("SINH"))
                .containsExactlyElementsOf(IntStream.rangeClosed(87, 99).boxed().toList());

        // Student 2 starting after republish receives v2 with 50-minute Math clock
        UUID student2 = createStudent("tsa-ac89-s2");
        GrantOrderResult.Line line2 = grantExamId(student2, editedExamId, 2);
        JsonNode prepareV2 = json(performPrepare(student2, line2.entitlementId()));
        assertThat(prepareV2.path("durationMinutes").asInt()).isEqualTo(140);
        assertThat(prepareV2.path("parts").get(0).path("questionCount").asInt()).isEqualTo(39);
        assertThat(prepareV2.path("parts").get(0).path("durationMinutes").asInt()).isEqualTo(50);

        Attempt attempt2 = startAndAwaitOpen(student2, "tsa-ac89-a2", line2.entitlementId());
        JsonNode state2 = json(performGetState(student2, attempt2.getId()));
        assertThat(state2.path("examVersionNo").asInt()).isEqualTo(2);
        JsonNode a2P0 = state2.path("parts").get(0);
        assertThat(a2P0.path("durationMinutes").asInt()).isEqualTo(50);
        assertThat(java.time.Instant.parse(a2P0.path("deadlineAt").asText()))
                .isEqualTo(
                        java.time.Instant.parse(a2P0.path("startedAt").asText())
                                .plus(Duration.ofMinutes(50)));
    }

    /** UNI-2999 (QA1-D2): the exam row of a PER_PART exam made from TSA_FULL keeps the template's 150 minutes. */
    @Test
    void templateFullWithShorterMathPreparesThePartSum() throws Exception {
        TemplateFull exam = publishTemplateFullWithMathMinutes(55);
        UUID student = createStudent("tsa-dur-prep");
        GrantOrderResult.Line line = grantExamId(student, exam.id(), 2);

        JsonNode prepare = json(performPrepare(student, line.entitlementId()));
        assertThat(prepare.path("timing").asText()).isEqualTo("PER_PART");
        List<Integer> partMinutes = new ArrayList<>();
        for (JsonNode part : prepare.path("parts")) {
            partMinutes.add(part.path("durationMinutes").asInt());
        }
        assertThat(partMinutes).containsExactly(55, 30, 60);
        assertThat(prepare.path("durationMinutes").asInt()).isEqualTo(145);
        assertIntRange(listStorefrontCard(exam.code()).path("durationMinutes"), 145, 145);
    }

    /** UNI-2999: the learner's clock of the same exam runs per part and ends at the part sum, never at 150 minutes. */
    @Test
    void templateFullWithShorterMathTimesEachPartAndEndsAtThePartSum() throws Exception {
        TemplateFull exam = publishTemplateFullWithMathMinutes(55);
        UUID student = createStudent("tsa-dur-clock");
        GrantOrderResult.Line line = grantExamId(student, exam.id(), 2);

        Attempt attempt = startAndAwaitOpen(student, "tsa-dur-clock", line.entitlementId());
        assertThat(attempt.getTiming()).isEqualTo(AttemptTiming.PER_PART);
        assertThat(attempt.getDeadlineAt()).isNull();
        AttemptPart math = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId()).getFirst();
        Instant start = math.getStartedAt();
        Instant mathDeadline = start.plus(Duration.ofMinutes(55));
        assertThat(math.getDeadlineAt()).isEqualTo(mathDeadline);

        mutableClock.setAt(mathDeadline);
        JsonNode reading = json(performGetState(student, attempt.getId())).path("parts").get(1);
        assertThat(reading.path("state").asText()).isEqualTo("OPEN");
        Instant readingDeadline = mathDeadline.plus(Duration.ofMinutes(30));
        assertThat(Instant.parse(reading.path("deadlineAt").asText())).isEqualTo(readingDeadline);

        mutableClock.setAt(readingDeadline);
        JsonNode science = json(performGetState(student, attempt.getId())).path("parts").get(2);
        assertThat(science.path("state").asText()).isEqualTo("OPEN");
        Instant scienceDeadline = readingDeadline.plus(Duration.ofMinutes(60));
        assertThat(Instant.parse(science.path("deadlineAt").asText())).isEqualTo(scienceDeadline);

        mutableClock.setAt(scienceDeadline);
        assertThat(json(performGetState(student, attempt.getId())).path("state").asText()).isEqualTo("GRADING");
        Attempt ended = attemptRepository.findById(attempt.getId()).orElseThrow();
        assertThat(ended.getEndReason()).isEqualTo(EndReason.TIME_UP);
        assertThat(ended.getFinishedAt()).isEqualTo(start.plus(Duration.ofMinutes(145)));
        drainOutbox();
    }

    @Test
    void percentRowsRealPublishUpdatesStorefrontDetailAnswerTypes() throws Exception {
        // Ensure red-first on base where devdata TSA contract does not yet exist
        tsaExamCode("fullExam");
        tsaExamCode("questionPrefix");

        String examCode = "TSA-PCT-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String createKey = "tsa-pct-cr-" + UUID.randomUUID();
        createdIdempotencyKeys.add(createKey);

        MvcResult createRes =
                mockMvc.perform(
                                post("/api/v1/admin/exams")
                                        .with(asExamAdmin())
                                        .header("Idempotency-Key", createKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new CreateExamRequest(
                                                                "TSA",
                                                                "SUBJECT",
                                                                null,
                                                                "TOAN",
                                                                examCode,
                                                                "TSA Toán dòng tỷ lệ",
                                                                20,
                                                                BigDecimal.valueOf(9),
                                                                "TSA percent row storefront parity",
                                                                null,
                                                                "STANDARD",
                                                                null))))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID examId = UUID.fromString(json(createRes).path("id").asText());
        createdExamIds.add(examId);

        QuestionBlock rowA =
                TsaStructureFixtures.percentBlock(
                        "row-a",
                        "Một lựa chọn",
                        QuestionType.SINGLE_CHOICE,
                        BigDecimal.valueOf(50),
                        null,
                        new ItemShape(null, null, null, null, null, List.of(4)));
        QuestionBlock rowB =
                TsaStructureFixtures.percentBlock(
                        "row-b",
                        "Trả lời ngắn",
                        QuestionType.SHORT_ANSWER,
                        BigDecimal.valueOf(50),
                        null,
                        null);

        long rev = readAdminDetail(examId).path("revision").asLong();
        TsaStructureFixtures.putStructure(
                        mockMvc, objectMapper, asExamAdmin(), examId, rev, mathPercentParts(rowA, rowB))
                .andExpect(status().isOk());

        long revAfterPut = readAdminDetail(examId).path("revision").asLong();
        mockMvc.perform(
                        patch("/api/v1/admin/exams/{id}", examId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new UpdateExamInfoRequest(
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        20,
                                                        BigDecimal.valueOf(9),
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        null,
                                                        revAfterPut))))
                .andExpect(status().isOk());

        long revAfterPatch = readAdminDetail(examId).path("revision").asLong();
        mockMvc.perform(
                        put("/api/v1/admin/exams/{id}/listing", examId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new UpdateExamListingRequest(
                                                        "Tóm tắt Toán 9 câu",
                                                        "Mục tiêu",
                                                        "Học viên",
                                                        49_000L,
                                                        3,
                                                        true,
                                                        true,
                                                        true,
                                                        null,
                                                        "SCORE_AND_ANSWERS",
                                                        "Mô tả Toán 9 câu",
                                                        null,
                                                        revAfterPatch))))
                .andExpect(status().isOk());

        assertThat(checkAndPublish(examId, "percent v1")).isEqualTo(1);
        drainOutbox();

        JsonNode cardV1 = listStorefrontCard(examCode);
        assertIntRange(cardV1.path("questionCount"), 9, 9);
        assertIntRange(cardV1.path("durationMinutes"), 20, 20);
        assertThat(cardV1.path("maxPoints").decimalValue()).isEqualByComparingTo("9");
        assertThat(cardV1.path("parts")).hasSize(1);
        assertCardPart(cardV1.path("parts").get(0), "Toán", 9, 20);

        JsonNode detailV1 = getStorefrontDetail(examCode);
        assertThat(answerTypes(detailV1.path("parts").get(0)))
                .containsExactly(tuple("SINGLE_CHOICE", 5), tuple("SHORT_ANSWER", 4));

        // Reorder rows (SHORT_ANSWER first -> takes remainder 5, SINGLE_CHOICE takes 4) and republish
        long revBeforeV2 = readAdminDetail(examId).path("revision").asLong();
        TsaStructureFixtures.putStructure(
                        mockMvc,
                        objectMapper,
                        asExamAdmin(),
                        examId,
                        revBeforeV2,
                        mathPercentParts(rowB, rowA))
                .andExpect(status().isOk());

        confirmScoringReview(examId);
        assertThat(checkAndPublish(examId, "percent v2")).isEqualTo(2);
        drainOutbox();

        JsonNode detailV2 = getStorefrontDetail(examCode);
        assertThat(detailV2.path("versionNo").asInt()).isEqualTo(2);
        assertThat(answerTypes(detailV2.path("parts").get(0)))
                .containsExactly(tuple("SHORT_ANSWER", 5), tuple("SINGLE_CHOICE", 4));
    }

    private List<ExamPart> mathPercentParts(QuestionBlock first, QuestionBlock second) {
        ExamSection section =
                TsaStructureFixtures.mathSection(
                        "sec-toan",
                        9,
                        null,
                        null,
                        MapidMode.ALL,
                        List.of(),
                        SectionLayout.CUSTOM,
                        List.of(first, second));
        return List.of(TsaStructureFixtures.partOf("p-toan", 1, "Toán", 20, section));
    }

    private JsonNode readAdminDetail(UUID examId) throws Exception {
        return json(
                mockMvc.perform(get("/api/v1/admin/exams/{id}", examId).with(asExamAdmin()))
                        .andExpect(status().isOk())
                        .andReturn());
    }

    private JsonNode readAdminStructure(UUID examId) throws Exception {
        return json(
                mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId).with(asExamAdmin()))
                        .andExpect(status().isOk())
                        .andReturn());
    }

    private void confirmScoringReview(UUID examId) throws Exception {
        JsonNode scoring =
                json(
                        mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId).with(asExamAdmin()))
                                .andExpect(status().isOk())
                                .andReturn());
        ArrayNode reviewed = objectMapper.createArrayNode();
        for (JsonNode cell : scoring.path("cells")) {
            if (cell.path("needsReview").asBoolean(false)) {
                reviewed.add(cell.path("cellKey").asText());
            }
        }
        assertThat(reviewed)
                .as("expected at least one scoring cell flagged needsReview after structure edit")
                .isNotEmpty();

        ObjectNode body = objectMapper.createObjectNode();
        body.put("expectedRevision", scoring.path("revision").asLong());
        body.set("examRule", scoring.path("examRule"));
        body.set("overrides", scoring.path("overrides"));
        body.set("reviewedCellKeys", reviewed);
        body.set("settings", scoring.path("settings"));

        JsonNode updated =
                json(
                        mockMvc.perform(
                                        put("/api/v1/admin/exams/{id}/scoring", examId)
                                                .with(asExamAdmin())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(body.toString()))
                                .andExpect(status().isOk())
                                .andReturn());
        assertThat(updated.path("checks").path("needsReviewCount").asInt()).isZero();
        assertThat(updated.path("blocking").asBoolean()).isFalse();
    }

    private record TemplateFull(UUID id, String code) {}

    /** Creates a FULL exam from the default TSA_FULL template, shortens Math through the overview and publishes it. */
    private TemplateFull publishTemplateFullWithMathMinutes(int mathMinutes) throws Exception {
        String code = "TSA-DUR-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String createKey = "tsa-dur-cr-" + UUID.randomUUID();
        createdIdempotencyKeys.add(createKey);
        JsonNode created =
                json(
                        mockMvc.perform(
                                        post("/api/v1/admin/exams")
                                                .with(asExamAdmin())
                                                .header("Idempotency-Key", createKey)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        objectMapper.writeValueAsString(
                                                                new CreateExamRequest(
                                                                        "TSA",
                                                                        "FULL",
                                                                        null,
                                                                        null,
                                                                        code,
                                                                        "TSA đầy đủ, Toán rút ngắn",
                                                                        null,
                                                                        null,
                                                                        "UNI-2999",
                                                                        null,
                                                                        "STANDARD",
                                                                        null))))
                                .andExpect(status().isCreated())
                                .andReturn());
        UUID examId = UUID.fromString(created.path("id").asText());
        createdExamIds.add(examId);
        assertThat(created.path("templateCode").asText()).isEqualTo("TSA_FULL");

        JsonNode structure = readAdminStructure(examId);
        mockMvc.perform(
                        put("/api/v1/admin/exams/{id}/overview", examId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ExamOverviewRequest(
                                                        List.of(
                                                                new ExamOverviewRequest.Row(
                                                                        structure.path("parts").get(0).path("id").asText(),
                                                                        null,
                                                                        null,
                                                                        null,
                                                                        null,
                                                                        mathMinutes,
                                                                        null)),
                                                        structure.path("revision").asLong()))))
                .andExpect(status().isOk());

        mockMvc.perform(
                        put("/api/v1/admin/exams/{id}/listing", examId)
                                .with(asExamAdmin())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new UpdateExamListingRequest(
                                                        "Tóm tắt TSA",
                                                        "Mục tiêu",
                                                        "Học viên",
                                                        99_000L,
                                                        3,
                                                        true,
                                                        true,
                                                        true,
                                                        null,
                                                        "SCORE_AND_ANSWERS",
                                                        "Mô tả TSA",
                                                        null,
                                                        readAdminDetail(examId).path("revision").asLong()))))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?", Integer.class, examId))
                .isEqualTo(150);
        assertThat(checkAndPublish(examId, "UNI-2999")).isEqualTo(1);
        drainOutbox();
        return new TemplateFull(examId, code);
    }

    private int checkAndPublish(UUID examId, String note) throws Exception {
        MvcResult checkRes =
                mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId).with(asExamAdmin()))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode checkJson = json(checkRes);
        assertThat(checkJson.path("status").asText())
                .as("check status for %s: %s", examId, checkJson.toPrettyString())
                .isEqualTo("VALID");
        List<String> validPathIds = new ArrayList<>();
        for (JsonNode path : checkJson.path("paths")) {
            if ("VALID".equals(path.path("result").asText())) {
                validPathIds.add(path.path("pathId").asText());
            }
        }
        assertThat(validPathIds).isNotEmpty();

        long rev = readAdminDetail(examId).path("revision").asLong();
        String pubKey = "tsa-scope-pub-" + UUID.randomUUID();
        createdIdempotencyKeys.add(pubKey);
        MvcResult pubRes =
                mockMvc.perform(
                                post("/api/v1/admin/exams/{id}/publish", examId)
                                        .with(asExamAdmin())
                                        .header("Idempotency-Key", pubKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new ExamPublishRequest(validPathIds, note, rev))))
                        .andExpect(status().isOk())
                        .andReturn();
        return json(pubRes).path("version").asInt();
    }

    private static void assertIntRange(JsonNode range, int min, int max) {
        assertThat(range.path("min").asInt()).isEqualTo(min);
        assertThat(range.path("max").asInt()).isEqualTo(max);
    }

    private static void assertDecimalRange(JsonNode range, String min, String max) {
        assertThat(range.path("min").decimalValue()).isEqualByComparingTo(min);
        assertThat(range.path("max").decimalValue()).isEqualByComparingTo(max);
    }

    private static void assertCardPart(JsonNode part, String name, int questions, int minutes) {
        assertThat(part.path("name").asText()).isEqualTo(name);
        assertThat(part.path("questionCount").asInt()).isEqualTo(questions);
        assertThat(part.path("durationMinutes").asInt()).isEqualTo(minutes);
    }

    private static void assertDetailPart(
            JsonNode part, String name, int questions, int minutes, String points) {
        assertThat(part.path("name").asText()).isEqualTo(name);
        assertIntRange(part.path("questionCount"), questions, questions);
        assertIntRange(part.path("durationMinutes"), minutes, minutes);
        assertDecimalRange(part.path("maxPoints"), points, points);
    }

    private static List<Tuple> answerTypes(JsonNode detailPart) {
        JsonNode types = detailPart.path("answerTypes");
        assertThat(types.isArray() && !types.isEmpty())
                .as("detailPart %s must expose answerTypes", detailPart.path("name").asText())
                .isTrue();
        List<Tuple> result = new ArrayList<>();
        for (JsonNode entry : types) {
            result.add(
                    tuple(
                            entry.path("questionType").asText(),
                            entry.path("questionCount").asInt()));
        }
        return result;
    }

    private void submitAllCorrectAndAssertScore(
            UUID student,
            UUID attemptId,
            List<AttemptItem> allItems,
            List<AttemptItem> answerable,
            String submitPrefix,
            String expectedScore)
            throws Exception {
        UUID sid = claimSession(student, attemptId);
        Map<VersionKey, JsonNode> snaps = loadSnapshots(allItems);
        List<AnswerChange> changes = new ArrayList<>(answerable.size());
        for (AttemptItem item : answerable) {
            changes.add(new AnswerChange(item.getId(), 1L, buildCorrectAnswer(item, snaps)));
        }
        saveAnswersInBatches(student, attemptId, sid, changes);

        String submitKey = submitPrefix + UUID.randomUUID();
        createdIdempotencyKeys.add(submitKey);
        MvcResult submitRes = performSubmit(student, attemptId, submitKey, sid, null);
        assertThat(submitRes.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(submitRes).path("state").asText()).isEqualTo("GRADING");

        drainOutbox();

        MvcResult resultRes = performGetResult(student, attemptId);
        assertThat(resultRes.getResponse().getStatus()).isEqualTo(200);
        JsonNode result = json(resultRes);
        ForbiddenKeysAssert.assertNoAttemptForbiddenKeys(result);
        assertThat(result.path("state").asText()).isEqualTo("SCORED");
        assertThat(result.path("rawScore").decimalValue()).isEqualByComparingTo(expectedScore);
        assertThat(result.path("displayScore").decimalValue()).isEqualByComparingTo(expectedScore);
        assertThat(result.path("rawMaxScore").decimalValue()).isEqualByComparingTo(expectedScore);
        assertThat(result.path("parts")).hasSize(1);
        assertThat(result.path("parts").get(0).path("score").decimalValue())
                .isEqualByComparingTo(expectedScore);
        assertThat(result.path("parts").get(0).path("maxScore").decimalValue())
                .isEqualByComparingTo(expectedScore);
    }

    private static void assertContiguousDisplayNumbers(
            List<AttemptItem> items, int expectedFrom, int expectedTo) {
        List<Integer> actual = items.stream().map(AttemptItem::getDisplayNo).toList();
        List<Integer> expected = IntStream.rangeClosed(expectedFrom, expectedTo).boxed().toList();
        assertThat(actual).containsExactlyElementsOf(expected);
    }
}
