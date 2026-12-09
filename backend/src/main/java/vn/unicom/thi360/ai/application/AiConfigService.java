package vn.unicom.thi360.ai.application;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.domain.AiConfigCommand;
import vn.unicom.thi360.ai.domain.AiConfigValidator;
import vn.unicom.thi360.ai.domain.AiConfigValidator.KeyAction;
import vn.unicom.thi360.ai.domain.AiConfigValidator.ValidatedAiConfig;
import vn.unicom.thi360.ai.domain.AiConfigValidator.ValidatedConnection;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredConnection;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;

@Service
public class AiConfigService {

    public static final String AUDIT_MODULE = "AI";
    public static final String AUDIT_ACTION_CONFIG_UPDATED = "AI_CONFIG_UPDATED";

    private final AiConfigRepository repository;
    private final AiSecretCipher secretCipher;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final Clock clock;

    public AiConfigService(
            AiConfigRepository repository,
            AiSecretCipher secretCipher,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.secretCipher = Objects.requireNonNull(secretCipher);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public StoredAiConfig getConfig() {
        return repository.load();
    }

    @Transactional
    public StoredAiConfig updateConfig(AiConfigCommand command) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        StoredAiConfig current = repository.loadForUpdate();

        if (current.version() != command.version()) {
            throw new ConflictException("VERSION_CONFLICT");
        }

        ValidatedAiConfig validated = AiConfigValidator.validate(current, command);
        Instant now = Instant.now(clock);

        Map<ConnectionRole, StoredConnection> nextConnections = new EnumMap<>(ConnectionRole.class);
        for (ConnectionRole role : ConnectionRole.values()) {
            StoredConnection prev = current.connection(role);
            ValidatedConnection next = validated.connections().get(role);
            String keyEnc;
            String keyLast4;
            if (next.keyAction() instanceof KeyAction.Replace replace) {
                keyEnc = secretCipher.encrypt(replace.secretKey());
                keyLast4 = replace.secretKey().last4();
            } else if (next.keyAction() instanceof KeyAction.Keep) {
                keyEnc = prev.keyEnc();
                keyLast4 = prev.keyLast4();
            } else {
                keyEnc = null;
                keyLast4 = null;
            }
            boolean targetChanged = prev.mode() != next.mode()
                    || prev.provider() != next.provider()
                    || !Objects.equals(prev.baseUrl(), next.baseUrl());
            nextConnections.put(
                    role,
                    new StoredConnection(
                            role,
                            next.enabled(),
                            next.mode(),
                            next.provider(),
                            next.apiStyle(),
                            next.baseUrl(),
                            keyEnc,
                            keyLast4,
                            next.model(),
                            targetChanged ? List.of() : prev.models(),
                            targetChanged ? null : prev.modelsLoadedAt()));
        }

        StoredAiConfig saved = repository.save(
                current.version(), validated.enabled(), actor.id(), now, nextConnections);

        recordAudit(actor, current, saved, validated.changedFields());
        return saved;
    }

    private void recordAudit(
            CurrentUser actor,
            StoredAiConfig before,
            StoredAiConfig after,
            List<String> changedFields) {
        AuditActorType actorType = actor.realm() == Realm.MASTER ? AuditActorType.PLATFORM : AuditActorType.USER;
        Map<String, Object> beforeState = auditSnapshot(before, null);
        Map<String, Object> afterState = auditSnapshot(after, changedFields);
        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, AUDIT_ACTION_CONFIG_UPDATED)
                .target("AI_CONFIG", "1", "AI Config")
                .before(beforeState)
                .after(afterState)
                .actor(actor.id(), actor.username(), null, actorType)
                .build());
    }

    private static Map<String, Object> auditSnapshot(StoredAiConfig config, List<String> changedFields) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("enabled", config.enabled());
        state.put("version", config.version());
        if (changedFields != null) {
            state.put("changedFields", changedFields);
        }
        Map<String, Object> connections = new LinkedHashMap<>();
        for (ConnectionRole role : ConnectionRole.values()) {
            StoredConnection conn = config.connection(role);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("enabled", conn.enabled());
            c.put("mode", conn.mode().name());
            c.put("provider", conn.provider() == null ? null : conn.provider().name());
            c.put("apiStyle", conn.apiStyle() == null ? null : conn.apiStyle().name());
            c.put("baseUrl", conn.baseUrl());
            c.put("hasKey", conn.hasKey());
            c.put("keyLast4", conn.keyLast4());
            c.put("model", conn.model());
            connections.put(role.name(), c);
        }
        state.put("connections", connections);
        return state;
    }
}
