package vn.unicom.thi360.reporting.metric;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.unicom.thi360.attempt.metricfeed.spi.AttemptLifecycleEvidence;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource.Outcome;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.metric.LearningCohortAuthority.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;

/** Foreground only. Trusted receipts belong in the server's saved report. No paging or truncation. */
@Service
@Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW,isolation=Isolation.REPEATABLE_READ)
public class LearningCohortSelector {
    public enum Measure { ISSUED_GRANTS, USED_ATTEMPTS, STARTED, COMPLETED, TECHNICAL_FAILURE, AWAITING_GRADE, SCORE_DISTRIBUTION, KNOWLEDGE_RATE }
    public record Filter(Measure measure,Dataset dataset,Instant from,Instant until,UUID examId,UUID productVersionId,
                         String form,UUID subjectId,String status) {}
    public record Binding(Session owner,long scopeVersion,Filter filter,Instant asOf) {}
    public record SourceRef(String revision,String digest) {}
    public record Receipt(int format,Binding binding,SourceRef exam,SourceRef money) {}
    public enum State { DATA, CONFIRMED_ZERO, UNAVAILABLE }
    public enum Reason { NONE, DENIED, SOURCE_UNAVAILABLE, LOST_CUT, UNSUPPORTED_FILTER, NO_PUBLISHED_RULE }
    public record ScoreBucket(OfficialGradeEvidence.Scale scale,BigDecimal display,long attempts) {}
    public record Sample(long questions,long attempts,long ungraded,Map<Outcome,Long> outcomes) {}
    public record Issuance(long allowedAttempts,Map<GrantUsageEvidence.Origin,Long> byOrigin) {
        public Issuance { byOrigin=Map.copyOf(byOrigin); }
    }
    public record Reading(State state,Long count,List<ScoreBucket> distribution,Sample observed,Reason reason,Issuance issuance) {
        public Reading(State state,Long count,List<ScoreBucket> distribution,Sample observed,Reason reason) {
            this(state,count,distribution,observed,reason,null);
        }
    }
    private record Page(Manifest doc,SourceRef ref) {}
    private record Checked(Receipt receipt,Reading reading) {}
    private static final int MAX=500;
    private static final Set<String> FORMS = Set.of("FULL", "SECTION", "SUBJECT", "TOPIC");
    private static final String STATUS_PATTERN = "[A-Z][A-Z0-9_]{0,39}";
    private final OperationsAccess access;
    private final Optional<LearningCohortAuthority> authorities;
    private final AttemptLifecycleEvidence attempts;
    private final GrantUsageEvidence grants;
    private final OfficialGradeEvidence grades;
    private final Clock clock;
    private final ObjectMapper json;

