package vn.unicom.thi360.questionbank.application;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup;

@Service
public class QuestionLevelLookupAdapter implements QuestionLevelLookup {

    private static final String QUESTION_LEVEL_GROUP = "QUESTION_LEVEL";

    private final JdbcTemplate jdbc;
    private final CatalogLookup catalogLookup;

    public QuestionLevelLookupAdapter(JdbcTemplate jdbc, CatalogLookup catalogLookup) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.catalogLookup = Objects.requireNonNull(catalogLookup);
    }

    @Override
    public Map<UUID, LevelRef> levels(Set<UUID> questionIds) {
        if (questionIds == null || questionIds.isEmpty()) {
            return Map.of();
        }
        UUID[] idArray = new UUID[questionIds.size()];
        int count = 0;
        for (UUID id : questionIds) {
            if (id != null) {
                idArray[count++] = id;
            }
        }
        if (count == 0) {
            return Map.of();
        }
        UUID[] compactIds = count == idArray.length ? idArray : Arrays.copyOf(idArray, count);

        Map<UUID, UUID> levelItemIdByQuestion = new HashMap<>();
        jdbc.query(
                """
                SELECT q.id, COALESCE(q.level_item_id, p.level_item_id) AS effective_level_item_id
                FROM unnest(?::uuid[]) AS req(id)
                JOIN questionbank.question q ON q.id = req.id
                LEFT JOIN questionbank.question p ON p.id = q.parent_id
                WHERE q.level_item_id IS NOT NULL OR p.level_item_id IS NOT NULL
                """,
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", compactIds)),
                rs -> {
                    UUID levelItemId = rs.getObject("effective_level_item_id", UUID.class);
                    if (levelItemId != null) {
                        levelItemIdByQuestion.put(rs.getObject("id", UUID.class), levelItemId);
                    }
                });

        if (levelItemIdByQuestion.isEmpty()) {
            return Map.of();
        }

        Map<UUID, LevelRef> levelByItemId = loadLevelCatalog();
        if (levelByItemId.isEmpty()) {
            return Map.of();
        }

        Map<UUID, LevelRef> result = new HashMap<>(levelItemIdByQuestion.size() * 2);
        levelItemIdByQuestion.forEach((questionId, levelItemId) -> {
            LevelRef ref = levelByItemId.get(levelItemId);
            if (ref != null) {
                result.put(questionId, ref);
            }
        });
        return Map.copyOf(result);
    }

    private Map<UUID, LevelRef> loadLevelCatalog() {
        Map<UUID, LevelRef> map = new HashMap<>();
        for (CatalogItemView item : catalogLookup.listGroupItems(QUESTION_LEVEL_GROUP)) {
            if (item.code() == null || item.code().isBlank()) {
                continue;
            }
            String code = item.code().trim().toUpperCase(Locale.ROOT);
            String nameVi = item.nameVi() != null ? item.nameVi() : code;
            String nameEn = item.nameEn() != null ? item.nameEn() : nameVi;
            map.put(item.id(), new LevelRef(item.id(), code, nameVi, nameEn));
        }
        return map;
    }
}
