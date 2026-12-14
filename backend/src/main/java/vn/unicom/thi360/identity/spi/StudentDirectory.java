package vn.unicom.thi360.identity.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface StudentDirectory {

    long countActiveStudents();

    List<UUID> activeStudentIdsAfter(UUID after, int limit);

    Set<UUID> retainActiveStudents(Collection<UUID> ids);

    List<StudentOption> searchActiveStudents(String query, int limit);

    Map<UUID, StudentOption> findStudents(Collection<UUID> ids);
}
