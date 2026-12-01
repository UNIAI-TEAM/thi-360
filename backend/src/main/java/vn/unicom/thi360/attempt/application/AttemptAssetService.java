package vn.unicom.thi360.attempt.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptAudioPlay;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.AudioPlayState;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptAudioPlayRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetMeta;
import vn.unicom.thi360.shared.api.NotFoundException;

/**
 * Resolves and authorizes question asset downloads scoped to an owned attempt, visible parts
 * ({@code OPEN} or {@code CLOSED}), in-scope items, and strictly student-visible fields (LT §7.3,
 * F12, AC-14, AC-15), plus active play-lease gating for audio assets (BS §17.2, AC-5, AC-10).
 * Ownership, attempt state and part states are read from the database on every request; which
 * assets a visible part exposes comes from {@link AttemptAssetSets} (spec R-6). Object storage
 * I/O happens outside any DB transaction.
 */
@Service
public class AttemptAssetService {

    private static final AttemptAssetCachePolicy.NoStore NO_STORE = new AttemptAssetCachePolicy.NoStore();
    private static final long FINISHED_MAX_AGE_SECONDS = 300;

    /** An authorized asset and how long the learner's browser may keep it. */
    public record Grant(AssetMeta meta, AttemptAssetCachePolicy cachePolicy) {}

    private sealed interface Access {}

    private record AudioPlayAccess(boolean allowed) implements Access {}

    private record PartSetAccess(List<AttemptPart> visibleParts) implements Access {}

    private final AttemptAccessGate accessGate;
    private final AttemptGuard attemptGuard;
    private final AttemptPartRepository attemptPartRepository;
    private final AttemptAudioPlayRepository attemptAudioPlayRepository;
    private final AttemptAssetSets assetSets;
    private final QuestionAssetContentPort questionAssetContentPort;
    private final TransactionTemplate readOnlyTx;
    private final AttemptAssetProperties properties;
    private final Clock clock;

