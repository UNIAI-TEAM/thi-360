package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.StudentDirectory;
import vn.unicom.thi360.identity.spi.StudentOption;
import vn.unicom.thi360.notification.announcement.AnnouncementTestSupport;

class JdbcStudentDirectoryIT extends AbstractIntegrationTest {

    @Autowired
    private StudentDirectory studentDirectory;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> createdUsers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        AnnouncementTestSupport.cleanupUsers(jdbc, createdUsers);
        createdUsers.clear();
    }

    @Test
    void filtersActiveStudentsByRealmStatusDeletedAndManageRole() {
        String tag = "Dir" + UUID.randomUUID().toString().substring(0, 6);
        UUID active1 = track(AnnouncementTestSupport.insertUser(
                jdbc, "Nguyen " + tag + " An", tag.toLowerCase() + ".an@student.test", 2, false));
        UUID active2 = track(AnnouncementTestSupport.insertUser(
                jdbc, "Tran " + tag + " Binh", tag.toLowerCase() + ".binh@student.test", 2, false));
        UUID locked = track(AnnouncementTestSupport.insertUser(
                jdbc, "Le " + tag + " Khoa", tag.toLowerCase() + ".khoa@student.test", 3, false));
        UUID deleted = track(AnnouncementTestSupport.insertUser(
                jdbc, "Pham " + tag + " Xoa", tag.toLowerCase() + ".xoa@student.test", 2, true));
        UUID manager = track(AnnouncementTestSupport.insertUser(
                jdbc, "Hoang " + tag + " Admin", tag.toLowerCase() + ".admin@student.test", 2, false));
        AnnouncementTestSupport.assignManageRole(jdbc, manager);

        Set<UUID> retained = studentDirectory.retainActiveStudents(
                List.of(active1, active2, locked, deleted, manager, UUID.randomUUID()));
        assertThat(retained).containsExactlyInAnyOrder(active1, active2);

        long totalActive = studentDirectory.countActiveStudents();
        List<UUID> keysetAll = new ArrayList<>();
        UUID cursor = null;
        while (true) {
            List<UUID> page = studentDirectory.activeStudentIdsAfter(cursor, 2);
            if (page.isEmpty()) {
                break;
            }
            keysetAll.addAll(page);
            cursor = page.getLast();
            if (page.size() < 2) {
                break;
            }
        }
        assertThat(keysetAll).hasSize((int) totalActive);
        assertThat(new HashSet<>(keysetAll)).hasSize(keysetAll.size());
        assertThat(keysetAll).contains(active1, active2);
        assertThat(keysetAll).doesNotContain(locked, deleted, manager);

        List<StudentOption> byName = studentDirectory.searchActiveStudents(tag + " An", 20);
        assertThat(byName).extracting(StudentOption::userId).containsExactly(active1);

        List<StudentOption> byEmail = studentDirectory.searchActiveStudents(tag.toUpperCase() + ".BINH@", 20);
        assertThat(byEmail).extracting(StudentOption::userId).containsExactly(active2);

        List<StudentOption> byTag = studentDirectory.searchActiveStudents(tag, 20);
        assertThat(byTag).extracting(StudentOption::userId).containsExactlyInAnyOrder(active1, active2);

        String updatedEmail = "updated." + tag.toLowerCase() + "@student.test";
        jdbc.update("""
                UPDATE identity.user_account
                SET email = ?, email_normalized = ?, updated_at = ?
                WHERE id = ?
                """, updatedEmail, updatedEmail.toLowerCase(), Timestamp.from(Instant.now()), active1);

        Map<UUID, StudentOption> found = studentDirectory.findStudents(List.of(active1, locked));
        assertThat(found).containsKeys(active1, locked);
        assertThat(found.get(active1).email()).isEqualTo(updatedEmail);
        assertThat(found.get(locked).fullName()).contains(tag + " Khoa");
    }

    private UUID track(UUID id) {
        createdUsers.add(id);
        return id;
    }
}
