package vn.unicom.thi360.questionbank.spi;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface QuestionLevelLookup {

    record LevelRef(UUID itemId, String code, String nameVi, String nameEn) {}

    Map<UUID, LevelRef> levels(Set<UUID> questionIds);
}
