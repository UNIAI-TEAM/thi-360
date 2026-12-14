package vn.unicom.thi360.exam.spi;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import vn.unicom.thi360.shared.storage.FocusPoint;

/**
 * Read gate to what is published (TM 3, EX-1): for the storefront (commerce), bundles and the attempt module. It
 * reads the frozen {@code exam_version} snapshot, never the working copy or a current template, so what it returns
 * does not move after publish. It never carries questions, answers, question sources or witness papers.
 */
public interface PublishedExamPort {

    /**
     * The serving state of an exam: the latest version that still serves a path (E24) with its listing, and the
     * serving paths of EVERY serving version, each with the version that serves it (BCA and Informatics can keep older
     * versions serving: one {@code ServingPath} per path, {@code versionNo} of the version that serves it) and its
     * totals, per-part totals and combinations taken from that version, so {@code loadVersion} is not needed for them.
     * {@code status} and the versions are read from one database snapshot. Empty for an exam that was never published.
     * A discontinued exam stays readable: {@code status} is {@code DISCONTINUED} and the last serving version is returned.
     */
    Optional<ServingExam> findServing(UUID examId);

    /** One version as it was published; empty when the exam has no such version. */
    Optional<PublishedVersion> loadVersion(UUID examId, int versionNo);

    /** Lookup key for batch version queries ({@code versionNo <= 0} falls back to the latest serving version). */
    record VersionKey(UUID examId, int versionNo) { }

    /** Resolves an immutable {@code exam_version.id} to its {@code (examId, versionNo)} key, if present. */
    default Optional<VersionKey> findVersionKeyById(UUID versionId) {
        return Optional.empty();
    }

    /**
     * Batch-resolves the part names of {@code PART}-scope exam versions in structure order (joined by {@code ", "}),
     * preferring the requested {@code versionNo > 0} and falling back to the latest serving version. Non-{@code PART}
     * exams, missing versions, and versions without non-blank part names are absent from the returned map.
     */
    default Map<VersionKey, String> loadPartNames(Collection<VersionKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        Map<VersionKey, String> resolved = new LinkedHashMap<>();
        for (VersionKey key : keys) {
            if (key == null || key.examId() == null || resolved.containsKey(key)) {
                continue;
            }
            Optional<PublishedVersion> versionOpt = key.versionNo() > 0
                    ? loadVersion(key.examId(), key.versionNo())
                    : Optional.empty();
            PublishedVersion version = versionOpt
                    .or(() -> findServing(key.examId()).map(ServingExam::version))
                    .orElse(null);
            if (version == null || !"PART".equals(version.scope()) || version.parts() == null || version.parts().isEmpty()) {
                continue;
            }
            String joined = version.parts().stream()
                    .sorted(Comparator.comparing(Part::order, Comparator.nullsLast(Comparator.naturalOrder())))
                    .map(Part::name)
                    .filter(name -> name != null && !name.isBlank())
                    .map(String::trim)
                    .collect(Collectors.joining(", "));
            if (!joined.isEmpty()) {
                resolved.put(key, joined);
            }
        }
        return resolved;
    }

    /**
     * Batch-resolves the frozen {@code buildMode} ({@code STANDARD} or {@code REVIEW}) of exam versions,
     * preferring the requested {@code versionNo > 0} and falling back to the exam's serving version / exam build mode.
     * Unknown exams are absent from the returned map.
     */
    default Map<VersionKey, String> loadBuildModes(Collection<VersionKey> keys) {
        if (keys == null || keys.isEmpty()) {
            return Map.of();
        }
        Map<VersionKey, String> resolved = new LinkedHashMap<>();
        for (VersionKey key : keys) {
            if (key == null || key.examId() == null || resolved.containsKey(key)) {
                continue;
            }
            Optional<PublishedVersion> versionOpt = key.versionNo() > 0
                    ? loadVersion(key.examId(), key.versionNo())
                    : Optional.empty();
            PublishedVersion version = versionOpt
                    .or(() -> findServing(key.examId()).map(ServingExam::version))
                    .orElse(null);
            if (version != null && version.buildMode() != null && !version.buildMode().isBlank()) {
                resolved.put(key, version.buildMode());
            }
        }
        return resolved;
    }

    /**
     * The scoring sheet frozen with a version (UNI-3061): the effective rule of every block id of the snapshot and the
     * exam-level rounding and bands. Empty when the exam has no such version. A block absent from {@code rules} has no
     * rule (its version was published before scoring sheets and could not be converted): the caller grades it with the
     * points of the issued question version, as before.
     */
    default Optional<PublishedScoring> loadScoring(UUID examId, int versionNo) {
        return Optional.empty();
    }

