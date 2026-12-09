package vn.unicom.thi360.ai.infrastructure;

import java.net.URI;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredConnection;

@Component
public class AiTargetResolver {

    private final AiSecretCipher secretCipher;

    public AiTargetResolver(AiSecretCipher secretCipher) {
        this.secretCipher = Objects.requireNonNull(secretCipher);
    }

    public Optional<ResolvedTarget> resolve(StoredAiConfig config, ConnectionRole role) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(role, "role must not be null");
        if (!config.enabled()) {
            return Optional.empty();
        }
        StoredConnection connection = config.connection(role);
        if (connection == null || !connection.enabled()) {
            return Optional.empty();
        }
        String model = connection.model();
        if (model == null || model.isBlank()) {
            return Optional.empty();
        }

        StoredConnection source = connection.mode() == ConnectionMode.SHARED
                ? config.connection(ConnectionRole.MAIN)
                : connection;
        if (source == null
                || source.provider() == null
                || source.baseUrl() == null
                || source.baseUrl().isBlank()
                || !source.hasKey()) {
            return Optional.empty();
        }

        ProviderKind provider = source.provider();
        if (role == ConnectionRole.STT && provider == ProviderKind.ANTHROPIC) {
            return Optional.empty();
        }

        ApiStyle style = role == ConnectionRole.STT ? null : source.apiStyle();
        SecretKey secretKey = secretCipher.decrypt(source.keyEnc());
        return Optional.of(new ResolvedTarget(provider, style, URI.create(source.baseUrl()), secretKey, model));
    }
}