    public AttemptAssetService(
            AttemptAccessGate accessGate,
            AttemptGuard attemptGuard,
            AttemptPartRepository attemptPartRepository,
            AttemptAudioPlayRepository attemptAudioPlayRepository,
            AttemptAssetSets assetSets,
            QuestionAssetContentPort questionAssetContentPort,
            PlatformTransactionManager transactionManager,
            AttemptAssetProperties properties,
            Clock clock) {
        this.accessGate = Objects.requireNonNull(accessGate);
        this.attemptGuard = Objects.requireNonNull(attemptGuard);
        this.attemptPartRepository = Objects.requireNonNull(attemptPartRepository);
        this.attemptAudioPlayRepository =
                Objects.requireNonNull(attemptAudioPlayRepository, "attemptAudioPlayRepository must not be null");
        this.assetSets = Objects.requireNonNull(assetSets);
        this.questionAssetContentPort = Objects.requireNonNull(questionAssetContentPort);
        this.readOnlyTx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.readOnlyTx.setReadOnly(true);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Authorizes the requested asset for the authenticated learner's attempt and returns its
     * metadata and cache policy; the caller streams the bytes. In order (spec AC-37): an audio
     * play row sends the request down the play-lease check; otherwise the asset must be in a
     * visible part's asset set; then an {@code audio/*} MIME without a play is refused; only
     * after all of that does the caller open the stored object.
     */
    public Grant authorizeAttemptAsset(UUID attemptId, UUID assetId, UUID playId) {
        UUID userId = accessGate.requireLearner();
        if (attemptId == null || assetId == null) {
            throw new NotFoundException("NOT_FOUND", null);
        }

        Attempt attempt = attemptGuard.requireOwnedAttempt(attemptId, userId);
        if (attempt.getState() == AttemptState.STARTING
                || attempt.getState() == AttemptState.ABORTED) {
            throw new NotFoundException("NOT_FOUND", null);
        }

        Instant now = clock.instant();
        Access access =
                readOnlyTx.execute(
                        status -> {
                            Optional<AttemptAudioPlay> audioPlay =
                                    attemptAudioPlayRepository.findByAttemptIdAndAssetId(attemptId, assetId);
                            if (audioPlay.isPresent()) {
                                return new AudioPlayAccess(isAudioAssetAllowed(attempt, audioPlay.get(), playId, now));
                            }
                            return new PartSetAccess(
                                    attemptPartRepository.findByAttemptIdOrderByOrdAsc(attemptId).stream()
                                            .filter(
                                                    part ->
                                                            part.getState() == PartState.OPEN
                                                                    || part.getState() == PartState.CLOSED)
                                            .toList());
                        });

        return switch (Objects.requireNonNull(access)) {
            case AudioPlayAccess audio -> {
                if (!audio.allowed()) {
                    throw new NotFoundException("NOT_FOUND", null);
                }
                yield new Grant(findMeta(assetId), NO_STORE);
            }
            case PartSetAccess partSet -> {
                List<AttemptPart> containing = partsContaining(attempt, partSet.visibleParts(), assetId);
                if (containing.isEmpty()) {
                    throw new NotFoundException("NOT_FOUND", null);
                }
                AssetMeta meta = findMeta(assetId);
                if (isAudioMime(meta.mime())) {
                    throw new NotFoundException("NOT_FOUND", null);
                }
                yield new Grant(meta, cachePolicy(attempt, containing, now));
            }
        };
    }

    private List<AttemptPart> partsContaining(Attempt attempt, List<AttemptPart> visibleParts, UUID assetId) {
        if (visibleParts.isEmpty()) {
            return List.of();
        }
        Map<UUID, Set<UUID>> sets = assetSets.forVisibleParts(attempt, visibleParts);
        return visibleParts.stream().filter(part -> sets.get(part.getId()).contains(assetId)).toList();
    }

    private AssetMeta findMeta(UUID assetId) {
        return questionAssetContentPort
                .findMeta(assetId)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }

    /**
     * Spec R-5: an in-progress attempt's asset may be kept until the earliest effective deadline of
     * the visible parts holding it, capped; a finished attempt's for five minutes; below one second
     * it must not be stored at all.
     */
    private AttemptAssetCachePolicy cachePolicy(Attempt attempt, List<AttemptPart> containing, Instant now) {
        long cap = properties.maxAge().toSeconds();
        if (attempt.getState() != AttemptState.IN_PROGRESS) {
            return new AttemptAssetCachePolicy.PrivateMaxAge(Math.min(FINISHED_MAX_AGE_SECONDS, cap));
        }
        Optional<Instant> earliest =
                containing.stream()
                        .map(part -> effectiveDeadline(attempt, part))
                        .filter(Objects::nonNull)
                        .min(Instant::compareTo);
        if (earliest.isEmpty()) {
            return new AttemptAssetCachePolicy.PrivateMaxAge(cap);
        }
        long seconds = Duration.between(now, earliest.get()).toSeconds();
        return seconds < 1 ? NO_STORE : new AttemptAssetCachePolicy.PrivateMaxAge(Math.min(seconds, cap));
    }

    private static Instant effectiveDeadline(Attempt attempt, AttemptPart part) {
        return attempt.getTiming() == AttemptTiming.PER_PART ? part.getDeadlineAt() : attempt.getDeadlineAt();
    }

    private boolean isAudioAssetAllowed(
            Attempt attempt, AttemptAudioPlay play, UUID playId, Instant now) {
        if (playId == null
                || attempt.getState() != AttemptState.IN_PROGRESS
                || play.getState() != AudioPlayState.PLAYING
                || !playId.equals(play.getPlayId())
                || play.getLeaseUntil() == null
                || !now.isBefore(play.getLeaseUntil())) {
            return false;
        }
        AttemptPart part =
                attemptPartRepository.findByIdAndAttemptId(play.getPartId(), attempt.getId())
                        .orElse(null);
        if (part == null || part.getState() != PartState.OPEN) {
            return false;
        }
        Instant deadline = effectiveDeadline(attempt, part);
        return deadline == null || now.isBefore(deadline);
    }

    private static boolean isAudioMime(String mime) {
        return mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/");
    }
}
