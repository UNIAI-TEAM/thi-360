package vn.unicom.thi360.realtime.testsupport;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import vn.unicom.thi360.realtime.publish.SignalDropFilter;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.testapi.TestApiController;
import vn.unicom.thi360.shared.testapi.TestApiPaths;

@TestApiController
@Hidden
@RequestMapping(
        value = TestApiPaths.PREFIX + "/realtime",
        produces = MediaType.APPLICATION_JSON_VALUE)
public class RealtimeTestController {

    private final SignalDropFilter dropFilter;

    public RealtimeTestController(SignalDropFilter dropFilter) {
        this.dropFilter = Objects.requireNonNull(dropFilter, "dropFilter must not be null");
    }

    public record DropRequest(@NotBlank String topic, @Min(0) int count) {}

    public record DropResponse(String topic, int remaining) {}

    @PostMapping("/drop")
    public DropResponse drop(@Valid @RequestBody DropRequest request) {
        Topic topic = Topic.fromWireName(request.topic())
                .orElseThrow(() -> new ValidationException("Unknown realtime topic: " + request.topic()));
        int remaining = dropFilter.dropNext(topic, request.count());
        return new DropResponse(topic.wireName(), remaining);
    }
}
