package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowCallbackHandler;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.exam.spi.PublishedExamPort.VersionKey;

class PublishedExamReaderPartNamesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void loadPartNamesUsesSingleBatchQuerySortsByOrderAndFallsBackToLatestServing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PublishedExamReader reader = new PublishedExamReader(
                jdbc, mapper, mock(CatalogLookup.class), mock(ExamCoverService.class));

        UUID examExact = UUID.randomUUID();
        UUID examFallback = UUID.randomUUID();
        UUID examDraftOnly = UUID.randomUUID();

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            // Rows arrive ordered by exam_id, version_no DESC (as SQL specifies)
            handler.processRow(mockRow(examExact, 2, "SERVING", "PUBLISHED",
                    "{\"parts\":[{\"order\":2,\"name\":\"  Trắc nghiệm bắt buộc \"}]}"));
            handler.processRow(mockRow(examExact, 1, "SUPERSEDED", "PUBLISHED",
                    "{\"parts\":[{\"order\":2,\"name\":\"Trắc nghiệm bắt buộc\"},{\"order\":1,\"name\":\"Tự luận Ngữ văn\"},{\"order\":3,\"name\":\"   \"}]}"));
            handler.processRow(mockRow(examFallback, 3, "SERVING", "PUBLISHED",
                    "{\"parts\":[{\"order\":1,\"name\":\"Toán học và xử lí số liệu\"}]}"));
            handler.processRow(mockRow(examDraftOnly, 1, "SERVING", "DRAFT",
                    "{\"parts\":[{\"order\":1,\"name\":\"Nháp không hiện\"}]}"));
            return null;
        }).when(jdbc).query(anyString(), any(PreparedStatementSetter.class), any(RowCallbackHandler.class));

        VersionKey exactKey = new VersionKey(examExact, 1);
        VersionKey missingVersionFallbackKey = new VersionKey(examFallback, 99);
        VersionKey zeroVersionFallbackKey = new VersionKey(examFallback, 0);
        VersionKey draftFallbackKey = new VersionKey(examDraftOnly, 0);

        Map<VersionKey, String> result = reader.loadPartNames(List.of(
                exactKey, missingVersionFallbackKey, zeroVersionFallbackKey, draftFallbackKey));

        assertThat(result).containsEntry(exactKey, "Tự luận Ngữ văn, Trắc nghiệm bắt buộc");
        assertThat(result).containsEntry(missingVersionFallbackKey, "Toán học và xử lí số liệu");
        assertThat(result).containsEntry(zeroVersionFallbackKey, "Toán học và xử lí số liệu");
        assertThat(result).doesNotContainKey(draftFallbackKey);

        verify(jdbc, times(1)).query(anyString(), any(PreparedStatementSetter.class), any(RowCallbackHandler.class));
    }

    @Test
    void loadPartNamesReturnsEmptyWithoutQueryWhenNoKeys() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PublishedExamReader reader = new PublishedExamReader(
                jdbc, mapper, mock(CatalogLookup.class), mock(ExamCoverService.class));

        assertThat(reader.loadPartNames(List.of())).isEmpty();
        assertThat(reader.loadPartNames(null)).isEmpty();
        verifyNoInteractions(jdbc);
    }

    private static ResultSet mockRow(UUID examId, int versionNo, String state, String examStatus, String partsJson)
            throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject(1, UUID.class)).thenReturn(examId);
        when(rs.getInt(2)).thenReturn(versionNo);
        when(rs.getString(3)).thenReturn(state);
        when(rs.getString(4)).thenReturn(examStatus);
        when(rs.getString(5)).thenReturn(partsJson);
        return rs;
    }
}
