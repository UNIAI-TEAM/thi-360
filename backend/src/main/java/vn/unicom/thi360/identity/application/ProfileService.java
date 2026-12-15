package vn.unicom.thi360.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.api.ProfileResponse;
import vn.unicom.thi360.identity.api.ProfileUpdateRequest;
import vn.unicom.thi360.identity.domain.PlatformAdmin;
import vn.unicom.thi360.identity.domain.RoleStatus;
import vn.unicom.thi360.identity.domain.UserAccount;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.infrastructure.PlatformAdminRepository;
import vn.unicom.thi360.identity.infrastructure.UserAccountRepository;
import vn.unicom.thi360.identity.infrastructure.UserAvatarRepository;
import vn.unicom.thi360.identity.infrastructure.UserRoleRepository;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.FocusPoint;
import vn.unicom.thi360.shared.web.AppMessages;

/**
 * Hồ sơ của chính tài khoản (TM 5.5): đọc và sửa họ tên, số điện thoại cho cả tài khoản realm {@code APP}
 * ({@code user_account}) và quản trị nền tảng realm {@code MASTER} ({@code platform_admin}). Tên đăng nhập chỉ đọc;
 * email đi qua luồng xác minh và đổi email (ID-1), không sửa ở đây nên {@code email_verified_at} không bao giờ đổi.
 *
 * <p>Họ tên bắt buộc khi gửi, tối đa 200 ký tự. Số điện thoại Việt Nam 10 chữ số bắt đầu bằng 0; chuỗi rỗng xóa
 * số; không gửi {@code phone} thì giữ nguyên, kể cả số cũ do admin nhập theo quy tắc rộng hơn (tối đa 30 ký tự).
 * Mọi lần sửa ghi nhật ký {@code USER_PROFILE_UPDATED} với giá trị trước và sau.
 */
@Service
public class ProfileService {

