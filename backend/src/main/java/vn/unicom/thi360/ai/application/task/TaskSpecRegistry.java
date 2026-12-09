package vn.unicom.thi360.ai.application.task;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.domain.TaskFeature;

@Component
public class TaskSpecRegistry {

    private final Map<TaskFeature, TaskSpec<?, ?>> specs = new ConcurrentHashMap<>();

    public TaskSpecRegistry(List<TaskSpec<?, ?>> initialSpecs) {
        if (initialSpecs != null) {
            for (TaskSpec<?, ?> spec : initialSpecs) {
                register(spec);
            }
        }
    }

    public void register(TaskSpec<?, ?> spec) {
        Objects.requireNonNull(spec, "spec must not be null");
        specs.put(spec.feature(), spec);
    }

    public void unregister(TaskFeature feature) {
        if (feature != null) {
            specs.remove(feature);
        }
    }

    public Optional<TaskSpec<?, ?>> find(TaskFeature feature) {
        return Optional.ofNullable(specs.get(feature));
    }
}
