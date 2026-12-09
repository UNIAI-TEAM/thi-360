package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.explanation.ExplanationTestSupport;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AssetPlace;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AttemptView;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Eligibility;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.ExplanationSource;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.OptionItem;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.SourceAsset;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExplanationSourceAdapterIT extends AbstractIntegrationTest {

    @Autowired private ExplanationSourcePort explanationSourcePort;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;

    private ExplanationTestSupport fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new ExplanationTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void loadsShuffledOptionsParentPassageAssetsByIssuedVersionAndExcludesSiblingAssets() throws Exception {
        UUID student = fixtures.createStudent("aix-src");
        UUID stranger = fixtures.createStudent("aix-src-other");

        UUID parentPassageImg = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "passage.png", "image/png", new byte[] {1, 2, 3}, true);
        UUID parentAudioV1 = fixtures.saveAsset(
                student, QuestionAssetKind.ATTACHMENT, "track-v1.mp3", "audio/mpeg", new byte[] {4, 5, 6}, true);
        UUID optionImg = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "opt.png", "image/png", new byte[] {7, 8, 9}, true);
        UUID solutionImg = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "sol.png", "image/png", new byte[] {10, 11, 12}, true);
        UUID childAttachImg = fixtures.saveAsset(
                student, QuestionAssetKind.ATTACHMENT, "child-att.png", "image/png", new byte[] {13, 14, 15}, true);
        UUID siblingImg = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "sibling.png", "image/png", new byte[] {16, 17, 18}, true);

        UUID parentQId = fixtures.insertQuestion(
                "AIX-SET",
                QuestionType.QUESTION_SET,
                null,
                null,
                1,
                fixtures.questionSetSnapshot(
                        "<p>Bài đọc chung</p>",
                        "<p>Đoạn ngữ liệu <img data-asset-id=\"" + parentPassageImg + "\" alt=\"biểu đồ\"/></p>",
                        List.of(parentAudioV1)));

        UUID child1QId = fixtures.insertQuestion(
                "AIX-C1",
                QuestionType.SINGLE_CHOICE,
                parentQId,
                1,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Chọn phương án đúng cho câu 1</p>",
                        "<p>Lời giải câu 1 <img data-asset-id=\"" + solutionImg + "\"/></p>",
                        List.of(
                                Map.of("id", "optA", "content", "<p>Nội dung gốc A</p>", "correct", false),
                                Map.of("id", "optB", "content", "<p>Nội dung gốc B</p>", "correct", true),
                                Map.of(
                                        "id",
                                        "optC",
                                        "content",
                                        "<p>Nội dung gốc C <img data-asset-id=\"" + optionImg + "\"/></p>",
                                        "correct",
                                        false)),
                        List.of(childAttachImg)));

        UUID siblingQId = fixtures.insertQuestion(
                "AIX-C2",
                QuestionType.SINGLE_CHOICE,
                parentQId,
                2,
                1,
                fixtures.singleChoiceSnapshot(
                        "<p>Câu anh em bí mật <img data-asset-id=\"" + siblingImg + "\"/></p>",
                        "<p>Lời giải câu anh em</p>",
                        List.of(
                                Map.of("id", "s1", "content", "<p>S1</p>", "correct", true),
                                Map.of("id", "s2", "content", "<p>S2</p>", "correct", false)),
                        List.of()));

        UUID essayQId = fixtures.insertQuestion(
                "AIX-ESS",
                QuestionType.ESSAY,
                null,
                null,
                1,
                fixtures.essaySnapshot("<p>Viết đoạn văn</p>", "<p>Gợi ý tự luận</p>"));

        var attempt = fixtures.createAttempt(student, true, "SCORED");
        UUID parentItemId = fixtures.insertAttemptItem(
                attempt, null, 1, null, parentQId, 1, QuestionType.QUESTION_SET, null, true, null, "PARTIAL", Map.of());
        UUID child1ItemId = fixtures.insertAttemptItem(
                attempt,
                parentItemId,
                2,
                1,
                child1QId,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("optC", "optB", "optA"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "optA"),
                "WRONG",
                Map.of("selectedOptionId", "optA"));
        fixtures.insertAttemptItem(
                attempt,
                parentItemId,
                3,
                2,
                siblingQId,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("s1", "s2"),
                true,
                Map.of("type", "SINGLE_CHOICE", "optionId", "s1"),
                "CORRECT",
                Map.of("selectedOptionId", "s1"));
        UUID essayItemId = fixtures.insertAttemptItem(
                attempt,
                null,
                4,
                3,
                essayQId,
                1,
                QuestionType.ESSAY,
                null,
                true,
                Map.of("type", "ESSAY", "html", "<p>Bài làm</p>", "wordCount", 2),
                "PARTIAL",
                Map.of("comment", "Nhận xét giám khảo bí mật"));
        UUID outOfScopeItemId = fixtures.insertAttemptItem(
                attempt,
                null,
                5,
                null,
                child1QId,
                1,
                QuestionType.SINGLE_CHOICE,
                List.of("optA", "optB", "optC"),
                false,
                null,
                "BLANK",
                Map.of());

        assertThat(explanationSourcePort.loadAttempt(stranger, attempt.attemptId())).isEmpty();
        assertThat(explanationSourcePort.load(student, attempt.attemptId(), outOfScopeItemId)).isEmpty();

        Optional<AttemptView> viewOpt = explanationSourcePort.loadAttempt(student, attempt.attemptId());
        assertThat(viewOpt).isPresent();
        AttemptView view = viewOpt.get();
        assertThat(view.reviewable()).isTrue();
        assertThat(view.items()).hasSize(4);
        assertThat(view.items())
                .filteredOn(s -> s.itemId().equals(parentItemId) || s.itemId().equals(essayItemId))
                .allSatisfy(s -> assertThat(s.eligibility()).isEqualTo(Eligibility.HIDDEN));

        ExplanationSource child1 = explanationSourcePort.load(student, attempt.attemptId(), child1ItemId).orElseThrow();
        assertThat(child1.eligibility()).isEqualTo(Eligibility.ELIGIBLE);
        assertThat(child1.parentPassageHtml()).contains("Đoạn ngữ liệu").doesNotContain("Câu anh em bí mật");
        assertThat(child1.solutionHtml()).contains("Lời giải câu 1");
        assertThat(child1.options())
                .extracting(OptionItem::label, OptionItem::correct, OptionItem::chosen)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("A", false, false),
                        org.assertj.core.groups.Tuple.tuple("B", true, false),
                        org.assertj.core.groups.Tuple.tuple("C", false, true));
        assertThat(child1.options().get(2).contentHtml()).contains("Nội dung gốc A");

        assertThat(child1.assets())
                .extracting(SourceAsset::assetId, SourceAsset::place, SourceAsset::placeLabel)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(parentPassageImg, AssetPlace.PARENT_PASSAGE, null),
                        org.assertj.core.groups.Tuple.tuple(parentAudioV1, AssetPlace.PARENT_ATTACHMENT, null),
                        org.assertj.core.groups.Tuple.tuple(childAttachImg, AssetPlace.ATTACHMENT, null),
                        org.assertj.core.groups.Tuple.tuple(optionImg, AssetPlace.OPTION, "A"),
                        org.assertj.core.groups.Tuple.tuple(solutionImg, AssetPlace.SOLUTION, null));
        assertThat(child1.assets())
                .extracting(SourceAsset::assetId)
                .doesNotContain(siblingImg);
    }
}
