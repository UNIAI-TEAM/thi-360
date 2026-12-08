package vn.unicom.thi360.attempt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.commerce.payment.gateway.VnpayGateway;
import vn.unicom.thi360.commerce.refund.RefundReversalTraceIT;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;

@EnabledIfEnvironmentVariable(named="JOURNAL_PHASE",matches="paths")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties="server.address=127.0.0.1")
class JournalPathsBrowserIT extends CompensationTraceIT {
    @Autowired KeycloakIdentityClient identity;
    @MockitoSpyBean VnpayGateway gateway;
    @LocalServerPort int port;
    static final String ORIGIN=JournalBrowserProbe.origin();
    @DynamicPropertySource static void localReader(DynamicPropertyRegistry r){
        r.add("thi360.keycloak.url",()->ensureKeycloakStarted().getAuthServerUrl());
        r.add("thi360.security.admin-origins[0]",()->ORIGIN);
        r.add("spring.datasource.hikari.maximum-pool-size",()->10);
    }

    @Test void readRetainedCorrectionsAndCompensation() throws Exception {
        var comp=produceCompensation();
        RefundReversalTraceIT.withReversal(context.getAutowireCapableBeanFactory(),trace,(first,reversed)->{
            mutableClock.setAt(Instant.now());
            var password="Fixture!"+UUID.randomUUID();
            var viewer=JournalBrowserProbe.reader(jdbc,identity,password,"AUDIT.VIEW","ORDER.VIEW","ATTEMPT.VIEW","CLASS.VIEW","GRADING.VIEW");
            var rows=List.of(path("correctionForward",first,reversed),path("correctionReverse",reversed,first),
                    path("compensationForward",comp.forward(),comp.adjustment(),comp.grant()),
                    path("compensationReverse",comp.reverse(),comp.grant(),comp.adjustment(),comp.original()));
            JournalBrowserProbe.run(objectMapper,ORIGIN,port,Map.of("viewer",viewer,"password",password,"chain",rows));
        });
    }
    static Map<String,Object> path(String name,UUID event,UUID... targets){
        return Map.of("case",name,"eventId",event,"targets",List.of(targets));
    }
}
