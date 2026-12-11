package vn.unicom.thi360.attempt.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse;
import vn.unicom.thi360.attempt.analysis.application.PracticeAnalysisService;
import vn.unicom.thi360.attempt.analysis.infrastructure.PracticeAnalysisRepository;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestionService;
import vn.unicom.thi360.attempt.application.AttemptAccessGate;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup;
import vn.unicom.thi360.shared.api.NotFoundException;

class PracticeAnalysisServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T08:00:00Z");

    @Test
    void getForAdminUserUsesTargetUserIdWithoutRequiringLearnerAccessGate() {
        AttemptAccessGate accessGate = mock(AttemptAccessGate.class);
        UserDirectory userDirectory = mock(UserDirectory.class);
        PracticeAnalysisRepository repository = mock(PracticeAnalysisRepository.class);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        PublishedExamPort publishedExamPort = mock(PublishedExamPort.class);
        EntitlementPort entitlementPort = mock(EntitlementPort.class);
        QuestionLevelLookup questionLevelLookup = mock(QuestionLevelLookup.class);
        PracticeSuggestionService suggestionService = mock(PracticeSuggestionService.class);

        UUID studentId = UUID.randomUUID();
        when(userDirectory.findDetailById(studentId)).thenReturn(Optional.of(
                new UserDetailSummary(
                        studentId, "U000010", "student10", "Học viên 10", "s10@thi360.vn", null, "ACTIVE", false, false)));
        when(repository.findValidExamKinds(studentId)).thenReturn(List.of());
        when(catalogLookup.listGroupItems("EXAM")).thenReturn(List.of());

        PracticeAnalysisService service = new PracticeAnalysisService(
                accessGate,
                userDirectory,
                repository,
                catalogLookup,
                publishedExamPort,
                entitlementPort,
                questionLevelLookup,
                suggestionService,
                Clock.fixed(NOW, ZoneOffset.UTC));

        PracticeAnalysisResponse response = service.getForAdminUser(studentId, null, null, null);

        assertThat(response.filters().selectedKindCode()).isNull();
        assertThat(response.filters().availableKinds()).isEmpty();
        assertThat(response.summary().attemptCount()).isZero();
        assertThat(response.notices()).extracting(PracticeAnalysisResponse.PracticeAnalysisNotice::code)
                .containsExactly("NO_SCORED_ATTEMPTS");
        verify(repository).findValidExamKinds(studentId);
        verifyNoInteractions(accessGate);
    }

    @Test
    void getForAdminUserRejectsMissingProvisioningAndPlatformAdminAccounts() {
        AttemptAccessGate accessGate = mock(AttemptAccessGate.class);
        UserDirectory userDirectory = mock(UserDirectory.class);
        PracticeAnalysisRepository repository = mock(PracticeAnalysisRepository.class);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        PublishedExamPort publishedExamPort = mock(PublishedExamPort.class);
        EntitlementPort entitlementPort = mock(EntitlementPort.class);
        QuestionLevelLookup questionLevelLookup = mock(QuestionLevelLookup.class);
        PracticeSuggestionService suggestionService = mock(PracticeSuggestionService.class);

        UUID missingId = UUID.randomUUID();
        UUID provisioningId = UUID.randomUUID();
        UUID platformAdminId = UUID.randomUUID();

        when(userDirectory.findDetailById(missingId)).thenReturn(Optional.empty());
        when(userDirectory.findDetailById(provisioningId)).thenReturn(Optional.of(
                new UserDetailSummary(
                        provisioningId, "U000011", "prov", "Prov", null, null, "PROVISIONING", false, false)));
        when(userDirectory.findDetailById(platformAdminId)).thenReturn(Optional.of(
                new UserDetailSummary(
                        platformAdminId, "PA001", "root", "Platform Admin", null, null, "ACTIVE", false, true)));

        PracticeAnalysisService service = new PracticeAnalysisService(
                accessGate,
                userDirectory,
                repository,
                catalogLookup,
                publishedExamPort,
                entitlementPort,
                questionLevelLookup,
                suggestionService,
                Clock.fixed(NOW, ZoneOffset.UTC));

        for (UUID id : List.of(missingId, provisioningId, platformAdminId)) {
            assertThatThrownBy(() -> service.getForAdminUser(id, null, null, null))
                    .isInstanceOf(NotFoundException.class);
        }
        verifyNoInteractions(accessGate, repository);
    }
}
