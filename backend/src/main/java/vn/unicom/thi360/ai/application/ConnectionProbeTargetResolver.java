package vn.unicom.thi360.ai.application;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.domain.AiConfigValidator;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionInput;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.KeyInput;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredConnection;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;

@Component
public class ConnectionProbeTargetResolver {

    private final AiConfigRepository repository;
    private final AiSecretCipher secretCipher;

    public ConnectionProbeTargetResolver(AiConfigRepository repository, AiSecretCipher secretCipher) {
        this.repository = Objects.requireNonNull(repository);
        this.secretCipher = Objects.requireNonNull(secretCipher);
    }

    public ResolvedTarget resolveForProbe(
            ConnectionRole role,
            Map<ConnectionRole, ConnectionInput> formInputs,
            boolean requireModel) {
        StoredAiConfig stored = repository.load();
        return resolve(stored, role == null ? ConnectionRole.MAIN : role, formInputs, requireModel);
    }

    public ResolvedTarget resolveStoredTarget(ConnectionRole role) {
        StoredAiConfig stored = repository.load();
        return resolve(stored, role == null ? ConnectionRole.MAIN : role, Map.of(), true);
    }

    public ResolvedTarget resolve(
            StoredAiConfig stored,
            ConnectionRole role,
            Map<ConnectionRole, ConnectionInput> formInputs,
            boolean requireModel) {
        Objects.requireNonNull(stored, "stored must not be null");
        Objects.requireNonNull(role, "role must not be null");
        Map<ConnectionRole, ConnectionInput> inputs = formInputs == null ? Map.of() : formInputs;

        checkSttCombination(stored, inputs);

        return switch (role) {
            case MAIN -> resolveMain(stored.connection(ConnectionRole.MAIN), inputs.get(ConnectionRole.MAIN), requireModel);
            case VISION, STT -> resolveSecondary(stored, role, inputs, requireModel);
        };
    }

    private void checkSttCombination(StoredAiConfig stored, Map<ConnectionRole, ConnectionInput> inputs) {
        StoredConnection storedMain = stored.connection(ConnectionRole.MAIN);
        StoredConnection storedStt = stored.connection(ConnectionRole.STT);
        ConnectionInput mainInput = inputs.get(ConnectionRole.MAIN);
        ConnectionInput sttInput = inputs.get(ConnectionRole.STT);

        ProviderKind mainProvider = mainInput != null ? mainInput.provider() : storedMain.provider();
        boolean sttEnabled = sttInput != null ? sttInput.enabled() : storedStt.enabled();
        ConnectionMode sttMode = sttInput != null
                ? (sttInput.mode() == null ? ConnectionMode.SHARED : sttInput.mode())
                : storedStt.mode();

        if (sttEnabled && sttMode == ConnectionMode.SHARED && mainProvider == ProviderKind.ANTHROPIC) {
            throw validationError(
                    AiConfigValidator.ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                    "connections.STT",
                    "Chuyển giọng nói dùng chung kết nối không hỗ trợ nhà cung cấp Anthropic");
        }
    }