    /** The effective scoring rule per block id and the exam-level settings of one published version. */
    record PublishedScoring(java.util.Map<String, ScoringRule> rules, ScoringSettings settings) {
        public PublishedScoring {
            rules = rules == null ? java.util.Map.of() : java.util.Map.copyOf(rules);
            settings = settings == null ? ScoringSettings.defaults() : settings;
        }
    }

    /**
     * Whether a product card of the exam carries its maximum points and parts (plan P-15): true when the exam kind has
     * structure rules ({@code exam_kind_profile.structure_rules}), read now, at projection time. False for an exam that
     * does not exist.
     */
    boolean cardDetails(UUID examId);

    /** Every exam that is on sale or was discontinued (never a draft), for rebuilding the storefront projection. */
    List<UUID> listPublishedExamIds();

    /** The cover image of an asset; empty when the asset or its object is gone. */
    Optional<CoverImage> openCover(UUID assetId);

    record CoverImage(String contentType, byte[] content) { }

    record ServingExam(UUID examId, String status, PublishedVersion version, List<ServingPath> servingPaths) { }

    /**
     * A serving path as the version that serves it froze it (R2-4): its choices, the totals of the whole path
     * ({@code questionCount}, {@code maxPoints}, {@code durationMinutes}; null when that version's snapshot could not
     * total them, a PER_PART path sums its parts' minutes, a SHARED one carries the exam's minutes), the same per part,
     * and the combination codes the path stands for with their subjects. One {@code findServing} call is enough for
     * AC-21, whichever serving version a path stays on.
     */
    record ServingPath(String pathId, int versionNo, List<PathChoice> choices, Integer questionCount,
                       BigDecimal maxPoints, Integer durationMinutes, List<ServingPathPart> parts,
                       List<Combination> combinations) { }

    /** What one part contributes to a serving path, from the version that serves it. */
    record ServingPathPart(String partId, String name, Integer questionCount, BigDecimal maxPoints,
                           Integer durationMinutes) { }

    record PathChoice(String partId, String optionId, String kind, String code, String name) { }

    /**
     * @param status {@code PUBLISHED} or {@code DISCONTINUED}
     * @param buildMode {@code STANDARD} or {@code REVIEW} (a review exam is sold with a label, BS 2)
     * @param kindCode code of the exam kind of the catalog (HSA, QDA, HSCA, ...)
     * @param listing the sale listing frozen at publish; null for a version published before the listing existed
     * @param partCodes the parts of a PART exam in structure order (UNI-3060); {@code partCode} is the first. A version
     *                  published with one part carries that part only
     */
    record PublishedVersion(UUID examId, int versionNo, String state, String status, Instant publishedAt,
                            String code, String name, UUID kindItemId, String kindCode, String scope, String partCode,
                            UUID subjectItemId, String buildMode, String timing, Integer durationMinutes,
                            BigDecimal maxScore, BigDecimal referenceMax, String practiceScoring, Listing listing,
                            List<Part> parts, List<Combination> combinations,
                            List<String> publishedPathIds, List<String> servingPathIds, String instructions,
                            List<String> partCodes, String navigationMode) {
        public PublishedVersion {
            partCodes = partCodes == null || partCodes.isEmpty()
                    ? partCode == null ? List.of() : List.of(partCode) : List.copyOf(partCodes);
        }

        public PublishedVersion(UUID examId, int versionNo, String state, String status, Instant publishedAt,
                                String code, String name, UUID kindItemId, String kindCode, String scope, String partCode,
                                UUID subjectItemId, String buildMode, String timing, Integer durationMinutes,
                                BigDecimal maxScore, BigDecimal referenceMax, String practiceScoring, Listing listing,
                                List<Part> parts, List<Combination> combinations,
                                List<String> publishedPathIds, List<String> servingPathIds, String instructions,
                                List<String> partCodes) {
            this(examId, versionNo, state, status, publishedAt, code, name, kindItemId, kindCode, scope, partCode,
                    subjectItemId, buildMode, timing, durationMinutes, maxScore, referenceMax, practiceScoring, listing,
                    parts, combinations, publishedPathIds, servingPathIds, instructions, partCodes, null);
        }

        public PublishedVersion(UUID examId, int versionNo, String state, String status, Instant publishedAt,
                                String code, String name, UUID kindItemId, String kindCode, String scope, String partCode,
                                UUID subjectItemId, String buildMode, String timing, Integer durationMinutes,
                                BigDecimal maxScore, BigDecimal referenceMax, String practiceScoring, Listing listing,
                                List<Part> parts, List<Combination> combinations,
                                List<String> publishedPathIds, List<String> servingPathIds, String instructions) {
            this(examId, versionNo, state, status, publishedAt, code, name, kindItemId, kindCode, scope, partCode,
                    subjectItemId, buildMode, timing, durationMinutes, maxScore, referenceMax, practiceScoring, listing,
                    parts, combinations, publishedPathIds, servingPathIds, instructions, null, null);
        }

        public PublishedVersion(UUID examId, int versionNo, String state, String status, Instant publishedAt,
                                String code, String name, UUID kindItemId, String kindCode, String scope, String partCode,
                                UUID subjectItemId, String buildMode, String timing, Integer durationMinutes,
                                BigDecimal maxScore, BigDecimal referenceMax, String practiceScoring, Listing listing,
                                List<Part> parts, List<Combination> combinations,
                                List<String> publishedPathIds, List<String> servingPathIds) {
            this(examId, versionNo, state, status, publishedAt, code, name, kindItemId, kindCode, scope, partCode,
                    subjectItemId, buildMode, timing, durationMinutes, maxScore, referenceMax, practiceScoring, listing,
                    parts, combinations, publishedPathIds, servingPathIds, null, null, null);
        }
    }

