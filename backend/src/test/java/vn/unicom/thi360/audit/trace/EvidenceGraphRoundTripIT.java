package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;

import java.util.List;
import java.util.Map;
import java.util.UUID;

class EvidenceGraphRoundTripIT extends TraceGraphHttpFixture {
    @Test
    void paymentOrderLinkCarriesTheCodeOfTheBoundOrder() throws Exception {
        var edge = chain(paymentEvent,"FORWARD","ORDER").required("edges").get(0);
        assertThat(edge.at("/to/id").asText()).isEqualTo(order.toString());
        assertThat(edge.path("destinationOrderCode").asText()).isEqualTo(code);
    }
    @Test
    void freeClassCompensationAndMissingHistoryRemainDistinct() throws Exception {
        UUID room = id(),
                assignment = id(),
                classGrant = id(),
                compGrant = id(),
                free = id(),
                legacy = id();
        jdbc.update(
                "INSERT INTO classroom.class_room(id,code,code_normalized,name) VALUES"
                    + " (?,?,?,'Trace')",
                room,
                room.toString(),
                room.toString());
        jdbc.update(
                """
INSERT INTO commerce.class_exam_assignment(id,class_id,exam_id,exam_version_no,exam_code,exam_name,
attempts_granted,assigned_by) VALUES (?,?,?,1,'T','T',1,?)
""",
                assignment,
                room,
                exam,
                viewer);
        jdbc.update(
                """
INSERT INTO commerce.entitlement_grant(id,entitlement_id,kind,exam_id,class_assignment_id,attempts,
exam_version_no,granted_at,granted_by) VALUES (?,?,'CLASS',?,?,1,1,now(),'SYSTEM')
""",
                classGrant,
                entitlement,
                exam,
                assignment);
        jdbc.update(
                """
INSERT INTO commerce.entitlement_grant(id,entitlement_id,kind,exam_id,compensation_attempt_id,attempts,
exam_version_no,granted_at,granted_by,reason) VALUES (?,?,'COMPENSATION',?,?,1,1,now(),'SYSTEM','fixture')
""",
                compGrant,
                entitlement,
                exam,
                attempt);
        UUID adjustment = id();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_event(id,attempt_id,type,at,data)
                VALUES (?,?,'COMPENSATED',now(),jsonb_build_object('grantId',CAST(? AS text)))
                """,
                adjustment,
                attempt,
                compGrant.toString());
        String freeCode = "FREE-" + free;
        UUID freePromo = id();
        jdbc.update("""
                INSERT INTO commerce.promotion(id,kind,name,discount_type,discount_value,
                    starts_at,ends_at,scope,status,created_at,updated_at)
                VALUES (?,'AUTO','Trace Free 100%','PERCENT',100,now()-interval '2 days',now()-interval '1 day',
                    'EXAM','STOPPED',now(),now())
                """, freePromo);
        jdbc.update("""
                INSERT INTO commerce.promotion_scope_item(id,promotion_id,exam_id)
                VALUES (?,?,?)
                """, id(), freePromo, exam);
        try {
            CommerceTestFixtures.insertMinimalFreeStubOrder(jdbc, free, viewer, exam, freeCode, freePromo);
            var freeEvent = event(AuditEvent.Operation.ORDER_PAID, free, id(), Map.of());
            var classEvent =
                    event(AuditEvent.Operation.GRANT_CREATED, classGrant, classGrant, Map.of());
            var compEvent = event(AuditEvent.Operation.GRANT_CREATED, compGrant, compGrant, Map.of());
            var oldEvent = event(AuditEvent.Operation.ATTEMPT_FAULT_MARKED, legacy, id(), Map.of());
            outbox.relayBatch(100);
            // These pre-link fixtures have current domain rows, but no FREE payment history,
            // CLASS_GRANT_CREATED receipt or ATTEMPT_COMPENSATED audit source.
            var missing = json.readTree("{\"state\":\"MISSING_SOURCE\"}");
            assertThat(chain(freeEvent, "FORWARD", "PAYMENT")).isEqualTo(missing);
            assertThat(chain(classEvent, "REVERSE", "ORDER")).isEqualTo(missing);
            assertThat(chain(classEvent, "REVERSE", "ASSIGNMENT")).isEqualTo(missing);
            assertThat(chain(compEvent, "REVERSE", "COMPENSATION")).isEqualTo(missing);
            assertThat(chain(oldEvent, "REVERSE", "GRANT"))
                    .isEqualTo(json.readTree("{\"state\":\"MISSING_SOURCE\"}"));
        } finally {
            CommerceTestFixtures.deleteStubOrder(jdbc, free);
            jdbc.update("DELETE FROM commerce.promotion WHERE id = ?", freePromo);
        }
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM commerce.promotion WHERE id = ?", Integer.class, freePromo))
                .isZero();
    }

    @Test
    void confirmedOptionalPartUsesOnlyTheIssuedItemAndItsFrozenMapids() throws Exception {
        var pending = json.readTree("{\"state\":\"NOT_YET\"}");
        assertThat(chain(attemptEvent, "FORWARD", "OPTIONAL_PART_SNAPSHOT")).isEqualTo(pending);
        assertThat(chain(attemptEvent, "REVERSE", "OPTIONAL_PART_SNAPSHOT")).isEqualTo(pending);
        UUID item = id(), question = id(), mapid = id();
        jdbc.update(
                "UPDATE attempt.attempt_part SET state='OPEN',choice_confirmed_at=now() WHERE id=?",
                part);
        jdbc.update(
                """
INSERT INTO attempt.attempt_item(id,attempt_id,part_id,section_id,block_id,ord,question_id,question_version_no,
  question_type,points_max,issued_mapid_ids) VALUES (?,?,?,'S','B',0,?,6,'SINGLE_CHOICE',1,ARRAY[CAST(? AS uuid)])
""",
                item,
                attempt,
                part,
                question,
                mapid);
        var confirmed = chain(attemptEvent, "FORWARD", "OPTIONAL_PART_SNAPSHOT");
        assertThat(chain(attemptEvent, "REVERSE", "OPTIONAL_PART_SNAPSHOT")).isEqualTo(confirmed);
        var leaf = chain(attemptEvent, "FORWARD", "QUESTION", step(confirmed));
        assertThat(leaf.required("targets").get(0).required("version").asLong()).isEqualTo(6);
        var knowledge = chain(attemptEvent, "FORWARD", "MAPID", step(confirmed), step(leaf));
        assertThat(knowledge.required("targets").get(0).required("id").asText())
                .isEqualTo(mapid.toString());
        revoke("QUESTION.VIEW");
        assertThat(chain(attemptEvent, "FORWARD", "MAPID", step(confirmed), step(leaf)))
                .isEqualTo(json.readTree("{\"state\":\"RESTRICTED\"}"));
    }

    @Test
    void witnessedPaymentReachesOnlyItsGrantAndReverseUsesTheDebitedGrant() throws Exception {
        var first = chain(paymentEvent, "FORWARD", "GRANT");
        assertThat(first.required("targets").get(0).required("id").asText())
                .isEqualTo(grant.toString());
        assertThat(first.required("edges").get(0).required("evidenceId").asText())
                .isEqualTo(grantEvent.toString());
        var used = chain(paymentEvent, "FORWARD", "ATTEMPT", step(first));
        assertThat(used.required("targets").get(0).required("id").asText())
                .isEqualTo(attempt.toString());
        var opened = chain(paymentEvent, "FORWARD", "EXAM_SNAPSHOT", step(first), step(used));
        assertThat(opened.required("targets").get(0).required("version").asLong()).isEqualTo(4);
        var granted = chain(paymentEvent, "FORWARD", "EXAM_SNAPSHOT", step(first));
        assertThat(granted.required("targets").get(0).required("version").asLong()).isEqualTo(3);
        assertThat(chain(attemptEvent, "FORWARD", "OPTIONAL_PART_SNAPSHOT"))
                .isEqualTo(json.readTree("{\"state\":\"NOT_YET\"}"));
        var reverse = chain(attemptEvent, "REVERSE", "GRANT");
        assertThat(reverse.required("edges").get(0).required("evidenceId").asText())
                .isEqualTo(debit.toString());
        var paid = chain(attemptEvent, "REVERSE", "PAYMENT", step(reverse));
        assertThat(paid.required("targets").get(0).required("id").asText())
                .isEqualTo(principal.toString());
        var purchase = chain(attemptEvent, "REVERSE", "ORDER", step(reverse));
        assertThat(purchase.required("targets").get(0).required("id").asText())
                .isEqualTo(order.toString());
        var req =
                request(PATH + "/" + attemptEvent + "/chain")
                        .param("direction", "REVERSE")
                        .param("requestedKind", "PAYMENT_ATTEMPT")
                        .param("via", step(reverse), step(purchase))
                        .param("size", "1");
        var page1 = read(req);
        var page2 = read(req.param("after", page1.required("nextAfter").asText()));
        assertThat(
                        List.of(
                                page1.required("targets").get(0).required("id").asText(),
                                page2.required("targets").get(0).required("id").asText()))
                .containsExactlyInAnyOrder(principal.toString(), excess.toString());
        assertThat(page2.has("nextAfter")).isFalse();
        var extra = chain(excessEvent, "FORWARD", "GRANT");
        assertThat(extra.has("targets")).isFalse();
        var matchingOrder = chain(excessEvent, "FORWARD", "ORDER");
        assertThat(chain(excessEvent, "FORWARD", "GRANT", step(matchingOrder)).has("targets"))
                .isFalse();
        var direct =
                read(
                        request(PATH)
                                .param("targetType", "PAYMENT")
                                .param("targetId", principal.toString()));
        assertThat(direct.required("totalItems").asLong()).isOne();
        assertThat(direct.required("items").get(0).required("id").asText())
                .isEqualTo(paymentEvent.toString());
    }
}
