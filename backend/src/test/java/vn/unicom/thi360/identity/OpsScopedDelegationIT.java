package vn.unicom.thi360.identity;

import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.unicom.thi360.identity.spi.OperationsDelegationReader.Action.APPROVE_SCORE_CORRECTION;
import static vn.unicom.thi360.identity.spi.OperationsDelegationReader.Action.MANAGE_EVIDENCE_HOLD;
import static vn.unicom.thi360.identity.spi.OperationsDelegationReader.Action.READ_HELD_EVIDENCE;
import static vn.unicom.thi360.identity.spi.OperationsDelegationReader.Action.VERIFY_REFUND_CREDIT;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.application.delegation.OperationsDelegations;
import vn.unicom.thi360.identity.application.delegation.OperationsDelegations.Grant;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Action;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Principal;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Receipt;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.Scope;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;

@Import(OpsScopedDelegationIT.Consumer.class)
class OpsScopedDelegationIT extends OperationsAccessFixture {
    private static final String PATH = "/api/v1/__delegation-fixture";
    @Autowired Consumer consumer;
    @Autowired ObjectMapper json;
    @Autowired OperationsDelegationReader reader;
    private Cookie platform;
    private Principal issuer;

    @DynamicPropertySource
    static void configureGrantor(DynamicPropertyRegistry registry) {
        String prefix = "thi360.identity.operations.delegation.grantors[0].";
        registry.add(prefix + "realm", () -> "MASTER");
        registry.add(prefix + "id", () -> KEYCLOAK.getKeycloakAdminClient().realm("master")
                .users().searchByUsername("platform", true).getFirst().getId());
    }

