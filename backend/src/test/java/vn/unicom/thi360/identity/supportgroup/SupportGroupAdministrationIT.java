package vn.unicom.thi360.identity.supportgroup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupStatus;
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupInactiveException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

class SupportGroupAdministrationIT extends AbstractIntegrationTest {

    @Autowired private SupportGroupAdministration administration;
    @Autowired private SupportGroupDirectory directory;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TransactionTemplate tx;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createGroupPersistsBilingualNamesActiveNotIntakeAndAudits() throws Exception {
        UUID actorId = setPlatformActor();
        String suffix = shortSuffix();
        String vi = "Hỗ trợ thanh toán " + suffix;
        String en = "Payment support " + suffix;

        SupportGroupRecord created = administration.create("  " + vi + "  ", "  " + en + "  ");

        assertThat(created.id()).isNotNull();
        assertThat(created.nameVi()).isEqualTo(vi);
        assertThat(created.nameEn()).isEqualTo(en);
        assertThat(created.status()).isEqualTo(SupportGroupStatus.ACTIVE);
        assertThat(created.intake()).isFalse();
        assertThat(created.version()).isZero();
        assertThat(created.createdBy()).isEqualTo(actorId);
        assertThat(created.updatedBy()).isEqualTo(actorId);

        var ref = directory.find(created.id()).orElseThrow();
        assertThat(ref.nameVi()).isEqualTo(vi);
        assertThat(ref.nameEn()).isEqualTo(en);
        assertThat(ref.active()).isTrue();
        assertThat(ref.intake()).isFalse();
        assertThat(directory.byIds(List.of(created.id()))).containsKey(created.id());
        assertThat(directory.listActive()).anyMatch(g -> g.id().equals(created.id()));

        JsonNode audit = latestAudit(created.id(), "SUPPORT_GROUP_CREATE");
        assertThat(audit.path("actorId").asText()).isEqualTo(actorId.toString());
        assertThat(audit.path("actorType").asText()).isEqualTo("PLATFORM");
        assertThat(audit.path("after").path("nameVi").asText()).isEqualTo(vi);
        assertThat(audit.path("after").path("nameEn").asText()).isEqualTo(en);
        assertThat(audit.path("after").path("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void duplicateNormalizedNamesAreRejectedWith409AndNoMutation() {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord first = administration.create("Hỗ trợ thanh toán " + suffix, "Payment support " + suffix);
        SupportGroupRecord second = administration.create("Hỗ trợ kỹ thuật " + suffix, "Technical support " + suffix);
        int auditCountBefore = auditCountFor(first.id()) + auditCountFor(second.id());

        assertThatThrownBy(() -> administration.create(
                        " hỗ trợ THANH TOÁN " + suffix.toUpperCase() + " ",
                        "Unique English " + suffix))
                .isInstanceOf(ConflictException.class)
                .satisfies(ex -> {
                    ConflictException ce = (ConflictException) ex;
                    assertThat(ce.getCode()).isEqualTo("SUPPORT_GROUP_NAME_TAKEN");
                    assertThat(ce.getFieldErrors()).extracting(FieldError::field).containsExactly("nameVi");
                });

        assertThatThrownBy(() -> administration.create(
                        "Tên Việt riêng " + suffix,
                        " PAYMENT support " + suffix.toUpperCase() + " "))
                .isInstanceOf(ConflictException.class)
                .satisfies(ex -> {
                    ConflictException ce = (ConflictException) ex;
                    assertThat(ce.getCode()).isEqualTo("SUPPORT_GROUP_NAME_TAKEN");
                    assertThat(ce.getFieldErrors()).extracting(FieldError::field).containsExactly("nameEn");
                });

        assertThatThrownBy(() -> administration.rename(
                        second.id(),
                        " hỗ trợ THANH TOÁN " + suffix.toUpperCase() + " ",
                        second.nameEn(),
                        second.version()))
                .isInstanceOf(ConflictException.class)
                .satisfies(ex -> {
                    ConflictException ce = (ConflictException) ex;
                    assertThat(ce.getCode()).isEqualTo("SUPPORT_GROUP_NAME_TAKEN");
                    assertThat(ce.getFieldErrors()).extracting(FieldError::field).containsExactly("nameVi");
                });

        var reloadedSecond = directory.find(second.id()).orElseThrow();
        assertThat(reloadedSecond.nameVi()).isEqualTo(second.nameVi());
        assertThat(reloadedSecond.nameEn()).isEqualTo(second.nameEn());
        assertThat(auditCountFor(first.id()) + auditCountFor(second.id())).isEqualTo(auditCountBefore);
    }

    @Test
    void invalidNamesFailValidationWithFieldErrors() {
        setPlatformActor();
        String tooLong = "a".repeat(81);

        assertThatThrownBy(() -> administration.create("   ", "Valid English"))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getFieldErrors())
                        .extracting(FieldError::field)
                        .containsExactly("nameVi"));

        assertThatThrownBy(() -> administration.create("Tên hợp lệ", null))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getFieldErrors())
                        .extracting(FieldError::field)
                        .containsExactly("nameEn"));

        assertThatThrownBy(() -> administration.create(tooLong, tooLong))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getFieldErrors())
                        .extracting(FieldError::field)
                        .containsExactlyInAnyOrder("nameVi", "nameEn"));
    }

    @Test
    void renameChecksOptimisticLockAndAuditsOldAndNewBilingualNames() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        String oldVi = "Hỗ trợ thanh toán " + suffix;
        String oldEn = "Payment support " + suffix;
        String newVi = "Thanh toán & hoàn tiền " + suffix;
        String newEn = "Payments & refunds " + suffix;

        SupportGroupRecord created = administration.create(oldVi, oldEn);
        SupportGroupRecord renamed = administration.rename(created.id(), newVi, newEn, created.version());

        assertThat(renamed.nameVi()).isEqualTo(newVi);
        assertThat(renamed.nameEn()).isEqualTo(newEn);
        assertThat(renamed.version()).isEqualTo(created.version() + 1);

        JsonNode audit = latestAudit(created.id(), "SUPPORT_GROUP_RENAME");
        assertThat(audit.path("before").path("nameVi").asText()).isEqualTo(oldVi);
        assertThat(audit.path("before").path("nameEn").asText()).isEqualTo(oldEn);
        assertThat(audit.path("after").path("nameVi").asText()).isEqualTo(newVi);
        assertThat(audit.path("after").path("nameEn").asText()).isEqualTo(newEn);

        assertThatThrownBy(() -> administration.rename(
                        created.id(), "Tên đè " + suffix, "Overwrite " + suffix, created.version()))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getCode())
                .isEqualTo("VERSION_CONFLICT");

        var afterConflict = directory.find(created.id()).orElseThrow();
        assertThat(afterConflict.nameVi()).isEqualTo(newVi);
        assertThat(afterConflict.nameEn()).isEqualTo(newEn);

        assertThatThrownBy(() -> administration.rename(UUID.randomUUID(), "X", "Y", 0))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void suspendAndReopenEnforceActiveForNewWorkAndAudit() throws Exception {
        setPlatformActor();
        String suffix = shortSuffix();
        SupportGroupRecord created = administration.create("Nhóm vận hành " + suffix, "Ops team " + suffix);

        SupportGroupRecord suspended = administration.suspend(created.id(), created.version(), null);
        assertThat(suspended.status()).isEqualTo(SupportGroupStatus.INACTIVE);
        assertThat(suspended.version()).isEqualTo(created.version() + 1);
        assertThat(directory.listActive()).noneMatch(g -> g.id().equals(created.id()));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> directory.requireActiveForNewWork(created.id())))
                .isInstanceOf(SupportGroupInactiveException.class)
                .extracting(ex -> ((ConflictException) ex).getCode())
                .isEqualTo("SUPPORT_GROUP_INACTIVE");

        JsonNode suspendAudit = latestAudit(created.id(), "SUPPORT_GROUP_SUSPEND");
        assertThat(suspendAudit.path("before").path("status").asText()).isEqualTo("ACTIVE");
        assertThat(suspendAudit.path("after").path("status").asText()).isEqualTo("INACTIVE");

        assertThatThrownBy(() -> administration.reopen(created.id(), created.version(), null))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getCode())
                .isEqualTo("VERSION_CONFLICT");

        SupportGroupRecord reopened = administration.reopen(created.id(), suspended.version(), null);
        assertThat(reopened.status()).isEqualTo(SupportGroupStatus.ACTIVE);
        assertThat(reopened.version()).isEqualTo(suspended.version() + 1);
        assertThat(directory.listActive()).anyMatch(g -> g.id().equals(created.id()));
        tx.executeWithoutResult(s -> directory.requireActiveForNewWork(created.id()));

        JsonNode reopenAudit = latestAudit(created.id(), "SUPPORT_GROUP_REOPEN");
        assertThat(reopenAudit.path("before").path("status").asText()).isEqualTo("INACTIVE");
        assertThat(reopenAudit.path("after").path("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void lifecycleReasonMatrixPersistsNormalizedReasonRejectsOver500AndSkipsAuditOnNoOp() throws Exception {
        setPlatformActor();
        UUID originalIntakeId = directory.intakeGroupId();
        String suffix = shortSuffix();
        String exact500 = "z".repeat(500);
        String tooLong = "z".repeat(501);

        SupportGroupRecord group = administration.create("Nhóm dịch vụ " + suffix, "Service team " + suffix);
        SupportGroupRecord peer = administration.create("Nhóm phụ " + suffix, "Peer team " + suffix);

        try {
            SupportGroupRecord s1 = administration.suspend(group.id(), group.version(), "  Gộp nhóm từ 16/12  ");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_SUSPEND").path("reason").asText())
                    .isEqualTo("Gộp nhóm từ 16/12");

            int countBeforeSuspendNoOp = auditCountFor(group.id());
            SupportGroupRecord sNoOp = administration.suspend(group.id(), s1.version(), "Lý do không đổi");
            assertThat(sNoOp.version()).isEqualTo(s1.version());
            assertThat(auditCountFor(group.id())).isEqualTo(countBeforeSuspendNoOp);

            assertThatThrownBy(() -> administration.reopen(group.id(), s1.version(), tooLong))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(ex -> assertReasonSizeError((ValidationException) ex));
            assertThat(directory.find(group.id()).orElseThrow().active()).isFalse();
            assertThat(auditCountFor(group.id())).isEqualTo(countBeforeSuspendNoOp);

            SupportGroupRecord r1 = administration.reopen(group.id(), s1.version(), "\t Mở lại dịch vụ \n");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_REOPEN").path("reason").asText())
                    .isEqualTo("Mở lại dịch vụ");

            int countBeforeReopenNoOp = auditCountFor(group.id());
            SupportGroupRecord rNoOp = administration.reopen(group.id(), r1.version(), "Lý do không đổi");
            assertThat(rNoOp.version()).isEqualTo(r1.version());
            assertThat(auditCountFor(group.id())).isEqualTo(countBeforeReopenNoOp);

            assertThatThrownBy(() -> administration.suspend(group.id(), r1.version(), "  " + tooLong + "  "))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(ex -> assertReasonSizeError((ValidationException) ex));
            assertThat(directory.find(group.id()).orElseThrow().active()).isTrue();
            assertThat(auditCountFor(group.id())).isEqualTo(countBeforeReopenNoOp);

            assertThatThrownBy(() -> administration.makeIntake(group.id(), r1.version(), tooLong))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(ex -> assertReasonSizeError((ValidationException) ex));
            assertThat(directory.intakeGroupId()).isEqualTo(originalIntakeId);
            assertThat(auditCountFor(group.id())).isEqualTo(countBeforeReopenNoOp);

            SupportGroupRecord cur = r1;
            for (String blank : new String[] {null, "", "   \t\n  "}) {
                cur = administration.suspend(group.id(), cur.version(), blank);
                assertThat(latestAudit(group.id(), "SUPPORT_GROUP_SUSPEND").path("reason").isNull()).isTrue();
                cur = administration.reopen(group.id(), cur.version(), blank);
                assertThat(latestAudit(group.id(), "SUPPORT_GROUP_REOPEN").path("reason").isNull()).isTrue();
            }

            cur = administration.suspend(group.id(), cur.version(), "  " + exact500 + "  ");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_SUSPEND").path("reason").asText()).isEqualTo(exact500);
            cur = administration.reopen(group.id(), cur.version(), "  " + exact500 + "  ");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_REOPEN").path("reason").asText()).isEqualTo(exact500);

            cur = administration.makeIntake(group.id(), cur.version(), "  Đặt nhóm tiếp nhận  ");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_SET_INTAKE").path("reason").asText())
                    .isEqualTo("Đặt nhóm tiếp nhận");

            int countBeforeIntakeNoOp = auditCountFor(group.id());
            SupportGroupRecord intakeNoOp = administration.makeIntake(group.id(), cur.version(), "Đặt tiếp nhận lặp");
            assertThat(intakeNoOp.version()).isEqualTo(cur.version());
            assertThat(auditCountFor(group.id())).isEqualTo(countBeforeIntakeNoOp);

            SupportGroupRecord peerIntake = administration.makeIntake(peer.id(), peer.version(), null);
            assertThat(latestAudit(peer.id(), "SUPPORT_GROUP_SET_INTAKE").path("reason").isNull()).isTrue();

            cur = administration.makeIntake(group.id(), versionOf(group.id()), "");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_SET_INTAKE").path("reason").isNull()).isTrue();

            peerIntake = administration.makeIntake(peer.id(), versionOf(peer.id()), "   \t\n  ");
            assertThat(latestAudit(peer.id(), "SUPPORT_GROUP_SET_INTAKE").path("reason").isNull()).isTrue();

            cur = administration.makeIntake(group.id(), versionOf(group.id()), "  " + exact500 + "  ");
            assertThat(latestAudit(group.id(), "SUPPORT_GROUP_SET_INTAKE").path("reason").asText())
                    .isEqualTo(exact500);
            assertThat(peerIntake.id()).isEqualTo(peer.id());
            assertThat(cur.intake()).isTrue();
        } finally {
            if (!directory.intakeGroupId().equals(originalIntakeId)) {
                administration.makeIntake(originalIntakeId, versionOf(originalIntakeId), null);
            }
        }
    }

    private static void assertReasonSizeError(ValidationException ex) {
        assertThat(ex.getFieldErrors()).hasSize(1);
        FieldError error = ex.getFieldErrors().getFirst();
        assertThat(error.field()).isEqualTo("reason");
        assertThat(error.code()).isEqualTo("SIZE");
        assertThat(error.message()).isEqualTo("Lý do tối đa 500 ký tự");
    }

    private int versionOf(UUID groupId) {
        Integer version = jdbc.queryForObject(
                "SELECT version FROM identity.support_group WHERE id = ?", Integer.class, groupId);
        assertThat(version).isNotNull();
        return version;
    }

    private UUID setPlatformActor() {
        UUID actorId = UUID.randomUUID();
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new CurrentUserAuthenticationToken(
                new CurrentUser(actorId, "platform", Realm.MASTER, Access.MANAGE, PermissionSet.all()),
                "sg-admin-sid"));
        SecurityContextHolder.setContext(ctx);
        return actorId;
    }

    private JsonNode latestAudit(UUID groupId, String action) throws Exception {
        String raw = jdbc.queryForObject("""
                SELECT payload::text FROM shared.outbox_event
                WHERE topic = 'audit' AND payload->>'targetId' = ? AND payload->>'action' = ?
                ORDER BY created_at DESC, id DESC LIMIT 1
                """, String.class, groupId.toString(), action);
        return mapper.readTree(raw);
    }

    private int auditCountFor(UUID groupId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM shared.outbox_event
                WHERE topic = 'audit' AND payload->>'targetId' = ?
                """, Integer.class, groupId.toString());
        return count == null ? 0 : count;
    }

    private static String shortSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