    /** One full-name limit on every path (admin create/import, self registration, profile): 200 characters (FS-2 R1-9). */
    static final int FULL_NAME_MAX_CHARS = 200;
    private static final Pattern PHONE = Pattern.compile("0\\d{9}");
    private static final String AVATAR_URL_PREFIX = "/api/v1/avatars/";
    private static final String AVATAR_SOURCE_URL_PREFIX = "/api/v1/me/avatar/source/";
    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);
    private static final String MODULE = "identity";

    private final UserAccountRepository userAccountRepository;
    private final PlatformAdminRepository platformAdminRepository;
    private final UserRoleRepository userRoleRepository;
    private final UserAvatarRepository avatarRepository;
    private final KeycloakIdentityClient keycloakClient;
    private final AuditRecorder auditRecorder;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final AppMessages messages;

    public ProfileService(
            UserAccountRepository userAccountRepository,
            PlatformAdminRepository platformAdminRepository,
            UserRoleRepository userRoleRepository,
            UserAvatarRepository avatarRepository,
            KeycloakIdentityClient keycloakClient,
            AuditRecorder auditRecorder,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            Clock clock,
            AppMessages messages) {
        this.userAccountRepository = Objects.requireNonNull(userAccountRepository);
        this.platformAdminRepository = Objects.requireNonNull(platformAdminRepository);
        this.userRoleRepository = Objects.requireNonNull(userRoleRepository);
        this.avatarRepository = Objects.requireNonNull(avatarRepository);
        this.keycloakClient = Objects.requireNonNull(keycloakClient);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
        this.messages = Objects.requireNonNull(messages);
    }

    public ProfileResponse get(CurrentUser currentUser) {
        if (currentUser.realm() == Realm.MASTER) {
            return platformAdminRepository.findById(currentUser.id())
                    .map(this::toResponse)
                    .orElseGet(() -> toMasterFallbackResponse(currentUser));
        }
        UserAccount user = userAccountRepository.findById(currentUser.id())
                .filter(account -> !account.isDeleted())
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        return toResponse(user);
    }

    public record AvatarView(UUID assetId, String url, String sourceUrl, FocusPoint focus) {
        static final AvatarView EMPTY = new AvatarView(null, null, null, null);
    }

    public AvatarView avatarViewOf(UUID userId) {
        return avatarRepository.findById(userId)
                .map(avatar -> new AvatarView(
                        avatar.getAssetId(),
                        AVATAR_URL_PREFIX + avatar.getAssetId(),
                        avatar.hasSource() ? AVATAR_SOURCE_URL_PREFIX + avatar.getSourceId() : null,
                        FocusPoint.ofNullable(avatar.getFocusX(), avatar.getFocusY())))
                .orElse(AvatarView.EMPTY);
    }

    public ProfileResponse update(CurrentUser currentUser, ProfileUpdateRequest request) {
        String fullName = null;
        String phone = null;
        List<FieldError> errors = new ArrayList<>();
        if (request.fullName() != null) {
            fullName = request.fullName().trim();
            if (fullName.isEmpty()) {
                errors.add(new FieldError("fullName", "NOTBLANK", messages.get("validation.profile.fullName.notBlank")));
            } else if (fullName.codePointCount(0, fullName.length()) > FULL_NAME_MAX_CHARS) {
                errors.add(new FieldError("fullName", "SIZE", messages.get("validation.profile.fullName.size")));
            }
        }
        if (request.phone() != null) {
            phone = request.phone().trim();
            if (!phone.isEmpty() && !PHONE.matcher(phone).matches()) {
                errors.add(new FieldError("phone", "PHONE_INVALID", messages.get("validation.profile.phone.invalid")));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }

        if (currentUser.realm() == Realm.MASTER) {
            return updatePlatformAdmin(currentUser, fullName, phone);
        }
        return updateAppUser(currentUser.id(), fullName, phone);
    }

    private ProfileResponse updateAppUser(UUID userId, String newFullName, String newPhone) {
        record Outcome(UserAccount user, boolean fullNameChanged) {
        }
        Outcome outcome = transactionTemplate.execute(status -> {
            jdbcTemplate.query("SELECT id FROM identity.user_account WHERE id = ? FOR UPDATE", rs -> {}, userId);
            UserAccount user = userAccountRepository.findById(userId)
                    .filter(account -> !account.isDeleted())
                    .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
            String oldFullName = user.getFullName();
            String oldPhone = user.getPhone();
            Instant now = Instant.now(clock);
            // email = null: không đụng email và email_verified_at (AC-26).
            boolean changed = user.updateProfile(newFullName, null, newPhone, now, userId);
            if (changed) {
                user = userAccountRepository.saveAndFlush(user);
                recordProfileAudit(
                        userId,
                        user.getUsername(),
                        AuditActorType.USER,
                        "USER",
                        oldFullName,
                        user.getFullName(),
                        oldPhone,
                        user.getPhone());
            }
            return new Outcome(user, changed && !Objects.equals(oldFullName, user.getFullName()));
        });

        if (outcome.fullNameChanged()) {
            syncKeycloakNames(userId, outcome.user().getFullName());
        }
        return toResponse(outcome.user());
    }

    private ProfileResponse updatePlatformAdmin(CurrentUser currentUser, String newFullName, String newPhone) {
        UUID adminId = currentUser.id();
        PlatformAdmin saved = transactionTemplate.execute(status -> {
            Instant now = Instant.now(clock);
            platformAdminRepository.insertIfAbsent(adminId, currentUser.username(), now);
            jdbcTemplate.query("SELECT id FROM identity.platform_admin WHERE id = ? FOR UPDATE", rs -> {}, adminId);
            PlatformAdmin admin = platformAdminRepository.findById(adminId)
                    .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
            String oldFullName = admin.displayName();
            String oldPhone = admin.getPhone();
            boolean changed = admin.updateProfile(newFullName, newPhone, now);
            if (changed) {
                admin = platformAdminRepository.saveAndFlush(admin);
                recordProfileAudit(
                        adminId,
                        admin.getUsername(),
                        AuditActorType.PLATFORM,
                        "PLATFORM_ADMIN",
                        oldFullName,
                        admin.displayName(),
                        oldPhone,
                        admin.getPhone());
            }
            return admin;
        });
        return toResponse(saved);
    }

    private void recordProfileAudit(
            UUID actorId,
            String username,
            AuditActorType actorType,
            String targetType,
            String oldFullName,
            String newFullName,
            String oldPhone,
            String newPhone) {
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        if (!Objects.equals(oldFullName, newFullName)) {
            before.put("fullName", oldFullName);
            after.put("fullName", newFullName);
        }
        if (!Objects.equals(oldPhone, newPhone)) {
            before.put("phone", oldPhone);
            after.put("phone", newPhone);
        }
        auditRecorder.record(AuditEvent.builder(MODULE, "USER_PROFILE_UPDATED")
                .actor(actorId, username, List.of(), actorType)
                .target(targetType, actorId.toString(), username)
                .before(before)
                .after(after)
                .build());
    }

    /**
     * Đồng bộ họ tên sang Keycloak. Chỉ ghi {@code firstName}/{@code lastName} (không đọc-ghi lại toàn bộ hồ sơ) nên
     * không thể ghi đè email hay trạng thái do quản trị đổi đồng thời. Gọi sau commit (plan B2: không gọi mạng khi
     * giữ khóa dòng); Keycloak chỉ giữ tên hiển thị, ứng dụng đọc họ tên từ DB, nên lỗi chỉ ghi log.
     */
    private void syncKeycloakNames(UUID userId, String fullName) {
        String[] names = UserAdminService.splitFullName(fullName);
        try {
            keycloakClient.updateUserNames(userId, names[0], names[1]);
        } catch (RuntimeException ex) {
            log.atWarn()
                    .setCause(ex)
                    .addKeyValue("event", "profile.keycloak_name_sync_failed")
                    .addKeyValue("userId", userId.toString())
                    .log("Profile saved but the Keycloak display name was not updated");
        }
    }

    private ProfileResponse toResponse(UserAccount user) {
        AvatarView avatar = avatarViewOf(user.getId());
        List<String> roles = userRoleRepository.findActiveRoleNamesByUserId(user.getId(), RoleStatus.ACTIVE);
        return new ProfileResponse(
                user.getUsername(),
                user.getFullName(),
                user.getEmail(),
                user.getEmailVerifiedAt() != null,
                user.getPhone(),
                avatar.assetId(),
                avatar.url(),
                avatar.sourceUrl(),
                avatar.focus(),
                user.getPendingEmail(),
                roles);
    }

    private ProfileResponse toResponse(PlatformAdmin admin) {
        AvatarView avatar = avatarViewOf(admin.getId());
        return new ProfileResponse(
                admin.getUsername(),
                admin.displayName(),
                null,
                false,
                admin.getPhone(),
                avatar.assetId(),
                avatar.url(),
                avatar.sourceUrl(),
                avatar.focus(),
                null,
                List.of());
    }

    private ProfileResponse toMasterFallbackResponse(CurrentUser currentUser) {
        AvatarView avatar = avatarViewOf(currentUser.id());
        return new ProfileResponse(
                currentUser.username(),
                currentUser.username(),
                null,
                false,
                null,
                avatar.assetId(),
                avatar.url(),
                avatar.sourceUrl(),
                avatar.focus(),
                null,
                List.of());
    }
}
