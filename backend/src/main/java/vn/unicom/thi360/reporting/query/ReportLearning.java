package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.GeneralSecurityException;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence.Origin;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence.Scale;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;

/** Only the cohort owner chooses members. Public summaries contain counts, never evidence IDs. */
@Component
final class ReportLearning {
    private final ObjectProvider<LearningCohortSelector> cohorts;
    ReportLearning(ObjectProvider<LearningCohortSelector> cohorts) { this.cohorts=cohorts; }

    private static Map<String,LearningCohortSelector.Measure> keys(MetricGroup group) {
        return switch (group) {
            case COMMERCE -> Map.of("issuedGrants",LearningCohortSelector.Measure.ISSUED_GRANTS,
                    "usedAttempts",LearningCohortSelector.Measure.USED_ATTEMPTS);
            case EXAM_LEARNING -> Map.of("started",LearningCohortSelector.Measure.STARTED,
                    "completed",LearningCohortSelector.Measure.COMPLETED,"technicalFailure",LearningCohortSelector.Measure.TECHNICAL_FAILURE,
                    "awaitingGrade",LearningCohortSelector.Measure.AWAITING_GRADE,"scoreDistribution",LearningCohortSelector.Measure.SCORE_DISTRIBUTION,
                    "knowledgeRate",LearningCohortSelector.Measure.KNOWLEDGE_RATE);
            default -> Map.of();
        };
    }

    private static Filter filter(ReportFilter f,LearningCohortSelector.Measure key) {
        var d=f.dimensions();
        return new Filter(key,Dataset.OFFICIAL,f.start(),f.until(),d==null?null:d.examId(),
                d==null?null:d.productVersionId(),d==null?null:d.form(),d==null?null:d.subjectId(),d==null?null:d.status());
    }

    void capture(UUID snapshot,Session owner,ReportFilter f,Map<String,ReportSnapshotReader.Measure> totals,Map<String,Receipt> receipts) {
        var keys=keys(f.group());
        if (keys.isEmpty()) return;
        var service=cohorts.getIfAvailable();
        for (var e:keys.entrySet()) {
            var key=e.getKey();
            if (f.platform()!=null || f.product()!=null || f.voucherId()!=null) {
                put(totals,key,new ReportSnapshotReader.Measure(Availability.NOT_APPLICABLE,null,"UNSUPPORTED_SELLING_DIMENSION"),null);
                continue;
            }
            var selection=filter(f,e.getValue());
            var pinned=service==null ? Optional.<Receipt>empty() : service.pin(selection);
            if (pinned.isEmpty()) {
                put(totals,key,new ReportSnapshotReader.Measure(Availability.SOURCE_UNAVAILABLE,null,"NO_VERIFIED_COHORT"),null);
                continue;
            }
            var receipt=pinned.get();
            if (!owner.equals(receipt.binding().owner()) || !selection.equals(receipt.binding().filter())) throw new ForbiddenException();
            var reading=service.read(selection,receipt);
            var measure=project(reading,e.getValue(),snapshot,receipt);
            put(totals,key,measure,reading.issuance());
            if (discloses(measure)) receipts.put(key,receipt);
        }
    }

    private static void put(Map<String,ReportSnapshotReader.Measure> totals,String key,
                            ReportSnapshotReader.Measure measure,Issuance issuance) {
        totals.put(key,measure);
        if (!key.equals("issuedGrants")) return;
        if (discloses(measure) && issuance==null) throw new ReportSnapshotExpiredException();
        var origins=Map.of("purchaseGrants",Origin.PURCHASE,
                "classGrants",Origin.CLASS,
                "compensationGrants",Origin.COMPENSATION);
        origins.forEach((k,v) -> totals.put(k,issuance==null ? measure : issuedCount(issuance.byOrigin().getOrDefault(v,0L))));
        totals.put("allowedAttempts",issuance==null ? measure : issuedCount(issuance.allowedAttempts()));
    }
    private static ReportSnapshotReader.Measure issuedCount(long n) {
        return new ReportSnapshotReader.Measure(n==0 ? Availability.CONFIRMED_ZERO : Availability.DATA,n,"AT_OFFICIAL_COHORT");
    }

    void verify(Session owner,Summary saved,String raw,ObjectMapper json,boolean forExport) {
        var keys=keys(saved.filter().group());
        if (keys.isEmpty()) return;
        Map<String,Receipt> receipts;
        try {
            receipts=raw==null?Map.of():json.readValue(raw,new TypeReference<Map<String,Receipt>>(){});
        } catch (JsonProcessingException invalid) { throw new ReportSnapshotExpiredException(); }
        if (receipts==null || !keys.keySet().containsAll(receipts.keySet())) throw new ReportSnapshotExpiredException();
        for (var e:keys.entrySet()) {
            var original=saved.totals().get(e.getKey());
            var receipt=receipts.get(e.getKey());
            if (!discloses(original) && receipt==null) continue; // Never pin or upgrade an old result.
            if (forExport) throw new ForbiddenException(); // Foreground receipt is not a worker authorization.
            if (receipt==null || receipt.binding()==null) throw new ReportSnapshotExpiredException();
            var selection=filter(saved.filter(),e.getValue());
            if (!owner.equals(receipt.binding().owner()) || receipt.binding().scopeVersion()!=saved.scopeVersion()) throw new ForbiddenException();
            if (!selection.equals(receipt.binding().filter())) throw new ReportSnapshotExpiredException();
            var service=cohorts.getIfAvailable();
            if (service==null) throw new ReportSnapshotExpiredException();
            var reading=service.read(selection,receipt);
            var replayed=project(reading,e.getValue(),saved.snapshotId(),receipt);
            if (!Objects.equals(original,replayed)) throw new ReportSnapshotExpiredException();
            if ("issuedGrants".equals(e.getKey()) && saved.totals().containsKey("allowedAttempts")) {
                var checked=new HashMap<String,ReportSnapshotReader.Measure>();
                put(checked,e.getKey(),replayed,reading.issuance());
                if (!saved.totals().entrySet().containsAll(checked.entrySet())) throw new ReportSnapshotExpiredException();
            }
        }
    }

