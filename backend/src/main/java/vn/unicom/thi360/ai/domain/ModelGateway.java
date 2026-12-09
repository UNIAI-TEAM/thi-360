package vn.unicom.thi360.ai.domain;

import java.time.Duration;

public interface ModelGateway {

    CallOutcome call(ResolvedTarget target, ModelRequest request, Duration timeout);

    ModelListing list(ResolvedTarget target);
}
