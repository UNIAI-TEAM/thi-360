package vn.unicom.thi360.identity.infrastructure;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.identity.domain.RoleStatus;
import vn.unicom.thi360.identity.domain.UserRole;
import vn.unicom.thi360.identity.domain.UserRoleId;
import vn.unicom.thi360.shared.security.Access;

public interface UserRoleRepository extends JpaRepository<UserRole, UserRoleId> {

    @Query("SELECT ur.id.userId FROM UserRole ur WHERE ur.id.roleId = :roleId")
    List<UUID> findUserIdsByRoleId(@Param("roleId") UUID roleId);

    @Query("""
            SELECT CASE WHEN COUNT(ur) > 0 THEN true ELSE false END
            FROM UserRole ur
            JOIN Role r ON r.id = ur.id.roleId
            WHERE ur.id.userId = :userId
              AND r.status = :activeStatus
              AND r.access = :access
            """)
    boolean existsActiveRoleWithAccess(
            @Param("userId") UUID userId,
            @Param("activeStatus") RoleStatus activeStatus,
            @Param("access") Access access);

    @Query("""
            SELECT r.name
            FROM UserRole ur
            JOIN Role r ON r.id = ur.id.roleId
            WHERE ur.id.userId = :userId
              AND r.status = :activeStatus
            ORDER BY LOWER(r.name) ASC, r.code ASC
            """)
    List<String> findActiveRoleNamesByUserId(
            @Param("userId") UUID userId,
            @Param("activeStatus") RoleStatus activeStatus);

    List<UserRole> findAllByIdUserId(UUID userId);

    void deleteAllByIdUserId(UUID userId);
}
