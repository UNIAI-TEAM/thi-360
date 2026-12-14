package vn.unicom.thi360.identity.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeKey;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.RequirePermission;
import vn.unicom.thi360.shared.web.AppMessages;

@Tag(name = "User Operations Scope", description = "Phạm vi vận hành của người dùng")
@RestController
@RequestMapping("/api/v1/admin/users/{userId}/ops-scope")
public class UserOpsScopeController {

    private final OperationsScopeAdministration administration;
    private final OpsScopeQuerySupport queries;
    private final OperationsAccess access;
    private final CurrentUserProvider currentUserProvider;
    private final AppMessages messages;

    public UserOpsScopeController(
            OperationsScopeAdministration administration,
            OpsScopeQuerySupport queries,
            OperationsAccess access,
            CurrentUserProvider currentUserProvider,
            AppMessages messages) {
        this.administration = administration;
        this.queries = queries;
        this.access = access;
        this.currentUserProvider = currentUserProvider;
        this.messages = messages;
    }

    @GetMapping
    @RequirePermission(Permissions.USER_VIEW)
    @Operation(operationId = "getUserOpsScope", summary = "Xem phạm vi vận hành của người dùng")
    public OpsScopeView getUserOpsScope(@PathVariable UUID userId) {
        return queries.getUserOpsScope(userId, true);
    }

    @GetMapping("/grantable-groups")
    @RequirePermission({Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW})
    @Operation(operationId = "listGrantableSupportGroups", summary = "Danh sách nhóm hỗ trợ có thể cấp cho người dùng")
    public List<SupportGroupOption> listGrantableSupportGroups(
            @PathVariable UUID userId, @RequestParam(required = false) String q) {
        return queries.listGrantableGroups(userId, q);
    }

    @PostMapping("/grants")
    @RequirePermission(Permissions.USER_ASSIGN)
    @Operation(operationId = "grantUserOpsScope", summary = "Cấp phạm vi vận hành cho người dùng")
    public OpsScopeChangeResponse grantUserOpsScope(
            @PathVariable UUID userId, @Valid @RequestBody OpsScopeMutationRequest request) {
        var session = access.currentSession();
        ScopeKey key = toScopeKey(request);
        ActorRef actor = ActorRef.from(session, currentUserProvider.requireCurrentUser().username());
        ScopeChange change = administration.grant(actor, userId, key, request.reason());
        return new OpsScopeChangeResponse(
                change == ScopeChange.CHANGED, queries.readUserOpsScope(session, userId));
    }

    @PostMapping("/revocations")
    @RequirePermission(Permissions.USER_ASSIGN)
    @Operation(operationId = "revokeUserOpsScope", summary = "Thu hồi phạm vi vận hành của người dùng")
    public OpsScopeChangeResponse revokeUserOpsScope(
            @PathVariable UUID userId, @Valid @RequestBody OpsScopeMutationRequest request) {
        var session = access.currentSession();
        ScopeKey key = toScopeKey(request);
        ActorRef actor = ActorRef.from(session, currentUserProvider.requireCurrentUser().username());
        ScopeChange change = administration.revoke(actor, userId, key, request.reason());
        return new OpsScopeChangeResponse(
                change == ScopeChange.CHANGED, queries.readUserOpsScope(session, userId));
    }

    private ScopeKey toScopeKey(OpsScopeMutationRequest request) {
        return switch (request.kind()) {
            case QUEUE -> {
                if (request.groupId() == null) {
                    throw new ValidationException(List.of(
                            new FieldError("groupId", "NOT_NULL", messages.get("support.group.api.groupId.required"))));
                }
                if (request.metricGroup() != null) {
                    throw new ValidationException(List.of(
                            new FieldError("metricGroup", "CONFLICT", messages.get("support.group.api.scopeConflict"))));
                }
                yield new QueueScope(request.groupId());
            }
            case METRIC -> {
                if (request.metricGroup() == null) {
                    throw new ValidationException(List.of(
                            new FieldError("metricGroup", "NOT_NULL", messages.get("support.group.api.metricGroup.required"))));
                }
                if (request.groupId() != null) {
                    throw new ValidationException(List.of(
                            new FieldError("groupId", "CONFLICT", messages.get("support.group.api.scopeConflict"))));
                }
                yield new MetricScope(request.metricGroup());
            }
        };
    }
}
