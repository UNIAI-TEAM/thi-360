package vn.unicom.thi360.ai.domain;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;

public final class AiConfigValidator {

    public static final String ERROR_AI_KEY_REQUIRED = "AI_KEY_REQUIRED";
    public static final String ERROR_AI_STT_PROVIDER_UNSUPPORTED = "AI_STT_PROVIDER_UNSUPPORTED";
    public static final String ERROR_VALIDATION_FAILED = "VALIDATION_FAILED";

    private AiConfigValidator() {
    }

    public sealed interface KeyAction permits KeyAction.Keep, KeyAction.Clear, KeyAction.Replace {
        record Keep() implements KeyAction {
        }

        record Clear() implements KeyAction {
        }

        record Replace(SecretKey secretKey) implements KeyAction {
            @Override
            public String toString() {
                return "Replace[****]";
            }
        }
    }

    public record ValidatedConnection(
            ConnectionRole role,
            boolean enabled,
            ConnectionMode mode,
            ProviderKind provider,
            ApiStyle apiStyle,
            String baseUrl,
            KeyAction keyAction,
            String model) {
    }

    public record ValidatedAiConfig(
            boolean enabled,
            Map<ConnectionRole, ValidatedConnection> connections,
            List<String> changedFields) {
    }

    public static ValidatedAiConfig validate(StoredAiConfig current, AiConfigCommand command) {
        Objects.requireNonNull(current, "current must not be null");
        Objects.requireNonNull(command, "command must not be null");

        EnumMap<ConnectionRole, ValidatedConnection> resolved = new EnumMap<>(ConnectionRole.class);
        ValidatedConnection main = validateMain(current.connection(ConnectionRole.MAIN), command);
        resolved.put(ConnectionRole.MAIN, main);

        ValidatedConnection vision = validateSecondary(
                ConnectionRole.VISION,
                current.connection(ConnectionRole.VISION),
                command.connections().get(ConnectionRole.VISION),
                main);
        resolved.put(ConnectionRole.VISION, vision);

        ValidatedConnection stt = validateSecondary(
                ConnectionRole.STT,
                current.connection(ConnectionRole.STT),
                command.connections().get(ConnectionRole.STT),
                main);
        resolved.put(ConnectionRole.STT, stt);

        if (stt.enabled() && stt.mode() == ConnectionMode.SHARED && main.provider() == ProviderKind.ANTHROPIC) {
            throw validationError(
                    ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                    "connections.STT",
                    "Chuyển giọng nói dùng chung kết nối không hỗ trợ nhà cung cấp Anthropic");
        }
        if (vision.enabled() && vision.mode() == ConnectionMode.SHARED && main.provider() == null) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    "connections.VISION",
                    "Cần cấu hình kết nối chính trước khi bật đọc ảnh dùng chung");
        }
        if (stt.enabled() && stt.mode() == ConnectionMode.SHARED && main.provider() == null) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    "connections.STT",
                    "Cần cấu hình kết nối chính trước khi bật chuyển giọng nói dùng chung");
        }

        List<String> changedFields = diffFields(current, command.enabled(), resolved);
        return new ValidatedAiConfig(command.enabled(), Collections.unmodifiableMap(resolved), changedFields);
    }

    private static ValidatedConnection validateMain(StoredConnection existing, AiConfigCommand command) {
        ConnectionInput input = command.connections().get(ConnectionRole.MAIN);
        if (input == null) {
            if (command.enabled()) {
                if (existing.provider() == null || !existing.hasKey() || isBlank(existing.model())) {
                    throw validationError(
                            ERROR_VALIDATION_FAILED,
                            "connections.MAIN",
                            "Cần cấu hình nhà cung cấp, khoá API và model chính trước khi bật AI");
                }
            }
            return preserve(existing, command.enabled());
        }

        ConnectionMode mode = input.mode() == null ? ConnectionMode.OWN : input.mode();
        if (mode != ConnectionMode.OWN) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    "connections.MAIN.mode",
                    "Kết nối chính phải là kết nối riêng (OWN)");
        }

        ProviderKind provider = input.provider();
        if (provider == ProviderKind.ELEVENLABS) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    "connections.MAIN.provider",
                    "ElevenLabs chỉ dùng cho khối chuyển giọng nói");
        }

        String trimmedModel = trimToNull(input.model());
        String trimmedUrl = trimToNull(input.baseUrl());

        if (provider == null) {
            if (command.enabled()) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        "connections.MAIN.provider",
                        "Cần chọn kiểu nhà cung cấp cho model chính");
            }
            if (input.apiStyle() != null || trimmedUrl != null || input.key() instanceof KeyInput.Replace || trimmedModel != null) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        "connections.MAIN.provider",
                        "Cần chọn kiểu nhà cung cấp khi nhập cấu hình kết nối chính");
            }
            return new ValidatedConnection(
                    ConnectionRole.MAIN, false, ConnectionMode.OWN, null, null, null, new KeyAction.Clear(), null);
        }

        ApiStyle resolvedStyle = resolveApiStyle(ConnectionRole.MAIN, ConnectionMode.OWN, provider, input.apiStyle());
        String resolvedBaseUrl = resolveBaseUrl("connections.MAIN.baseUrl", provider, trimmedUrl);
        KeyAction keyAction = resolveOwnKey("connections.MAIN.apiKey", existing, provider, resolvedBaseUrl, input.key());

        if (command.enabled() && trimmedModel == null) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    "connections.MAIN.model",
                    "Cần chọn hoặc nhập tên model chính khi bật AI");
        }

        return new ValidatedConnection(
                ConnectionRole.MAIN,
                command.enabled(),
                ConnectionMode.OWN,
                provider,
                resolvedStyle,
                resolvedBaseUrl,
                keyAction,
                trimmedModel);
    }

    private static ValidatedConnection validateSecondary(
            ConnectionRole role,
            StoredConnection existing,
            ConnectionInput input,
            ValidatedConnection main) {
        if (input == null) {
            return preserve(existing, existing.enabled());
        }

        String prefix = "connections." + role.name();
        if (role == ConnectionRole.STT && input.apiStyle() != null) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    prefix + ".apiStyle",
                    "Khối chuyển giọng nói không dùng trường chuẩn API");
        }

        ConnectionMode mode = input.mode() == null ? ConnectionMode.SHARED : input.mode();
        String trimmedModel = trimToNull(input.model());
        String trimmedUrl = trimToNull(input.baseUrl());

        if (mode == ConnectionMode.SHARED) {
            if (input.apiStyle() != null) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        prefix + ".apiStyle",
                        "Khối dùng chung kết nối không nhận trường chuẩn API");
            }
            if (input.provider() != null || trimmedUrl != null || input.key() instanceof KeyInput.Replace) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        prefix + ".mode",
                        "Khối dùng chung kết nối không nhận nhà cung cấp, base URL hoặc khoá riêng");
            }
            if (role == ConnectionRole.STT && input.enabled() && main.provider() == ProviderKind.ANTHROPIC) {
                throw validationError(
                        ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                        prefix,
                        "Chuyển giọng nói dùng chung kết nối không hỗ trợ nhà cung cấp Anthropic");
            }
            if (input.enabled() && trimmedModel == null) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        prefix + ".model",
                        "Cần chọn hoặc nhập tên model khi bật khối " + role.name());
            }
            return new ValidatedConnection(
                    role,
                    input.enabled(),
                    ConnectionMode.SHARED,
                    null,
                    null,
                    null,
                    new KeyAction.Clear(),
                    trimmedModel);
        }

        ProviderKind provider = input.provider();
        if (role == ConnectionRole.VISION && provider == ProviderKind.ELEVENLABS) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    prefix + ".provider",
                    "ElevenLabs chỉ dùng cho khối chuyển giọng nói");
        }
        if (role == ConnectionRole.STT && provider == ProviderKind.ANTHROPIC) {
            throw validationError(
                    ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                    prefix + ".provider",
                    "Khối chuyển giọng nói không hỗ trợ nhà cung cấp Anthropic");
        }

        if (provider == null) {
            if (!input.enabled()
                    && trimmedUrl == null
                    && input.apiStyle() == null
                    && input.key() instanceof KeyInput.Keep
                    && trimmedModel == null) {
                return new ValidatedConnection(
                        role, false, ConnectionMode.OWN, null, null, null, new KeyAction.Clear(), null);
            }
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    prefix + ".provider",
                    "Cần chọn kiểu nhà cung cấp cho kết nối riêng");
        }

        ApiStyle resolvedStyle = resolveApiStyle(role, ConnectionMode.OWN, provider, input.apiStyle());
        String resolvedBaseUrl = resolveBaseUrl(prefix + ".baseUrl", provider, trimmedUrl);
        KeyAction keyAction = resolveOwnKey(prefix + ".apiKey", existing, provider, resolvedBaseUrl, input.key());

        if (input.enabled() && trimmedModel == null) {
            throw validationError(
                    ERROR_VALIDATION_FAILED,
                    prefix + ".model",
                    "Cần chọn hoặc nhập tên model khi bật khối " + role.name());
        }

        return new ValidatedConnection(
                role,
                input.enabled(),
                ConnectionMode.OWN,
                provider,
                resolvedStyle,
                resolvedBaseUrl,
                keyAction,
                trimmedModel);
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
                        ERROR_VALIDATION_FAILED,
                        field,
                        "Chuẩn API không áp dụng cho kết nối này");
            }
            return null;
        }
        if (!provider.supportsApiStyle()) {
            if (requestedStyle != null) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        field,
                        "Nhà cung cấp " + provider.name() + " không dùng trường chuẩn API");
            }
            return null;
        }
        return requestedStyle != null ? requestedStyle : ApiStyle.CHAT_COMPLETIONS;
    }

    private static String resolveBaseUrl(String field, ProviderKind provider, String rawBaseUrl) {
        if (rawBaseUrl == null) {
            URI defaultUri = provider.defaultBaseUrl();
            if (defaultUri == null) {
                throw validationError(
                        ERROR_VALIDATION_FAILED,
                        field,
                        "Base URL là bắt buộc cho nhà cung cấp Custom");
            }
            return defaultUri.toString();
        }
        URI parsed;
        try {
            parsed = URI.create(rawBaseUrl);
        } catch (IllegalArgumentException ex) {
            throw validationError(ERROR_VALIDATION_FAILED, field, "Base URL không hợp lệ");
        }
        String scheme = parsed.getScheme() == null ? null : parsed.getScheme().toLowerCase(Locale.ROOT);
        if ((!"http".equals(scheme) && !"https".equals(scheme))
                || parsed.getHost() == null
                || parsed.getHost().isBlank()) {
            throw validationError(ERROR_VALIDATION_FAILED, field, "Base URL phải dùng giao thức http hoặc https");
        }
        return parsed.toString();
    }

    private static KeyAction resolveOwnKey(
            String field,
            StoredConnection existing,
            ProviderKind newProvider,
            String newBaseUrl,
            KeyInput keyInput) {
        if (keyInput instanceof KeyInput.Replace replace) {
            return new KeyAction.Replace(new SecretKey(replace.rawKey()));
        }
        boolean canReuse = existing != null
                && existing.hasKey()
                && existing.mode() == ConnectionMode.OWN
                && existing.provider() == newProvider
                && Objects.equals(existing.baseUrl(), newBaseUrl);
        if (!canReuse) {
            throw validationError(
                    ERROR_AI_KEY_REQUIRED,
                    field,
                    "Cần nhập lại khoá API khi cấu hình mới hoặc đổi nhà cung cấp / Base URL");
        }
        return new KeyAction.Keep();
    }

    private static ValidatedConnection preserve(StoredConnection existing, boolean enabled) {
        KeyAction action = existing.hasKey() ? new KeyAction.Keep() : new KeyAction.Clear();
        return new ValidatedConnection(
                existing.role(),
                enabled,
                existing.mode(),
                existing.provider(),
                existing.apiStyle(),
                existing.baseUrl(),
                action,
                existing.model());
    }

    private static List<String> diffFields(
            StoredAiConfig current,
            boolean newEnabled,
            Map<ConnectionRole, ValidatedConnection> nextConnections) {
        List<String> changed = new ArrayList<>();
        if (current.enabled() != newEnabled) {
            changed.add("enabled");
        }
        for (ConnectionRole role : ConnectionRole.values()) {
            StoredConnection before = current.connection(role);
            ValidatedConnection after = nextConnections.get(role);
            String p = role.name() + ".";
            if (before.enabled() != after.enabled()) {
                changed.add(p + "enabled");
            }
            if (before.mode() != after.mode()) {
                changed.add(p + "mode");
            }
            if (before.provider() != after.provider()) {
                changed.add(p + "provider");
            }
            if (before.apiStyle() != after.apiStyle()) {
                changed.add(p + "apiStyle");
            }
            if (!Objects.equals(before.baseUrl(), after.baseUrl())) {
                changed.add(p + "baseUrl");
            }
            if (after.keyAction() instanceof KeyAction.Replace
                    || (after.keyAction() instanceof KeyAction.Clear && before.hasKey())) {
                changed.add(p + "key");
            }
            if (!Objects.equals(before.model(), after.model())) {
                changed.add(p + "model");
            }
        }
        return List.copyOf(changed);
    }

    private static ValidationException validationError(String code, String field, String message) {
        return new ValidationException(code, message, List.of(new FieldError(field, code, message)));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