    record Listing(String summary, String objectives, String audience, Long listPriceVnd, Integer attemptsGranted,
                   boolean benefitAiExplanation, boolean benefitStrengthWeakness,
                   String benefitNote, String description, UUID coverAssetId, FocusPoint coverFocus) {
        public Listing(String summary, String objectives, String audience, Long listPriceVnd, Integer attemptsGranted,
                       boolean benefitAiExplanation, boolean benefitStrengthWeakness,
                       String benefitNote, String description, UUID coverAssetId) {
            this(summary, objectives, audience, listPriceVnd, attemptsGranted, benefitAiExplanation,
                    benefitStrengthWeakness, benefitNote, description, coverAssetId, null);
        }
    }

    /**
     * A part of the version. {@code paths} holds, per serving path, the questions, maximum points and minutes the part
     * contributes (null when the snapshot could not total them). {@code blocks} summarizes the frozen question blocks:
     * one entry per block of the part's sections, subject pool and options (TM 10.1 answer types, AD-77, AD-78); empty
     * for a version published before the snapshot stored them.
     */
    record Part(String id, Integer order, String name, Integer durationMinutes, Integer questionCount,
                Integer questionCountOnPaper, Integer questionCountRequired, String participationMode, Integer choose,
                BigDecimal maxPoints, List<Segment> displaySegments, List<Section> sections, List<Section> subjectPool,
                List<Option> options, List<PartPath> paths, List<BlockSummary> blocks) { }

    /**
     * One frozen question block, reduced to what the storefront shows (TM 10.1): the answer type and how many
     * questions it carries (a set block counts its child questions: {@code questionCount}, else
     * {@code setCount * setSize}, else the remainder of the section target), plus {@code childAnswerType} when the block
     * is a set of one child type. Never a question, an answer or a source.
     *
     * <p>AD-78: {@code optionId} is the option whose section or option-level blocks carry it, null for a fixed section or
     * a subject-pool section of the part; {@code sectionId} is the frozen section id (null for option-level blocks), so
     * a reader can tell a fixed section from a pool candidate by {@code Part.sections} / {@code Part.subjectPool}, and
     * never has to add up exclusive options or pool candidates.
     */
    record BlockSummary(String questionType, int questionCount, String childAnswerType, String optionId,
                        String sectionId) { }

    /** A display segment (BS 17.3): a heading before position {@code fromPosition}, no clock or score of its own. */
    record Segment(String code, String name, Integer fromPosition, Integer toPosition, Integer commandCount,
                   BigDecimal maxPoints) { }

    /** @param audioRequirement {@code ANY}, {@code REQUIRED} or {@code FORBIDDEN} (BS 17.2) */
    record Section(String id, String subjectCode, Integer questionCount, String audioRequirement) { }

    record Option(String id, String kind, String code, String name, Integer chooseSubjects,
                  List<Integer> countsByPick, List<Section> sections) { }

    record PartPath(String pathId, Integer questionCount, BigDecimal maxPoints, Integer durationMinutes) { }

    /** A combination code of the catalog frozen at publish (2B 9), with its subjects in order. */
    record Combination(String partId, String code, String name, String branch, Integer versionNo,
                       List<CombinationSubject> subjects) { }

    record CombinationSubject(String code, String name, int position) { }

    record RequiredGroup(UUID examId, int versionNo, String subjectCode, String name, Set<UUID> nodeIds) {
        public RequiredGroup {
            nodeIds = nodeIds == null ? Set.of() : Set.copyOf(nodeIds);
        }
    }

    default Map<VersionKey, List<RequiredGroup>> requiredGroups(Collection<VersionKey> keys) {
        return Map.of();
    }

    default List<String> mandatorySubjectCodes(String kindCode) {
        return List.of();
    }
}
