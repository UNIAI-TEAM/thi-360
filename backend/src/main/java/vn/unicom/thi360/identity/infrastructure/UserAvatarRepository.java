package vn.unicom.thi360.identity.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.unicom.thi360.identity.domain.UserAvatar;

public interface UserAvatarRepository extends JpaRepository<UserAvatar, UUID> {

    Optional<UserAvatar> findByAssetId(UUID assetId);

    Optional<UserAvatar> findByUserIdAndSourceId(UUID userId, UUID sourceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from UserAvatar a where a.userId = :userId")
    Optional<UserAvatar> findByUserIdForUpdate(@Param("userId") UUID userId);
}
