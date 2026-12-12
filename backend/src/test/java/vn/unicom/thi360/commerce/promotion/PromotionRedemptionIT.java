package vn.unicom.thi360.commerce.promotion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.PromotionRevisionChangedException;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.RedemptionView;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.ReserveRequest;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.Promotion;
import vn.unicom.thi360.commerce.promotion.domain.PromotionAudienceType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.domain.PromotionStatus;
import vn.unicom.thi360.commerce.promotion.domain.RedemptionState;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.ids.Ids;

/**
 * AC-16, AC-17, AC-18: State transitions and invariants of {@code PromotionRedemptionService}.
 */
class PromotionRedemptionIT extends PromotionIntegrationTest {

    @Test
    void reserveConfirmReleaseStates() {
        Promotion voucher = saveVoucher(5, 2);
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID orderA = stubOrder(userA, "DH001");
        UUID orderB = stubOrder(userB, "DH002");

        // Reserve -> RESERVED & used_count + 1; idempotent repeat changes nothing.
        RedemptionView reservedA = redemptionService.reserve(voucher.getId(), userA, orderA, "DH001", 20_000L);
        assertThat(reservedA.state()).isEqualTo(RedemptionState.RESERVED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        RedemptionView repeatedReserveA = redemptionService.reserve(voucher.getId(), userA, orderA, "DH001", 20_000L);
        assertThat(repeatedReserveA.id()).isEqualTo(reservedA.id());
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        // Confirm -> CONFIRMED; idempotent repeat keeps CONFIRMED & used_count unchanged.
        RedemptionView confirmedA = redemptionService.confirm(voucher.getId(), orderA);
        assertThat(confirmedA.state()).isEqualTo(RedemptionState.CONFIRMED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        RedemptionView repeatedConfirmA = redemptionService.confirm(voucher.getId(), orderA);
        assertThat(repeatedConfirmA.state()).isEqualTo(RedemptionState.CONFIRMED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        // Separate reserve -> release -> RELEASED & used_count - 1; idempotent repeat keeps count unchanged.
        RedemptionView reservedB = redemptionService.reserve(voucher.getId(), userB, orderB, "DH002", 20_000L);
        assertThat(reservedB.state()).isEqualTo(RedemptionState.RESERVED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(2);

        RedemptionView releasedB = redemptionService.release(voucher.getId(), orderB);
        assertThat(releasedB.state()).isEqualTo(RedemptionState.RELEASED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        RedemptionView repeatedReleaseB = redemptionService.release(voucher.getId(), orderB);
        assertThat(repeatedReleaseB.state()).isEqualTo(RedemptionState.RELEASED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);
    }

    @Test
    void confirmedRedemptionIsNeverReleased() {
        Promotion voucher = saveVoucher(5, null);
        UUID userId = UUID.randomUUID();
        UUID orderId = stubOrder(userId);

        redemptionService.reserve(voucher.getId(), userId, orderId, 20_000L);
        redemptionService.confirm(voucher.getId(), orderId);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        // E23 / AC-17: release on a CONFIRMED redemption must be a no-op.
        RedemptionView afterRelease = redemptionService.release(voucher.getId(), orderId);
        assertThat(afterRelease.state()).isEqualTo(RedemptionState.CONFIRMED);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);
    }

    @Test
    void lateReclaimMayExceedLimit() {
        Promotion voucher = saveVoucher(1, null);
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        UUID orderA = stubOrder(userA);
        UUID orderB = stubOrder(userB);

        // Order A reserves and releases, freeing the single slot.
        redemptionService.reserve(voucher.getId(), userA, orderA, 20_000L);
        redemptionService.release(voucher.getId(), orderA);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isZero();

        // Order B takes the single slot.
        redemptionService.reserve(voucher.getId(), userB, orderB, 20_000L);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);
        assertThat(count(promotionRow(voucher.getId()), "over_limit_count")).isZero();

        // Late payment arrives for order A -> reclaim transitions RELEASED -> CONFIRMED and increments over_limit_count.
        RedemptionView reclaimedA = redemptionService.reclaim(voucher.getId(), orderA);
        assertThat(reclaimedA.state()).isEqualTo(RedemptionState.CONFIRMED);
        var row = promotionRow(voucher.getId());
        assertThat(count(row, "used_count")).isEqualTo(2);
        assertThat(count(row, "over_limit_count")).isEqualTo(1);

        // Repeated reclaim is idempotent.
        RedemptionView repeatedReclaim = redemptionService.reclaim(voucher.getId(), orderA);
        assertThat(repeatedReclaim.state()).isEqualTo(RedemptionState.CONFIRMED);
        row = promotionRow(voucher.getId());
        assertThat(count(row, "used_count")).isEqualTo(2);
        assertThat(count(row, "over_limit_count")).isEqualTo(1);
    }

    @Test
    void orderBatchOperationsAndRollbackWorkAtomically() {
        Promotion auto = saveAuto(10, PromotionStatus.ACTIVE,
                Instant.now().minus(1, ChronoUnit.HOURS), Instant.now().plus(1, ChronoUnit.DAYS), null);
        Promotion voucher = saveVoucher(1, null);

        // Success path: reserveForOrder -> confirmByOrder
        UUID userConfirmed = UUID.randomUUID();
        UUID orderConfirmed = stubOrder(userConfirmed, "DH-BATCH-1");
        List<RedemptionView> reserved = redemptionService.reserveForOrder(
                userConfirmed, orderConfirmed, "DH-BATCH-1",
                List.of(new ReserveRequest(auto.getId(), 10_000L), new ReserveRequest(voucher.getId(), 20_000L)));
        assertThat(reserved).hasSize(2).allSatisfy(v -> assertThat(v.state()).isEqualTo(RedemptionState.RESERVED));

        List<RedemptionView> confirmed = redemptionService.confirmByOrder(orderConfirmed);
        assertThat(confirmed).hasSize(2).allSatisfy(v -> assertThat(v.state()).isEqualTo(RedemptionState.CONFIRMED));
        assertThat(count(promotionRow(auto.getId()), "used_count")).isEqualTo(1);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);

        // Atomic rollback: second promo is exhausted -> neither redemption nor used_count persists for orderFailed
        UUID userFailed = UUID.randomUUID();
        UUID orderFailed = stubOrder(userFailed, "DH-BATCH-FAIL");
        assertThatThrownBy(() -> redemptionService.reserveForOrder(
                userFailed, orderFailed, "DH-BATCH-FAIL",
                List.of(new ReserveRequest(auto.getId(), 10_000L), new ReserveRequest(voucher.getId(), 20_000L))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getCode())
                .isEqualTo("VOUCHER_EXHAUSTED");
        assertThat(count(promotionRow(auto.getId()), "used_count")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM commerce.promotion_redemption WHERE order_id = ?",
                Long.class, orderFailed)).isZero();

        // releaseByOrder + reclaimByOrder within limit keeps over_limit_count == 0
        Promotion secondVoucher = saveVoucher(5, null);
        UUID userReleaseReclaim = UUID.randomUUID();
        UUID orderReleaseReclaim = stubOrder(userReleaseReclaim, "DH-BATCH-REL");
        redemptionService.reserveForOrder(
                userReleaseReclaim, orderReleaseReclaim, "DH-BATCH-REL",
                List.of(new ReserveRequest(auto.getId(), 10_000L), new ReserveRequest(secondVoucher.getId(), 15_000L)));
        List<RedemptionView> released = redemptionService.releaseByOrder(orderReleaseReclaim);
        assertThat(released).hasSize(2).allSatisfy(v -> assertThat(v.state()).isEqualTo(RedemptionState.RELEASED));
        assertThat(count(promotionRow(auto.getId()), "used_count")).isEqualTo(1);
        assertThat(count(promotionRow(secondVoucher.getId()), "used_count")).isZero();

        List<RedemptionView> reclaimed = redemptionService.reclaimByOrder(orderReleaseReclaim);
        assertThat(reclaimed).hasSize(2).allSatisfy(v -> assertThat(v.state()).isEqualTo(RedemptionState.CONFIRMED));
        assertThat(count(promotionRow(auto.getId()), "over_limit_count")).isZero();
        assertThat(count(promotionRow(secondVoucher.getId()), "over_limit_count")).isZero();
    }

    @Test
    void stateAndEligibilityGuardsRejectInvalidTransitions() {
        Instant now = Instant.now();
        Promotion stopped = saveAuto(5, PromotionStatus.STOPPED,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), null);
        Promotion expired = saveAuto(5, PromotionStatus.ACTIVE,
                now.minus(2, ChronoUnit.DAYS), now.minus(1, ChronoUnit.MINUTES), null);
        Promotion upcoming = saveAuto(5, PromotionStatus.ACTIVE,
                now.plus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), null);
        Promotion deleted = saveAuto(5, PromotionStatus.ACTIVE,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), now.minusSeconds(10));

