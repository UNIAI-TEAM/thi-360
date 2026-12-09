package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.CalledApi;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;

public interface ProviderAdapter {

    CalledApi calledApi();

    CallOutcome execute(
            RestClient restClient,
            ObjectMapper objectMapper,
            ResolvedTarget target,
            ModelRequest request);
}
