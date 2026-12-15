package vn.unicom.thi360.identity.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.security.RequirePermission;

@Tag(name = "Support Groups", description = "Quản trị nhóm hỗ trợ và thành viên")
@RestController
@RequestMapping("/api/v1/admin/support/groups")
public class SupportGroupAdminController {

    private final SupportGroupAdministration administration;
    private final OpsScopeQuerySupport queries;
    private final OperationsAccess access;

    public SupportGroupAdminController(
            SupportGroupAdministration administration,
            OpsScopeQuerySupport queries,
            OperationsAccess access) {
        this.administration = administration;
        this.queries = queries;
        this.access = access;
    }

    @GetMapping
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "listSupportGroups", summary = "Danh sách nhóm hỗ trợ")
    public List<SupportGroupView> listSupportGroups() {
        return queries.listSupportGroups();
    }

    @GetMapping("/{id}")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "getSupportGroup", summary = "Chi tiết một nhóm hỗ trợ")
    public SupportGroupView getSupportGroup(@PathVariable UUID id) {
        return queries.getSupportGroup(id);
    }

    @PostMapping
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "createSupportGroup", summary = "Tạo nhóm hỗ trợ mới")
    public ResponseEntity<SupportGroupView> createSupportGroup(
            @Valid @RequestBody CreateSupportGroupRequest request) {
        var session = requireLiveManage();
        SupportGroupRecord created = administration.create(request.nameVi(), request.nameEn());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(queries.findSupportGroupView(session, created.id()));
    }

    @PutMapping("/{id}")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "updateSupportGroup", summary = "Đổi tên nhóm hỗ trợ")
    public SupportGroupView updateSupportGroup(
            @PathVariable UUID id, @Valid @RequestBody UpdateSupportGroupRequest request) {
        var session = requireLiveManage();
        SupportGroupRecord updated = administration.rename(
                id, request.nameVi(), request.nameEn(), request.version());
        return queries.findSupportGroupView(session, updated.id());
    }

    @PostMapping("/{id}/suspend")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "suspendSupportGroup", summary = "Tạm ngưng nhóm hỗ trợ")
    public SupportGroupView suspendSupportGroup(
            @PathVariable UUID id, @Valid @RequestBody SupportGroupVersionRequest request) {
        var session = requireLiveManage();
        SupportGroupRecord updated = administration.suspend(id, request.version(), request.reason());
        return queries.findSupportGroupView(session, updated.id());
    }

    @PostMapping("/{id}/reopen")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "reopenSupportGroup", summary = "Mở lại nhóm hỗ trợ")
    public SupportGroupView reopenSupportGroup(
            @PathVariable UUID id, @Valid @RequestBody SupportGroupVersionRequest request) {
        var session = requireLiveManage();
        SupportGroupRecord updated = administration.reopen(id, request.version(), request.reason());
        return queries.findSupportGroupView(session, updated.id());
    }

    @PostMapping("/{id}/make-intake")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "makeIntakeSupportGroup", summary = "Đặt làm nhóm tiếp nhận")
    public SupportGroupView makeIntakeSupportGroup(
            @PathVariable UUID id, @Valid @RequestBody SupportGroupVersionRequest request) {
        var session = requireLiveManage();
        SupportGroupRecord updated = administration.makeIntake(id, request.version(), request.reason());
        return queries.findSupportGroupView(session, updated.id());
    }

    @GetMapping("/{id}/members")
    @RequirePermission(Permissions.SUPPORT_MANAGE)
    @Operation(operationId = "listSupportGroupMembers", summary = "Danh sách thành viên của nhóm hỗ trợ")
    public List<SupportGroupMemberView> listSupportGroupMembers(@PathVariable UUID id) {
        return queries.listMembers(id);
    }

    @GetMapping("/{id}/member-candidates")
    @RequirePermission({Permissions.USER_ASSIGN, Permissions.SUPPORT_VIEW})
    @Operation(operationId = "searchSupportGroupMemberCandidates", summary = "Tìm người dùng có thể thêm vào nhóm hỗ trợ")
    public List<MemberCandidate> searchSupportGroupMemberCandidates(
            @PathVariable UUID id, @RequestParam(required = false) String q) {
        return queries.searchMemberCandidates(id, q);
    }

    private OperationsAccess.Session requireLiveManage() {
        var session = access.currentSession();
        access.requirePermission(session, Permission.SUPPORT_MANAGE);
        return session;
    }
}
