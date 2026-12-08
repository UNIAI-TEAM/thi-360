package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

import vn.unicom.thi360.identity.spi.UserDeleted;
import vn.unicom.thi360.support.evidence.EvidenceRetention;

import java.sql.Timestamp;
import java.time.*;
import java.util.UUID;

class EvidenceRetentionIT extends EvidenceHttpFixture {
    @Autowired EvidenceRetention cleanup;
    @Autowired ApplicationEventPublisher events;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean Clock clock;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"ORPHAN", "OPEN", "EARLY_CLOSE", "LATE_CLOSE"})
    void sweepRemovesOnlyAtOriginalDeadline(String kind) throws Exception {
        var session = login(false, ANDROID);
        String intent = key();
        UUID fileId = accepted(upload(session, ANDROID, intent, key(), "image/png", PNG));
        boolean orphan = kind.equals("ORPHAN");
        UUID ticket = orphan ? null : bind(session, ANDROID, intent, "deadline fixture", fileId);
        Instant due = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Instant received =
                due.minus(Duration.ofDays(orphan ? 1 : (kind.equals("EARLY_CLOSE") ? 179 : 90)));
        jdbc.update(
                "UPDATE support.evidence SET received_at=? WHERE id=?",
                Timestamp.from(received),
                fileId);
        if (!orphan) {
            jdbc.update(
                    "UPDATE support.message SET received_at=? WHERE ticket_id=?",
                    Timestamp.from(received),
                    ticket);
            jdbc.update(
                    "UPDATE support.ticket SET received_at=? WHERE id=?",
                    Timestamp.from(received),
                    ticket);
            if (kind.endsWith("CLOSE")) {
                Instant close =
                        received.plus(Duration.ofDays(kind.equals("EARLY_CLOSE") ? 89 : 91));
                jdbc.update(
                        "UPDATE support.ticket SET closed_at=?,state='RESOLVED' WHERE id=?",
                        Timestamp.from(close),
                        ticket);
            }
        }
        org.mockito.Mockito.doReturn(due.minusNanos(1000)).when(clock).instant();
        cleanup.sweep();
        assertThat(exists(fileId)).isTrue();
        if (!orphan) {
            mockMvc.perform(session.authorize(get(file(fileId)))).andExpect(status().isOk());
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT body FROM support.message WHERE ticket_id=?",
                                    String.class,
                                    ticket))
                    .isEqualTo("deadline fixture");
        }
        org.mockito.Mockito.doReturn(due).when(clock).instant();
        cleanup.sweep();
        assertThat(exists(fileId)).isFalse();
        if (!orphan) {
            mockMvc.perform(session.authorize(get(file(fileId)))).andExpect(status().isNotFound());
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT body FROM support.message WHERE ticket_id=?",
                                    String.class,
                                    ticket))
                    .isNull();
        }
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean(
            name = "supportEvidenceStore")
    vn.unicom.thi360.shared.storage.ObjectStorage storage;

    @Test
    void failedPhysicalDeletionLeavesDurableReferenceAndNextSweepErasesBytes() throws Exception {
        var s = login(false, ANDROID);
        String intent = key();
        UUID id = accepted(upload(s, ANDROID, intent, key(), "image/png", PNG));
        bind(s, ANDROID, intent, "retry fixture", id);
        jdbc.update(
                "UPDATE support.evidence SET received_at=received_at-interval '91 days' WHERE id=?",
                id);
        String objectKey = "support/" + id;
        org.mockito.Mockito.doThrow(new IllegalStateException("fixture store unavailable"))
                .doCallRealMethod()
                .when(storage)
                .delete(objectKey);
        org.assertj.core.api.Assertions.assertThatThrownBy(cleanup::sweep)
                .hasMessageContaining("fixture store unavailable");
        assertThat(exists(id)).isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.evidence_erasure WHERE file_id=?",
                                Long.class,
                                id))
                .isOne();
        mockMvc.perform(s.authorize(get(file(id)))).andExpect(status().isNotFound());
        cleanup.sweep();
        assertThat(exists(id)).isFalse();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.evidence_erasure WHERE file_id=?",
                                Long.class,
                                id))
                .isZero();
    }

    @Test
    void originalDeadlinesDoNotRestartAtLateClosure() {
        Instant received = Instant.parse("2026-01-01T12:00:00Z");
        for (int days : new int[] {89, 90, 91}) {
            var closed = received.plus(Duration.ofDays(days));
            var expected =
                    days == 89
                            ? closed.plus(Duration.ofDays(90))
                            : received.plus(Duration.ofDays(90));
            var due =
                    jdbc.queryForObject(
                            "SELECT support.evidence_due(?,?,true)",
                            Timestamp.class,
                            Timestamp.from(received),
                            Timestamp.from(closed));
            assertThat(due.toInstant()).isEqualTo(expected);
        }
        assertThat(
                        jdbc.queryForObject(
                                        "SELECT support.evidence_due(?,NULL,false)",
                                        Timestamp.class,
                                        Timestamp.from(received))
                                .toInstant())
                .isEqualTo(received.plus(Duration.ofHours(24)));
    }

    @Test
    void expiredOrphanAndDeletedOwnerLeaveNoReadableContentOrStorageObject() throws Exception {
        var s = login(false, ANDROID);
        UUID orphan = accepted(upload(s, ANDROID, key(), key(), "image/png", PNG));
        String intent = key();
        UUID id = accepted(upload(s, ANDROID, intent, key(), "image/png", PNG));
        UUID ticket = bind(s, ANDROID, intent, "synthetic-description", id);
        cleanup.sweep();
        assertThat(exists(orphan)).isTrue();
        jdbc.update(
                "UPDATE support.evidence SET received_at=received_at-interval '24 hours' WHERE"
                        + " id=?",
                orphan);
        cleanup.sweep();
        assertThat(exists(orphan)).isFalse();
        assertThat(exists(id)).isTrue();
        jdbc.update(
                "UPDATE identity.user_account SET deleted_at=now() WHERE id=?", account.getId());
        mockMvc.perform(s.authorize(get(file(id)))).andExpect(status().is4xxClientError());
        var event =
                new UserDeleted(
                        account.getId(), account.getUsername(), Instant.now(), account.getId());
        events.publishEvent(event);
        events.publishEvent(event);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT state FROM support.ticket WHERE id=?",
                                String.class,
                                ticket))
                .isEqualTo("RESOLVED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT body FROM support.message WHERE ticket_id=?",
                                String.class,
                                ticket))
                .isNull();
        cleanup.sweep();
        assertThat(exists(id)).isFalse();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM support.evidence_erasure WHERE file_id=?",
                                Long.class,
                                id))
                .isZero();
    }
}
