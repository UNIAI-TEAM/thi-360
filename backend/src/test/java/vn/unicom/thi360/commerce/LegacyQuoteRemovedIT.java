package vn.unicom.thi360.commerce;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.TestSecurity.SimulatedPrincipal;

class LegacyQuoteRemovedIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private CatalogLookup catalogLookup;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private PlatformTransactionManager txManager;

    private CommerceTestFixtures fixtures;

    @BeforeEach
    void setUp() {
        fixtures = new CommerceTestFixtures(
                jdbc, mapper, catalogLookup, promotionRepository, testSecuritySupport, txManager);
    }

    @AfterEach
    void tearDown() {
        fixtures.cleanup();
    }

    @Test
    void legacyPriceQuoteAndPricePreviewReturn404() throws Exception {
        var learner = fixtures.createLearner();
        mockMvc.perform(post("/api/v1/me/price-quote")
                        .with(fixtures.asLearner(learner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("code", "HSA-01"))))
                .andExpect(status().isNotFound());

        var admin = new SimulatedPrincipal(
                UUID.randomUUID(), "admin.tc", "MASTER", true, List.of(Permissions.PROMOTION_VIEW));
        mockMvc.perform(post("/api/v1/admin/promotions/price-preview")
                        .with(testSecuritySupport.apply(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "examId", UUID.randomUUID(),
                                "promotionId", UUID.randomUUID()))))
                .andExpect(status().isNotFound());
    }
}
