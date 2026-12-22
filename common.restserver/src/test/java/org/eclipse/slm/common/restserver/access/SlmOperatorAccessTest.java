package org.eclipse.slm.common.restserver.access;

import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SlmOperatorAccessTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SlmOperatorAccessAutoConfiguration.class))
            .withUserConfiguration(SecuredConfig.class);

    @AfterEach
    void reset() {
        SecurityContextHolder.clearContext();
        SlmOperatorAccess.configureAgentClients(List.of());
    }

    @Test
    void operatorsAndApiKeysMayStartJobs() {
        assertThat(SlmOperatorAccess.decide(user("ROLE_slm-user", "ROLE_slm-operator")))
                .isEqualTo(SlmOperatorAccess.Decision.ALLOWED);
        assertThat(SlmOperatorAccess.decide(user("API_KEY"))).isEqualTo(SlmOperatorAccess.Decision.ALLOWED);
    }

    @Test
    void personsWithoutOperatorRoleMayNot() {
        assertThat(SlmOperatorAccess.decide(user("ROLE_slm-user"))).isEqualTo(SlmOperatorAccess.Decision.NOT_OPERATOR);
        assertThat(SlmOperatorAccess.decide((Authentication) null)).isEqualTo(SlmOperatorAccess.Decision.NOT_OPERATOR);
    }

    @Test
    void agentsAndDevicesNeverEvenWithOperatorRole() {
        assertThat(SlmOperatorAccess.decide(user("ROLE_slm-operator", "ROLE_slm-agent")))
                .isEqualTo(SlmOperatorAccess.Decision.AGENT_OR_DEVICE);
        assertThat(SlmOperatorAccess.decide(user("ROLE_slm-operator", "ROLE_slm-device", "API_KEY")))
                .isEqualTo(SlmOperatorAccess.Decision.AGENT_OR_DEVICE);
    }

    @Test
    void tokensOfConfiguredAgentClientsAreAgents() {
        var token = jwt("mcp-server", "ROLE_slm-operator");
        assertThat(SlmOperatorAccess.decide(token)).isEqualTo(SlmOperatorAccess.Decision.ALLOWED);
        SlmOperatorAccess.configureAgentClients(List.of(" mcp-server ", ""));
        assertThat(SlmOperatorAccess.decide(token)).isEqualTo(SlmOperatorAccess.Decision.AGENT_OR_DEVICE);
        assertThat(SlmOperatorAccess.decide(jwt("ui", "ROLE_slm-operator"))).isEqualTo(SlmOperatorAccess.Decision.ALLOWED);
    }

    @Test
    void realmRolesAloneFollowTheSameRule() {
        assertThat(SlmOperatorAccess.decide(Set.of("slm-user", "slm-operator")))
                .isEqualTo(SlmOperatorAccess.Decision.ALLOWED);
        assertThat(SlmOperatorAccess.decide(Set.of("slm-user", "slm-admin")))
                .isEqualTo(SlmOperatorAccess.Decision.NOT_OPERATOR);
        assertThat(SlmOperatorAccess.decide(Set.of("slm-operator", "slm-agent")))
                .isEqualTo(SlmOperatorAccess.Decision.AGENT_OR_DEVICE);
        assertThat(SlmOperatorAccess.decide(Set.of("slm-operator", "slm-device")))
                .isEqualTo(SlmOperatorAccess.Decision.AGENT_OR_DEVICE);
        // an API key is an authority of a request, not a role somebody can have
        assertThat(SlmOperatorAccess.decide(Set.of("API_KEY"))).isEqualTo(SlmOperatorAccess.Decision.NOT_OPERATOR);
    }

    @Test
    void annotationUsesTheBeanAndItsAgentClients() {
        this.contextRunner.withPropertyValues("change-management.agent-clients=mcp-server").run(context -> {
            var service = context.getBean(SecuredService.class);

            SecurityContextHolder.getContext().setAuthentication(user("ROLE_slm-operator"));
            assertThat(service.startJob()).isEqualTo("started");

            SecurityContextHolder.getContext().setAuthentication(user("ROLE_slm-user"));
            assertThatThrownBy(service::startJob).isInstanceOf(AccessDeniedException.class);

            SecurityContextHolder.getContext().setAuthentication(jwt("mcp-server", "ROLE_slm-operator"));
            assertThatThrownBy(service::startJob).isInstanceOf(AccessDeniedException.class);
        });
    }

    private static Authentication user(String... authorities) {
        var token = new TestingAuthenticationToken("user", "n/a", AuthorityUtils.createAuthorityList(authorities));
        token.setAuthenticated(true);
        return token;
    }

    private static Authentication jwt(String azp, String... authorities) {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").claim("azp", azp).subject("s")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(authorities));
    }

    @Configuration
    @EnableMethodSecurity
    static class SecuredConfig {
        @Bean
        SecuredService securedService() {
            return new SecuredService();
        }
    }

    static class SecuredService {
        @AuthorizedAsSlmOperator
        public String startJob() {
            return "started";
        }
    }
}
