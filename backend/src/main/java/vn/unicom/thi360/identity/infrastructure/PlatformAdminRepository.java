package vn.unicom.thi360.identity.infrastructure;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.identity.domain.PlatformAdmin;

public interface PlatformAdminRepository extends JpaRepository<PlatformAdmin, UUID> {

    List<PlatformAdmin> findAllByIdIn(Collection<UUID> ids);

    /** Tạo dòng quản trị nền tảng nếu chưa có (chưa đăng nhập lần nào qua API) rồi khóa dòng để sửa hồ sơ, ảnh. */
    @Modifying
    @Query(value = """
            INSERT INTO identity.platform_admin (id, username, created_at, updated_at)
            VALUES (:id, :username, :now, :now)
            ON CONFLICT (id) DO NOTHING
            """, nativeQuery = true)
    void insertIfAbsent(@Param("id") UUID id, @Param("username") String username, @Param("now") Instant now);
}
