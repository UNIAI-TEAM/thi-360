package vn.unicom.thi360.identity.supportgroup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake.QuestionConflict;

class QuestionConflictIntakeIT extends AbstractIntegrationTest {

    @Autowired private QuestionConflictIntake conflictIntake;
    @Autowired private SupportGroupAdministration administration;
    @Autowired private SupportGroupDirectory directory;
    @Autowired private JdbcTemplate jdbc;

    private UUID originalIntakeId;

    @BeforeEach
    void rememberIntake() {
        originalIntakeId = directory.intakeGroupId();
    }

    @AfterEach
    void restoreIntake() {
        try {
            if (!directory.intakeGroupId().equals(originalIntakeId)) {
                setPlatformActor();
                int v = versionOf(originalIntakeId);
                administration.makeIntake(originalIntakeId, v);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void questionConflictsFollowThreeBranchesAcrossIntakeGroupSwitch() {
        UUID question1 = Ids.newId();
        UUID question2 = Ids.newId();
        UUID output1 = Ids.newId();
        UUID output2 = Ids.newId();
        UUID output3 = Ids.newId();

        UUID firstTicket = conflictIntake.report(new QuestionConflict(question1, 1, "Sai đáp án câu 1", output1));
        assertThat(queueOf(firstTicket)).isEqualTo(originalIntakeId);

        setPlatformActor();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        SupportGroupRecord newIntake = administration.create("Nhóm học thuật " + suffix, "Academic team " + suffix);
        administration.makeIntake(newIntake.id(), newIntake.version());
        SecurityContextHolder.clearContext();

        // Branch 1: replay same output returns original ticket in original group.
        UUID replayed = conflictIntake.report(new QuestionConflict(question1, 1, "Sai đáp án câu 1", output1));
        assertThat(replayed).isEqualTo(firstTicket);
        assertThat(queueOf(firstTicket)).isEqualTo(originalIntakeId);

        // Branch 2: different output on same open question/version merges into open ticket without changing its group.
        UUID merged = conflictIntake.report(new QuestionConflict(question1, 1, "Lặp lại xung đột câu 1", output2));
        assertThat(merged).isEqualTo(firstTicket);
        assertThat(queueOf(firstTicket)).isEqualTo(originalIntakeId);
        assertThat(reportCountOf(firstTicket)).isEqualTo(2);

        // Branch 3: independent conflict creates a new ticket in the new intake group.
        UUID secondTicket = conflictIntake.report(new QuestionConflict(question2, 1, "Sai đề câu 2", output3));
        assertThat(secondTicket).isNotEqualTo(firstTicket);
        assertThat(queueOf(secondTicket)).isEqualTo(newIntake.id());
        assertThat(reportCountOf(secondTicket)).isEqualTo(1);
    }

    private UUID queueOf(UUID ticketId) {
        return jdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id = ?", UUID.class, ticketId);
    }

    private int reportCountOf(UUID ticketId) {
        Integer c = jdbc.queryForObject(
                "SELECT report_count FROM support.question_conflict WHERE ticket_id = ?", Integer.class, ticketId);
        return c == null ? 0 : c;
    }

    private int versionOf(UUID id) {
        Integer v = jdbc.queryForObject("SELECT version FROM identity.support_group WHERE id = ?", Integer.class, id);
        return v == null ? 0 : v;
    }

    private void setPlatformActor() {
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), "platform", Realm.MASTER, Access.MANAGE, PermissionSet.all()),
                "sg-qc-sid"));
        SecurityContextHolder.setContext(ctx);
    }
}