    private static boolean discloses(ReportSnapshotReader.Measure m) {
        return m!=null && (m.availability()==Availability.DATA || m.availability()==Availability.CONFIRMED_ZERO || m.value()!=null || m.distribution()!=null || m.observed()!=null);
    }

    private static BigDecimal decimal(BigDecimal n) {
        return new BigDecimal(n.stripTrailingZeros().toPlainString());
    }

    private static List<?> descriptor(Scale s) { return List.of(s.method(),decimal(s.rawMax()),decimal(s.scaleMax())); }

    // Only the opaque MAC crosses the DTO boundary. Bind it to this report and verified private exam receipt.
    private static final ObjectMapper SCALE_ENCODING=new ObjectMapper();
    private static String scaleRef(UUID snapshot,Receipt receipt,Scale s) {
        if (receipt.exam()==null || receipt.exam().digest()==null) throw new ReportSnapshotExpiredException();
        try {
            var segments=new ArrayList<String>();
            for (var seg:s.issuedSegments()) segments.add(SCALE_ENCODING.writeValueAsString(
                    Arrays.asList(seg.part(),seg.section(),seg.subject())));
            Collections.sort(segments);
            var identity=Arrays.asList("report-score-scale-v1",snapshot,s.exam(),s.examVersion(),s.form(),s.scope(),
                    s.part(),s.subject(),segments,s.method(),s.rawMax().toString(),s.scaleMax().toString());
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(HexFormat.of().parseHex(receipt.exam().digest()),"HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(SCALE_ENCODING.writeValueAsBytes(identity)));
        } catch (GeneralSecurityException | JsonProcessingException | IllegalArgumentException invalid) {
            throw new ReportSnapshotExpiredException();
        }
    }

    static ReportSnapshotReader.Measure project(Reading r,LearningCohortSelector.Measure key,UUID snapshot,Receipt receipt) {
        if (r==null) throw new ReportSnapshotExpiredException();
        var reason=r.reason()==Reason.NONE ? "AT_OFFICIAL_COHORT" : r.reason().name();
        if (r.reason()==Reason.DENIED) throw new ForbiddenException();
        var state=switch(r.state()) {
            case DATA -> Availability.DATA; case CONFIRMED_ZERO -> Availability.CONFIRMED_ZERO; case UNAVAILABLE -> Availability.SOURCE_UNAVAILABLE;
        };
        var sample=r.observed();
        ObservedSample observed=null;
        if (sample!=null && (state!=Availability.SOURCE_UNAVAILABLE || r.reason()==Reason.NO_PUBLISHED_RULE)) {
            var outcomes=new TreeMap<String,Long>();
            sample.outcomes().forEach((k,v)->outcomes.put(k.name(),v));
            observed=new ObservedSample(sample.questions(),sample.attempts(),sample.ungraded(),Map.copyOf(outcomes));
        }
        List<ScoreBand> bands=null;
        if (state!=Availability.SOURCE_UNAVAILABLE && key==LearningCohortSelector.Measure.SCORE_DISTRIBUTION) {
            var byScale=new HashMap<Scale,List<ReportSnapshotReader.ScoreBucket>>();
            for (var bucket:r.distribution()) byScale.computeIfAbsent(bucket.scale(),s->new ArrayList<>())
                    .add(new ReportSnapshotReader.ScoreBucket(decimal(bucket.display()),bucket.attempts()));
            var duplicates=new HashMap<List<?>,Integer>();
            for (var scale:byScale.keySet()) duplicates.merge(descriptor(scale),1,Integer::sum);
            bands=byScale.entrySet().stream().map(e->new ScoreBand(e.getKey().method(),decimal(e.getKey().rawMax()),decimal(e.getKey().scaleMax()),
                    duplicates.get(descriptor(e.getKey()))>1 ? scaleRef(snapshot,receipt,e.getKey()) : null,
                    e.getValue().stream().sorted(Comparator.comparing(ReportSnapshotReader.ScoreBucket::display)).toList()))
                    .sorted(Comparator.comparing(ScoreBand::method).thenComparing(ScoreBand::rawMax)
                            .thenComparing(ScoreBand::scaleMax).thenComparing(ScoreBand::scaleRef,Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
        }
        return new ReportSnapshotReader.Measure(state,state==Availability.SOURCE_UNAVAILABLE?null:r.count(),reason,bands,observed);
    }
}