    private ResolvedTarget resolveMain(
            StoredConnection existing, ConnectionInput input, boolean requireModel) {
        if (input == null) {
            return fromStoredOwn(existing, requireModel);
        }

        ConnectionMode mode = input.mode() == null ? ConnectionMode.OWN : input.mode();
        if (mode != ConnectionMode.OWN) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    "connections.MAIN.mode",
                    "Kết nối chính phải là kết nối riêng (OWN)");
        }

        ProviderKind provider = input.provider();
        if (provider == null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    "connections.MAIN.provider",
                    "Cần chọn kiểu nhà cung cấp cho model chính");
        }
        if (provider == ProviderKind.ELEVENLABS) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    "connections.MAIN.provider",
                    "ElevenLabs chỉ dùng cho khối chuyển giọng nói");
        }

        ApiStyle style = resolveApiStyle(ConnectionRole.MAIN, ConnectionMode.OWN, provider, input.apiStyle());
        URI baseUrl = resolveBaseUrl("connections.MAIN.baseUrl", provider, trimToNull(input.baseUrl()));
        SecretKey key = resolveOwnKey("connections.MAIN.apiKey", existing, provider, baseUrl.toString(), input.key());
        String model = trimToNull(input.model());
        if (requireModel && model == null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    "connections.MAIN.model",
                    "Cần chọn hoặc nhập tên model chính");
        }
        return new ResolvedTarget(provider, style, baseUrl, key, model);
    }

    private ResolvedTarget resolveSecondary(
            StoredAiConfig stored,
            ConnectionRole role,
            Map<ConnectionRole, ConnectionInput> inputs,
            boolean requireModel) {
        StoredConnection existing = stored.connection(role);
        ConnectionInput input = inputs.get(role);
        String prefix = "connections." + role.name();

        if (role == ConnectionRole.STT && input != null && input.apiStyle() != null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".apiStyle",
                    "Khối chuyển giọng nói không dùng trường chuẩn API");
        }

        ConnectionMode mode = input != null
                ? (input.mode() == null ? ConnectionMode.SHARED : input.mode())
                : existing.mode();

        if (mode == ConnectionMode.SHARED) {
            if (input != null) {
                if (input.apiStyle() != null) {
                    throw validationError(
                            AiConfigValidator.ERROR_VALIDATION_FAILED,
                            prefix + ".apiStyle",
                            "Khối dùng chung kết nối không nhận trường chuẩn API");
                }
                if (input.provider() != null
                        || trimToNull(input.baseUrl()) != null
                        || input.key() instanceof KeyInput.Replace) {
                    throw validationError(
                            AiConfigValidator.ERROR_VALIDATION_FAILED,
                            prefix + ".mode",
                            "Khối dùng chung kết nối không nhận nhà cung cấp, base URL hoặc khoá riêng");
                }
            }
            ResolvedTarget mainTarget = resolveMain(
                    stored.connection(ConnectionRole.MAIN),
                    inputs.get(ConnectionRole.MAIN),
                    false);
            if (role == ConnectionRole.STT && mainTarget.kind() == ProviderKind.ANTHROPIC) {
                throw validationError(
                        AiConfigValidator.ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                        prefix,
                        "Chuyển giọng nói dùng chung kết nối không hỗ trợ nhà cung cấp Anthropic");
            }
            String model = trimToNull(input != null ? input.model() : existing.model());
            if (requireModel && model == null) {
                throw validationError(
                        AiConfigValidator.ERROR_VALIDATION_FAILED,
                        prefix + ".model",
                        "Cần chọn hoặc nhập tên model cho khối " + role.name());
            }
            ApiStyle effectiveStyle = role == ConnectionRole.STT ? null : mainTarget.style();
            return new ResolvedTarget(mainTarget.kind(), effectiveStyle, mainTarget.baseUrl(), mainTarget.key(), model);
        }

        if (input == null) {
            return fromStoredOwn(existing, requireModel);
        }

        ProviderKind provider = input.provider();
        if (provider == null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".provider",
                    "Cần chọn kiểu nhà cung cấp cho kết nối riêng");
        }
        if (role == ConnectionRole.VISION && provider == ProviderKind.ELEVENLABS) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".provider",
                    "ElevenLabs chỉ dùng cho khối chuyển giọng nói");
        }
        if (role == ConnectionRole.STT && provider == ProviderKind.ANTHROPIC) {
            throw validationError(
                    AiConfigValidator.ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                    prefix + ".provider",
                    "Khối chuyển giọng nói không hỗ trợ nhà cung cấp Anthropic");
        }

        ApiStyle style = resolveApiStyle(role, ConnectionMode.OWN, provider, input.apiStyle());
        URI baseUrl = resolveBaseUrl(prefix + ".baseUrl", provider, trimToNull(input.baseUrl()));
        SecretKey key = resolveOwnKey(prefix + ".apiKey", existing, provider, baseUrl.toString(), input.key());
        String model = trimToNull(input.model());
        if (requireModel && model == null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".model",
                    "Cần chọn hoặc nhập tên model cho khối " + role.name());
        }
        return new ResolvedTarget(provider, style, baseUrl, key, model);
    }

    private ResolvedTarget fromStoredOwn(StoredConnection existing, boolean requireModel) {
        String prefix = "connections." + existing.role().name();
        if (existing.provider() == null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".provider",
                    "Chưa cấu hình nhà cung cấp cho " + existing.role().name());
        }
        if (existing.baseUrl() == null || existing.baseUrl().isBlank()) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".baseUrl",
                    "Chưa cấu hình Base URL cho " + existing.role().name());
        }
        if (!existing.hasKey()) {
            throw validationError(
                    AiConfigValidator.ERROR_AI_KEY_REQUIRED,
                    prefix + ".apiKey",
                    "Chưa cấu hình khoá API cho " + existing.role().name());
        }
        String model = trimToNull(existing.model());
        if (requireModel && model == null) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    prefix + ".model",
                    "Chưa cấu hình model cho " + existing.role().name());
        }
        SecretKey key = secretCipher.decrypt(existing.keyEnc());
        return new ResolvedTarget(
                existing.provider(),
                existing.apiStyle(),
                URI.create(existing.baseUrl()),
                key,
                model);
    }

    private SecretKey resolveOwnKey(
            String field,
            StoredConnection existing,
            ProviderKind newProvider,
            String newBaseUrl,
            KeyInput keyInput) {
        if (keyInput instanceof KeyInput.Replace replace) {
            return new SecretKey(replace.rawKey());
        }
        boolean canReuse = existing != null
                && existing.hasKey()
                && existing.mode() == ConnectionMode.OWN
                && existing.provider() == newProvider
                && Objects.equals(existing.baseUrl(), newBaseUrl);
        if (!canReuse) {
            throw validationError(
                    AiConfigValidator.ERROR_AI_KEY_REQUIRED,
                    field,
                    "Cần nhập lại khoá API khi cấu hình mới hoặc đổi nhà cung cấp / Base URL");
        }
        return secretCipher.decrypt(existing.keyEnc());
    }

    private static ApiStyle resolveApiStyle(
            ConnectionRole role,
            ConnectionMode mode,
            ProviderKind provider,
            ApiStyle requestedStyle) {
        String field = "connections." + role.name() + ".apiStyle";
        if (role == ConnectionRole.STT || mode == ConnectionMode.SHARED) {
            if (requestedStyle != null) {
                throw validationError(
                        AiConfigValidator.ERROR_VALIDATION_FAILED,
                        field,
                        "Chuẩn API không áp dụng cho kết nối này");
            }
            return null;
        }
        if (!provider.supportsApiStyle()) {
            if (requestedStyle != null) {
                throw validationError(
                        AiConfigValidator.ERROR_VALIDATION_FAILED,
                        field,
                        "Nhà cung cấp " + provider.name() + " không dùng trường chuẩn API");
            }
            return null;
        }
        return requestedStyle != null ? requestedStyle : ApiStyle.CHAT_COMPLETIONS;
    }

    private static URI resolveBaseUrl(String field, ProviderKind provider, String rawBaseUrl) {
        if (rawBaseUrl == null) {
            URI defaultUri = provider.defaultBaseUrl();
            if (defaultUri == null) {
                throw validationError(
                        AiConfigValidator.ERROR_VALIDATION_FAILED,
                        field,
                        "Base URL là bắt buộc cho nhà cung cấp Custom");
            }
            return defaultUri;
        }
        URI parsed;
        try {
            parsed = URI.create(rawBaseUrl);
        } catch (IllegalArgumentException ex) {
            throw validationError(AiConfigValidator.ERROR_VALIDATION_FAILED, field, "Base URL không hợp lệ");
        }
        String scheme = parsed.getScheme() == null ? null : parsed.getScheme().toLowerCase(Locale.ROOT);
        if ((!"http".equals(scheme) && !"https".equals(scheme))
                || parsed.getHost() == null
                || parsed.getHost().isBlank()) {
            throw validationError(
                    AiConfigValidator.ERROR_VALIDATION_FAILED,
                    field,
                    "Base URL phải dùng giao thức http hoặc https");
        }
        return parsed;
    }

    private static ValidationException validationError(String code, String field, String message) {
        return new ValidationException(code, message, List.of(new FieldError(field, code, message)));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
