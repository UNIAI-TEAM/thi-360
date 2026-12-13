package vn.unicom.thi360.identity.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.identity.spi.StudentOption;

@Repository
public class JdbcStudentDirectory implements StudentDirectory {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcStudentDirectory(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public long countActiveStudents() {
        return 0L;
    }

    @Override
    public List<UUID> activeStudentIdsAfter(UUID after, int limit) {
        return List.of();
    }

    @Override
    public Set<UUID> retainActiveStudents(Collection<UUID> ids) {
        return Set.of();
    }

    @Override
    public List<StudentOption> searchActiveStudents(String query, int limit) {
        return List.of();
    }

    @Override
    public Map<UUID, StudentOption> findStudents(Collection<UUID> ids) {
        return Map.of();
    }
}