    @BeforeEach
    void loginGrantor() throws Exception {
        platform = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("identifier", "platform", "password", TEST_PLATFORM_PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        issuer = new Principal(Realm.MASTER, UUID.fromString(JWTParser.parse(platform.getValue())
                .getJWTClaimsSet().getSubject()));
    }

    @Test
    void onlyTheConfiguredGrantorCanChangeTheLedgerAndBothTransitionsAreAuditedOnce() throws Exception {
        Actor accountant = actor("ORDER.REFUND", "USER.ASSIGN");
        Scope scope = scope(VERIFY_REFUND_CREDIT);
        Grant grant = mandate(principal(accountant), scope);
        issue(accountant.cookie(), grant).andExpect(status().isForbidden());
        issue(platform, mandate(issuer, scope)).andExpect(status().isForbidden());
        issue(platform, mandate(new Principal(Realm.MASTER, accountant.id()), scope)).andExpect(status().isForbidden());
        check(accountant.cookie(), scope).andExpect(status().isForbidden());
        long before = access.scopeVersion(accountant.session());
        issue(platform, grant).andExpect(status().isOk());
        issue(platform, grant).andExpect(status().isOk());
        assertThat(access.scopeVersion(accountant.session())).isEqualTo(before + 1);
        assertThat(receipt(accountant, scope).delegationId()).isEqualTo(grant.id());
        revoke(accountant.cookie(), grant.id(), randomUUID()).andExpect(status().isForbidden());
        check(accountant.cookie(), scope).andExpect(status().isOk());
        UUID basis = randomUUID();
        revoke(platform, grant.id(), basis).andExpect(status().isOk());
        revoke(platform, grant.id(), basis).andExpect(status().isOk());
        check(accountant.cookie(), scope).andExpect(status().isForbidden());
        assertThat(access.scopeVersion(accountant.session())).isEqualTo(before + 2);
        assertThat(jdbc.queryForMap("""
                SELECT version, grantor_id, grantor_realm, basis_id, revoker_id, revoker_realm, revocation_basis_id
                FROM identity.ops_delegation WHERE id = ?
                """, grant.id())).containsExactlyInAnyOrderEntriesOf(Map.of("version", 2L,
                "grantor_id", issuer.id(), "grantor_realm", "MASTER", "basis_id", grant.basisId(),
                "revoker_id", issuer.id(), "revoker_realm", "MASTER", "revocation_basis_id", basis));
        assertThat(jdbc.queryForList("""
                SELECT payload->>'action' FROM shared.outbox_event WHERE topic = 'audit'
                AND payload->>'targetId' = ? AND payload->>'actorId' = ?
                """, String.class, grant.id().toString(), issuer.id().toString()))
                .containsExactlyInAnyOrder("OPS_DELEGATION_GRANTED", "OPS_DELEGATION_REVOKED");
    }

    @Test
    void refundVerificationRequiresTheExactCaseSourceRevisionItemsOwnerAndLiveBit() throws Exception {
        Actor accountant = actor("ORDER.REFUND");
        Actor other = actor(Arrays.stream(Permission.values()).map(Permission::code).toArray(String[]::new));
        Scope scope = scope(VERIFY_REFUND_CREDIT);
        check(accountant.cookie(), scope).andExpect(status().isForbidden());
        issue(platform, mandate(principal(accountant), scope)).andExpect(status().isOk());
        Receipt receipt = receipt(accountant, scope);
        for (Scope wrong : Set.of(
                new Scope(scope.action(), randomUUID(), scope.sourceId(), 3, scope.itemIds(), null),
                new Scope(scope.action(), scope.caseId(), randomUUID(), 3, scope.itemIds(), null),
                new Scope(scope.action(), scope.caseId(), scope.sourceId(), 4, scope.itemIds(), null),
                new Scope(scope.action(), scope.caseId(), scope.sourceId(), 3, Set.of(randomUUID()), null))) {
            check(accountant.cookie(), wrong).andExpect(status().isForbidden());
        }
        check(other.cookie(), scope).andExpect(status().isForbidden());
        issue(platform, mandate(principal(other), scope)).andExpect(status().isOk());
        check(other.cookie(), new Scope(scope.action(), randomUUID(), scope.sourceId(), scope.revision(),
                scope.itemIds(), null)).andExpect(status().isForbidden());
        check(platform, scope).andExpect(status().isForbidden());
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id = ?
                AND permission_id = (SELECT id FROM identity.permission WHERE code = 'ORDER.REFUND')
                """, accountant.role());
        check(accountant.cookie(), scope).andExpect(status().isForbidden());
        assertThatThrownBy(() -> reader.recheck(receipt, scope)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void scoreApprovalIsIndependentAndPinnedAcrossReissueAndSessionRemoval() throws Exception {
        Actor maker = actor("GRADING.MODIFY");
        Actor checker = actor("GRADING.MODIFY");
        Scope scope = new Scope(APPROVE_SCORE_CORRECTION, randomUUID(), randomUUID(), 2,
                Set.of(randomUUID(), randomUUID()), principal(maker));
        issue(platform, mandate(principal(maker), scope)).andExpect(status().isForbidden());
        Grant grant = mandate(principal(checker), scope);
        issue(platform, grant).andExpect(status().isOk());
        check(maker.cookie(), scope).andExpect(status().isForbidden());
        check(platform, scope).andExpect(status().isForbidden());
        Receipt approval = receipt(checker, scope);
        reader.recheck(approval, scope);
        Scope subset = new Scope(scope.action(), scope.caseId(), scope.sourceId(), scope.revision(),
                Set.of(scope.itemIds().iterator().next()), scope.maker());
        check(checker.cookie(), subset).andExpect(status().isForbidden());
        assertThatThrownBy(() -> reader.recheck(approval, subset)).isInstanceOf(ForbiddenException.class);
        revoke(platform, grant.id(), randomUUID()).andExpect(status().isOk());
        check(checker.cookie(), scope).andExpect(status().isForbidden());
        issue(platform, mandate(principal(checker), scope)).andExpect(status().isOk());
        Receipt newApproval = receipt(checker, scope);
        assertThatThrownBy(() -> reader.recheck(approval, scope)).isInstanceOf(ForbiddenException.class);
        sessions.deleteSession(checker.session().sessionId());
        assertThatThrownBy(() -> reader.recheck(newApproval, scope)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void holdingAnItemAndReadingItHaveIndependentMandatesAndValidityWindows() throws Exception {
        Actor custodian = actor("SUPPORT.VIEW", "SUPPORT.MODIFY");
        Scope hold = scope(MANAGE_EVIDENCE_HOLD);
        Scope read = new Scope(READ_HELD_EVIDENCE, hold.caseId(), hold.sourceId(), hold.revision(), hold.itemIds(), null);
        for (Scope scope : Set.of(hold, read)) {
            check(custodian.cookie(), scope).andExpect(status().isForbidden());
            check(platform, scope).andExpect(status().isForbidden());
        }
        Grant holdGrant = mandate(principal(custodian), hold);
        issue(platform, holdGrant).andExpect(status().isOk());
        check(custodian.cookie(), hold).andExpect(status().isOk());
        check(custodian.cookie(), read).andExpect(status().isForbidden());
        Instant now = Instant.now();
        for (Instant start : Set.of(now.plusSeconds(3600), now.minusSeconds(3600))) {
            issue(platform, new Grant(randomUUID(), principal(custodian), read, start, start.plusSeconds(60),
                    randomUUID())).andExpect(status().isOk());
            check(custodian.cookie(), read).andExpect(status().isForbidden());
        }
        Grant readGrant = mandate(principal(custodian), read);
        issue(platform, readGrant).andExpect(status().isOk());
        revoke(platform, holdGrant.id(), randomUUID()).andExpect(status().isOk());
        check(custodian.cookie(), hold).andExpect(status().isForbidden());
        check(custodian.cookie(), read).andExpect(status().isOk());
        revoke(platform, readGrant.id(), randomUUID()).andExpect(status().isOk());
        check(custodian.cookie(), read).andExpect(status().isForbidden());
    }

    private static Principal principal(Actor actor) {
        return new Principal(actor.session().realm(), actor.id());
    }

    private static Scope scope(Action action) {
        return new Scope(action, randomUUID(), randomUUID(), 3, Set.of(randomUUID()), null);
    }

    private static Grant mandate(Principal owner, Scope scope) {
        Instant now = Instant.now();
        return new Grant(randomUUID(), owner, scope, now.minusSeconds(60), now.plusSeconds(3600), randomUUID());
    }

    private ResultActions issue(Cookie caller, Grant grant) throws Exception {
        return mockMvc.perform(post(PATH + "/grant").header(HttpHeaders.AUTHORIZATION, "Bearer " + caller.getValue())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(grant)));
    }

    private ResultActions revoke(Cookie caller, UUID id, UUID basis) throws Exception {
        return mockMvc.perform(post(PATH + "/{id}/revoke/{basis}", id, basis)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + caller.getValue()));
    }

    private ResultActions check(Cookie caller, Scope scope) throws Exception {
        UUID key = randomUUID();
        consumer.scopes.put(key, scope);
        return mockMvc.perform(get(PATH + "/{key}", key).cookie(caller));
    }

    private Receipt receipt(Actor actor, Scope scope) throws Exception {
        String key = check(actor.cookie(), scope).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return consumer.receipts.get(json.readValue(key, UUID.class));
    }

    @TestComponent
    @RestController
    static class Consumer {
        final Map<UUID, Scope> scopes = new ConcurrentHashMap<>();
        final Map<UUID, Receipt> receipts = new ConcurrentHashMap<>();
        private final OperationsDelegationReader reader;
        private final OperationsDelegations commands;

        Consumer(OperationsDelegationReader reader, OperationsDelegations commands) {
            this.reader = reader;
            this.commands = commands;
        }

        @GetMapping(PATH + "/{key}")
        UUID check(@PathVariable UUID key) {
            receipts.put(key, reader.requireCurrent(scopes.get(key)));
            return key;
        }

        @PostMapping(PATH + "/grant")
        void grant(@RequestBody Grant grant) {
            commands.grant(grant);
        }

        @PostMapping(PATH + "/{id}/revoke/{basis}")
        void revoke(@PathVariable UUID id, @PathVariable UUID basis) {
            commands.revoke(id, basis);
        }
    }
}
