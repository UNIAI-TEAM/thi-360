package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.security.Realm;

class AdminOrderVisibilityIT extends SupportHttpFixture {
    @Autowired AdminOrderVisibility visibility;
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired vn.unicom.thi360.identity.application.AuthzSnapshotService authz;
    @Autowired vn.unicom.thi360.shared.security.SessionStore liveSessions;

    @Test void selectedOrdersMatchAdminDestinationAndLoseVisibilityAfterRevocation() throws Exception {
        var commerce = new CommerceTestFixtures(jdbc, mapper, catalog, promotions, testSecuritySupport);
        var buyer = commerce.createLearner();
        var exam = commerce.insertOnSaleProduct("HSA", 120_000, 2);
        var order = commerce.insertStubOrder(buyer, exam, OrderState.PAID, PaymentMethod.VNPAY,120_000,null,Instant.now());
        var unrelated = commerce.insertStubOrder(buyer, exam, OrderState.PAID, PaymentMethod.VNPAY,120_000,null,Instant.now());
        var selected = Set.of(order.id(),UUID.randomUUID());
        try {
            staff(QUEUE, "ORDER.VIEW","SUPPORT.VIEW");
            var viewer = login(true, null);
            var originating = new OperationsAccess.Session(account.getId(),Realm.APP,viewer.sid());
            read(viewer,"/api/v1/admin/orders/"+order.code()).andExpect(status().isOk());
            read(viewer,"/api/v1/admin/orders/DHABSENT").andExpect(status().isNotFound());
            assertThat(visibility.visibleOrderIds(originating,selected)).containsExactly(order.id()).doesNotContain(unrelated.id());
            assertThat(visibility.visibleOrderIds(originating,Set.of())).isEmpty();
            jdbc.update("""
                    DELETE FROM identity.role_permission rp USING identity.user_role ur, identity.permission p
                    WHERE rp.role_id=ur.role_id AND rp.permission_id=p.id AND ur.user_id=? AND p.code='ORDER.VIEW'
                    """, account.getId());
            authz.evict(account.getId());
            assertThat(visibility.visibleOrderIds(originating,selected)).isEmpty();
            read(viewer,"/api/v1/admin/orders/"+order.code()).andExpect(status().isForbidden());

            newAccount(); staff(QUEUE,"ORDER.VIEW");
            var revoked = login(true,null);
            var revokedOwner = new OperationsAccess.Session(account.getId(),Realm.APP,revoked.sid());
            assertThat(visibility.visibleOrderIds(revokedOwner,selected)).containsExactly(order.id());
            liveSessions.deleteAllSessions(account.getId());
            assertThat(visibility.visibleOrderIds(revokedOwner,selected)).isEmpty();
            read(revoked,"/api/v1/admin/orders/"+order.code()).andExpect(status().isUnauthorized());
        } finally { commerce.cleanup(); }
    }
}
