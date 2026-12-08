package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Channel;

class CashOrderOriginIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper json;
    @Autowired private CatalogLookup catalog;
    @Autowired private PromotionRepository promotions;
    @Autowired private CashLedgerImporter importer;
    @Autowired private CashLedger ledger;
    @Autowired private CashOrderRelations relations;

    @Test
    void mobileReplayOfWebCreationKeepsItsOriginalChannelAtBothCuts() throws Exception {
        var fixtures = new CommerceTestFixtures(db, json, catalog, promotions, testSecuritySupport);
        try {
            var exam = fixtures.insertOnSaleProduct("HSA", 120000, 2);
            var buyer = fixtures.createLearner();
            var key = UUID.randomUUID();
            var req = request(exam.code(), exam.versionNo(), buyer.id());
            var web = create(fixtures.asLearner(buyer), key, req);
            fixtures.trackOrderId(web);
            importer.reconcile();
            var before = ledger.pin();
            var original = relations.at(before, Set.of(web));
            assertEquals(Channel.WEB, original.present().get(web).order().channel());

            assertEquals(web, create(fixtures.asMobileLearner(buyer), key, req));
            var second = fixtures.createLearner();
            var mobile = create(fixtures.asMobileLearner(second), UUID.randomUUID(),
                    request(exam.code(), exam.versionNo(), second.id()));
            fixtures.trackOrderId(mobile);
            importer.reconcile();
            var current = relations.at(ledger.pin(), Set.of(web, mobile));
            assertEquals(original.present().get(web), current.present().get(web));
            assertEquals(Channel.APP, current.present().get(mobile).order().channel());
            assertEquals(original, relations.at(before, Set.of(web)));
            assertEquals(Set.of(mobile), relations.at(before, Set.of(mobile)).missingOrderHistory());
        } finally {
            fixtures.cleanup();
        }
    }

    private byte[] request(String code, int version, UUID buyer) throws Exception {
        return json.writeValueAsBytes(Map.of("code", code, "expectedVersionNo", version,
                "expectedAccountId", buyer, "expectedAmountDue", 120000));
    }

    private UUID create(RequestPostProcessor caller, UUID key, byte[] request) throws Exception {
        var response = mockMvc.perform(post("/api/v1/me/orders").with(caller)
                        .header("Idempotency-Key", key.toString()).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).required("order").required("id").asText());
    }
}