    public LearningCohortSelector(OperationsAccess access, Optional<LearningCohortAuthority> authorities,
            AttemptLifecycleEvidence attempts, GrantUsageEvidence grants, OfficialGradeEvidence grades, Clock clock,
            ObjectMapper json) {
        this.access = access;
        this.authorities = authorities;
        this.attempts = attempts;
        this.grants = grants;
        this.grades = grades;
        this.clock = clock;
        this.json = json.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    public Optional<Receipt> pin(Filter filter) {
        return Optional.ofNullable(check(filter, null).receipt());
    }

    public Reading read(Filter filter, Receipt original) {
        if (original == null) return refused(Reason.SOURCE_UNAVAILABLE);
        return check(filter, original).reading();
    }

    private Checked check(Filter f, Receipt saved) {
        if (!supported(f)) return deny(Reason.UNSUPPORTED_FILTER);
        boolean moneyOnly = moneyOnly(f.measure());
        var group = moneyOnly ? MetricGroup.COMMERCE : MetricGroup.EXAM_LEARNING;
        try {
            var owner = access.currentSession();
            long version = access.scopeVersion(owner);
            if (!access.reportGroups(owner).contains(group)) return deny(Reason.DENIED);
            if (saved != null && !savedFor(saved, f, owner, version, moneyOnly)) return deny(Reason.DENIED);
            var b = saved == null ? new Binding(owner, version, f, clock.instant()) : saved.binding();
            if (b.asOf() == null || b.asOf().isBefore(f.until()) || authorities.isEmpty()) {
                return deny(Reason.SOURCE_UNAVAILABLE);
            }
            var exam = moneyOnly ? null : page(b, Owner.EXAM, saved == null ? null : saved.exam(), null);
            var money = page(b, Owner.MONEY, saved == null ? null : saved.money(), moneyOnly ? null : exam.ref());
            var value = compute(f, b.asOf(), exam, money);
            if (!stillAuthorized(owner, group, version)) return deny(Reason.DENIED);
            return new Checked(new Receipt(1, b, moneyOnly ? null : exam.ref(), money.ref()), value);
        } catch (ForbiddenException | UnauthenticatedException denied) {
            return deny(Reason.DENIED);
        } catch (InvalidEvidence | IOException | GeneralSecurityException | DataAccessException
                | IllegalStateException failure) {
            return deny(saved == null ? Reason.SOURCE_UNAVAILABLE : Reason.LOST_CUT);
        }
    }

    private static boolean moneyOnly(Measure measure) {
        return measure == Measure.ISSUED_GRANTS || measure == Measure.USED_ATTEMPTS;
    }

    private static boolean supported(Filter f) {
        return f != null && f.measure() != null && f.dataset() == Dataset.OFFICIAL
                && f.from() != null && f.until() != null && f.from().isBefore(f.until())
                && (f.form() == null || FORMS.contains(f.form()))
                && (f.status() == null || f.status().matches(STATUS_PATTERN));
    }

    /** A saved receipt replays only for the same owner, scope version, filter and source shape. */
    private static boolean savedFor(Receipt saved, Filter f, Session owner, long version, boolean moneyOnly) {
        return saved.format() == 1 && saved.binding() != null && saved.money() != null
                && (saved.exam() == null) == moneyOnly
                && f.equals(saved.binding().filter())
                && owner.equals(saved.binding().owner())
                && version == saved.binding().scopeVersion();
    }

    private boolean stillAuthorized(Session owner, MetricGroup group, long version) {
        return access.currentSession().equals(owner) && access.reportGroups(owner).contains(group)
                && access.scopeVersion(owner) == version;
    }

    private Page page(Binding b, Owner owner, SourceRef original, SourceRef parent)
            throws IOException, GeneralSecurityException {
        var provider = authorities.orElseThrow();
        var envelope = provider.authorized(b, owner, original, parent).orElseThrow(InvalidEvidence::new);
        valid(wellFormed(envelope));
        byte[] bytes = envelope.json().clone();
        var verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(provider.trustedKey(owner, envelope.keyId()).orElseThrow(InvalidEvidence::new));
        verifier.update(bytes);
        valid(verifier.verify(envelope.signature()));
        var m = json.readValue(bytes, Manifest.class);
        valid(covers(m, b, owner, parent));
        valid(sized(m, b, owner));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        var ref = new SourceRef(m.revision(), digest);
        valid(original == null || original.equals(ref));
        return new Page(m, ref);
    }

    private static boolean wellFormed(Envelope envelope) {
        return envelope.keyId() != null && envelope.json() != null && envelope.json().length <= 512 * 1024
                && envelope.signature() != null && envelope.signature().length == 64;
    }

    /** The signed manifest is complete for this binding and covers the whole requested window. */
    private static boolean covers(Manifest m, Binding b, Owner owner, SourceRef parent) {
        return m != null && m.format() == 1 && owner == m.owner() && b.equals(m.binding())
                && Objects.equals(parent, m.parent()) && m.complete()
                && m.revision() != null && !m.revision().isBlank()
                && m.coveredFrom() != null && !m.coveredFrom().isAfter(b.filter().from())
                && m.coveredUntil() != null && !m.coveredUntil().isBefore(b.filter().until())
                && !m.coveredUntil().isAfter(b.asOf());
    }

    private static boolean sized(Manifest m, Binding b, Owner owner) {
        if (m.members() == null || m.grants() == null || m.uses() == null) return false;
        if (m.total() < 0 || m.total() > MAX || m.members().size() > MAX || m.grants().size() > MAX
                || m.uses().size() > MAX) return false;
        if (owner == Owner.EXAM) {
            return m.grants().isEmpty() && m.uses().isEmpty() && m.total() == m.members().size();
        }
        int expected = b.filter().measure() == Measure.USED_ATTEMPTS ? m.uses().size() : m.grants().size();
        return m.members().isEmpty() && m.total() == expected;
    }

    private Reading compute(Filter f, Instant at, Page exam, Page money) {
        var items = new HashMap<UUID, Member>();
        var originals = new HashSet<UUID>();
        if (exam != null) {
            boolean graded = f.measure() == Measure.SCORE_DISTRIBUTION || f.measure() == Measure.KNOWLEDGE_RATE;
            for (var m : exam.doc().members()) {
                valid(m != null && m.attemptId() != null && m.grantId() != null && m.eventId() != null
                        && inside(f, m.effectiveAt()) && items.putIfAbsent(m.attemptId(), m) == null);
                valid(graded == (m.decisionId() != null));
                originals.add(m.grantId());
            }
        }
        boolean usedPeriod = f.measure() == Measure.USED_ATTEMPTS;
        var grantIds = new HashSet<UUID>();
        long allowedAttempts = 0;
        var byOrigin = new EnumMap<GrantUsageEvidence.Origin, Long>(GrantUsageEvidence.Origin.class);
        for (var g : money.doc().grants()) {
            valid(g != null && g.id() != null && grantIds.add(g.id()) && listedGrant(f, at, g));
            var actual = grants.grant(g.id()).orElseThrow(InvalidEvidence::new);
            valid(sameGrant(g, actual));
            if (exam == null && !usedPeriod) {
                valid(inside(f, g.issuedAt()) && actual.allowedAttempts() >= 0);
                allowedAttempts += actual.allowedAttempts();
                byOrigin.merge(actual.origin(), 1L, Long::sum);
            }
        }
        var uses = new HashMap<UUID, Use>();
        var usedGrants = new HashSet<UUID>();
        for (var u : money.doc().uses()) {
            valid(u != null && u.attemptId() != null && u.grantId() != null
                    && usedBy(f, u, usedPeriod, grantIds, items)
                    && u.id() != null && u.usedAt() != null && !u.usedAt().isAfter(at)
                    && uses.putIfAbsent(u.attemptId(), u) == null);
            usedGrants.add(u.grantId());
            var actual = grants.usedByAttempt(u.attemptId()).orElseThrow(InvalidEvidence::new);
            valid(sameUse(u, actual));
        }
        if (usedPeriod) {
            valid(usedGrants.equals(grantIds));
            return count(uses.size());
        }
        if (exam == null) {
            var state = grantIds.isEmpty() ? State.CONFIRMED_ZERO : State.DATA;
            return new Reading(state, (long) grantIds.size(), List.of(), null, Reason.NONE,
                    new Issuance(allowedAttempts, byOrigin));
        }
        valid(grantIds.equals(originals));
        return members(f, at, exam, uses, items.size());
    }

    private static boolean listedGrant(Filter f, Instant at, Grant g) {
        return g.origin() != null && g.originId() != null && g.examId() != null
                && g.issuedAt() != null && !g.issuedAt().isAfter(at)
                && (f.examId() == null || f.examId().equals(g.examId()));
    }

    private static boolean sameGrant(Grant listed, GrantUsageEvidence.Grant actual) {
        return listed.id().equals(actual.grantId()) && listed.examId().equals(actual.examId())
                && listed.examVersion() == actual.examVersion() && listed.origin() == actual.origin()
                && listed.originId().equals(actual.originId()) && listed.issuedAt().equals(actual.grantedAt());
    }

    /** A period use belongs to a listed grant; an exam use belongs to the member's own grant. */
    private static boolean usedBy(Filter f, Use u, boolean usedPeriod, Set<UUID> grantIds, Map<UUID, Member> items) {
        if (usedPeriod) return grantIds.contains(u.grantId()) && inside(f, u.usedAt());
        return items.containsKey(u.attemptId()) && items.get(u.attemptId()).grantId().equals(u.grantId());
    }

    private static boolean sameUse(Use listed, GrantUsageEvidence.Used actual) {
        return listed.id().equals(actual.usageId()) && listed.attemptId().equals(actual.attemptId())
                && listed.grantId().equals(actual.grantId()) && listed.version() == actual.version()
                && listed.usedAt().equals(actual.usedAt());
    }

    private Reading members(Filter f, Instant at, Page exam, Map<UUID, Use> uses, int memberCount) {
        var buckets = new LinkedHashMap<OfficialGradeEvidence.Scale, Map<BigDecimal, Long>>();
        var outcomes = new EnumMap<Outcome, Long>(Outcome.class);
        long questions = 0;
        long ungraded = 0;
        long sampledAttempts = 0;
        for (var m : exam.doc().members()) {
            var activity = attempts.observed(m.attemptId(), f.from(), f.until()).orElseThrow(InvalidEvidence::new);
            valid(m.grantId().equals(activity.grantId()) && m.attemptId().equals(activity.attemptId()));
            switch (f.measure()) {
                case STARTED -> valid(m.eligibility() == Eligibility.OFFICIAL_ISSUED
                        && m.effectiveAt().equals(activity.openedAt()));
                case COMPLETED, AWAITING_GRADE -> valid(witnessedClose(f, m, activity)
                        && uses.containsKey(m.attemptId()));
                case TECHNICAL_FAILURE -> valid(m.eligibility() == Eligibility.OBSERVED_FAILURE
                        && observedFailure(m, activity));
                case SCORE_DISTRIBUTION, KNOWLEDGE_RATE -> {
                    valid(m.eligibility() == Eligibility.ELIGIBLE_DECISION && uses.containsKey(m.attemptId()));
                    var grade = grades.read(m.attemptId(), Optional.of(m.decisionId()), at, Dataset.OFFICIAL)
                            .orElseThrow(InvalidEvidence::new);
                    valid(m.decisionId().equals(grade.revisionId()) && m.effectiveAt().equals(grade.effectiveAt())
                            && grade.reportedScale().isPresent() && grade.display() != null);
                    var scale = grade.reportedScale().get();
                    // A whole-attempt grade cannot supply a subject subtotal on a mixed-subject exam.
                    valid((f.subjectId() == null || f.subjectId().equals(scale.subject()))
                            && (f.examId() == null || f.examId().equals(scale.exam())));
                    buckets.computeIfAbsent(scale, k -> new TreeMap<>())
                            .merge(grade.display().stripTrailingZeros(), 1L, Long::sum);
                    if (!grade.questions().isEmpty()) sampledAttempts++;
                    for (var question : grade.questions().values()) {
                        questions++;
                        if (question.outcome().isPresent()) outcomes.merge(question.outcome().get(), 1L, Long::sum);
                        else ungraded++;
                    }
                }
                default -> throw new InvalidEvidence();
            }
        }
        if (f.measure() == Measure.KNOWLEDGE_RATE) {
            var sample = new Sample(questions, sampledAttempts, ungraded, Map.copyOf(outcomes));
            return new Reading(State.UNAVAILABLE, null, List.of(), sample, Reason.NO_PUBLISHED_RULE);
        }
        if (f.measure() == Measure.SCORE_DISTRIBUTION) {
            var output = new ArrayList<ScoreBucket>();
            buckets.forEach((scale, scores) -> scores.forEach((score, n) -> output.add(new ScoreBucket(scale, score, n))));
            var state = output.isEmpty() ? State.CONFIRMED_ZERO : State.DATA;
            return new Reading(state, null, List.copyOf(output), null, Reason.NONE);
        }
        return count(memberCount);
    }

    private static boolean witnessedClose(Filter f, Member m, AttemptLifecycleEvidence.Activity activity) {
        var eligibility = f.measure() == Measure.COMPLETED ? Eligibility.VALID_SUBMISSION : Eligibility.AWAITING_DECISION;
        return m.eligibility() == eligibility && activity.openedAt() != null && activity.closeWitness()
                && m.effectiveAt().equals(activity.finishedAt())
                && ("SUBMITTED".equals(activity.endReason()) || "TIME_UP".equals(activity.endReason()));
    }

    private static boolean observedFailure(Member m, AttemptLifecycleEvidence.Activity activity) {
        return activity.saveFailure() || activity.gradingFailure() || activity.generationFailure()
                || ("FAULT_CLOSED".equals(activity.endReason()) && m.effectiveAt().equals(activity.finishedAt()));
    }

    private static Reading count(long n) {
        return new Reading(n == 0 ? State.CONFIRMED_ZERO : State.DATA, n, List.of(), null, Reason.NONE);
    }

    private static boolean inside(Filter f, Instant t) {
        return t != null && !t.isBefore(f.from()) && t.isBefore(f.until());
    }

    private static Reading refused(Reason r) {
        return new Reading(State.UNAVAILABLE, null, List.of(), null, r);
    }

    private static Checked deny(Reason r) {
        return new Checked(null, refused(r));
    }

    private static void valid(boolean ok) {
        if (!ok) throw new InvalidEvidence();
    }

    private static final class InvalidEvidence extends RuntimeException {}
}
