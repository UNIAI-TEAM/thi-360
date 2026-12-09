package vn.unicom.thi360.ai.application;

import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.ai.domain.ConnectionInput;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelListing;
import vn.unicom.thi360.ai.domain.ResolvedTarget;

@Service
public class ModelListingService {

    private final ConnectionProbeTargetResolver targetResolver;
    private final ModelGateway modelGateway;

    public ModelListingService(
            ConnectionProbeTargetResolver targetResolver,
            ModelGateway modelGateway) {
        this.targetResolver = Objects.requireNonNull(targetResolver);
        this.modelGateway = Objects.requireNonNull(modelGateway);
    }

    public ModelListing listModels(
            ConnectionRole role,
            Map<ConnectionRole, ConnectionInput> formInputs) {
        ResolvedTarget target = targetResolver.resolveForProbe(role, formInputs, false);
        return modelGateway.list(target);
    }
}