        assertThatThrownBy(() -> redemptionService.reserve(stopped.getId(), UUID.randomUUID(), UUID.randomUUID(), 5_000L))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getCode())
                .isEqualTo("VOUCHER_INVALID");
        assertThatThrownBy(() -> redemptionService.reserve(expired.getId(), UUID.randomUUID(), UUID.randomUUID(), 5_000L))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getCode())
                .isEqualTo("VOUCHER_EXPIRED");
        assertThatThrownBy(() -> redemptionService.reserve(upcoming.getId(), UUID.randomUUID(), UUID.randomUUID(), 5_000L))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getCode())
                .isEqualTo("VOUCHER_INVALID");
        assertThatThrownBy(() -> redemptionService.reserve(deleted.getId(), UUID.randomUUID(), UUID.randomUUID(), 5_000L))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getCode())
                .isEqualTo("VOUCHER_INVALID");

        // Released redemption cannot be re-reserved or confirmed (409 CONFLICT); within-limit reclaim keeps over_limit=0
        Promotion voucher = saveVoucher(2, null);
        UUID userId = UUID.randomUUID();
        UUID orderId = stubOrder(userId);
        redemptionService.reserve(voucher.getId(), userId, orderId, 10_000L);
        redemptionService.release(voucher.getId(), orderId);

        assertThatThrownBy(() -> redemptionService.reserve(voucher.getId(), userId, orderId, 10_000L))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> redemptionService.confirm(voucher.getId(), orderId))
                .isInstanceOf(ConflictException.class);

        RedemptionView reclaimed = redemptionService.reclaim(voucher.getId(), orderId);
        assertThat(reclaimed.state()).isEqualTo(RedemptionState.CONFIRMED);
        var row = promotionRow(voucher.getId());
        assertThat(count(row, "used_count")).isEqualTo(1);
        assertThat(count(row, "over_limit_count")).isZero();
    }

    @Test
    void rejectsReserveWhenExpectedRevisionDoesNotMatchLockedPromotion() {
        Promotion voucher = saveVoucher(5, null);
        long initialRevision = voucher.getRevision();
        jdbc.update("UPDATE commerce.promotion SET revision = revision + 1 WHERE id = ?", voucher.getId());

        UUID userId = UUID.randomUUID();
        UUID orderId = stubOrder(userId, "DH-REV-1");

        assertThatThrownBy(() -> redemptionService.reserveForOrder(
                userId, orderId, "DH-REV-1",
                List.of(new ReserveRequest(voucher.getId(), 20_000L, initialRevision))))
                .isInstanceOf(PromotionRevisionChangedException.class);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isZero();

        List<RedemptionView> reserved = redemptionService.reserveForOrder(
                userId, orderId, "DH-REV-1",
                List.of(new ReserveRequest(voucher.getId(), 20_000L, initialRevision + 1)));
        assertThat(reserved).hasSize(1);
        assertThat(count(promotionRow(voucher.getId()), "used_count")).isEqualTo(1);
    }

    @Test
    void reserveRequestUnits() {
        Instant now = Instant.now();
        Promotion auto = saveAuto(10, PromotionStatus.ACTIVE,
                now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.DAYS), null);
        jdbc.update("UPDATE commerce.promotion SET per_user_limit = 4 WHERE id = ?", auto.getId());
        long rev = auto.getRevision();

        ReserveRequest singleArgCtor = new ReserveRequest(auto.getId(), 10_000L);
        ReserveRequest fourArgUnitOne = new ReserveRequest(auto.getId(), 1, 10_000L, null);
        assertThat(singleArgCtor).isEqualTo(fourArgUnitOne);
        assertThat(new ReserveRequest(auto.getId(), 10_000L, rev))
                .isEqualTo(new ReserveRequest(auto.getId(), 1, 10_000L, rev));

        UUID user1 = UUID.randomUUID();
        UUID order1 = stubOrder(user1, "DH-U-1");
        List<RedemptionView> r1 = redemptionService.reserveForOrder(
                user1, order1, "DH-U-1",
                List.of(new ReserveRequest(auto.getId(), 3, 30_000L, rev)));
        assertThat(r1).hasSize(1);
        assertThat(r1.getFirst().units()).isEqualTo(3);
        assertThat(count(promotionRow(auto.getId()), "used_count")).isEqualTo(1);
        var dbRow1 = jdbc.queryForMap(
                "SELECT user_id, order_id, units FROM commerce.promotion_redemption WHERE promotion_id = ? AND order_id = ?",
                auto.getId(), order1);
        assertThat(dbRow1.get("user_id")).isEqualTo(user1);
        assertThat(dbRow1.get("order_id")).isEqualTo(order1);
        assertThat(((Number) dbRow1.get("units")).intValue()).isEqualTo(3);

        // 3 + 2 > 4 rejected with VOUCHER_USER_LIMIT
        UUID order2 = stubOrder(user1, "DH-U-2");
        assertThatThrownBy(() -> redemptionService.reserveForOrder(
                user1, order2, "DH-U-2",
                List.of(new ReserveRequest(auto.getId(), 2, 20_000L, rev))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).getCode())
                .isEqualTo("VOUCHER_USER_LIMIT");

        // 3 + 1 == 4 succeeds with 2-arg single-unit constructor
        List<RedemptionView> r2 = redemptionService.reserveForOrder(
                user1, order2, "DH-U-2",
                List.of(new ReserveRequest(auto.getId(), 10_000L)));
        assertThat(r2).hasSize(1);
        assertThat(r2.getFirst().units()).isEqualTo(1);
        assertThat(count(promotionRow(auto.getId()), "used_count")).isEqualTo(2);

        // Mismatched revision with 4-arg constructor still throws PromotionRevisionChangedException
        UUID user2 = UUID.randomUUID();
        UUID order3 = stubOrder(user2, "DH-U-3");
        assertThatThrownBy(() -> redemptionService.reserveForOrder(
                user2, order3, "DH-U-3",
                List.of(new ReserveRequest(auto.getId(), 2, 20_000L, rev + 99))))
                .isInstanceOf(PromotionRevisionChangedException.class);
        assertThat(count(promotionRow(auto.getId()), "used_count")).isEqualTo(2);
    }

    private Promotion saveAuto(
            Integer totalLimit, PromotionStatus status, Instant startsAt, Instant endsAt, Instant deletedAt) {
        Instant now = Instant.now();
        UUID id = trackPromotion(Ids.newId());
        Promotion auto = Promotion.auto(
                id, "Auto " + id, null, DiscountType.AMOUNT, 10_000L, null,
                startsAt, endsAt, totalLimit, null, PromotionScope.ALL, status, now, null, null);
        if (deletedAt != null) {
            auto.softDelete(deletedAt, null, null);
        }
        return promotionRepository.saveAndFlush(auto);
    }
}
