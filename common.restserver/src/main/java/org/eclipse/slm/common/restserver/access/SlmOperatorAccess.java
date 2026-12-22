package org.eclipse.slm.common.restserver.access;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The one rule for who may start jobs on targets (deploy, update, install a capability, create a cluster, ...):
 * <ul>
 *     <li>agents ({@code slm-agent}), devices ({@code slm-device}) and tokens of configured agent clients never, whatever
 *     other roles they have (deny wins);</li>
 *     <li>requests with an API key always;</li>
 *     <li>everybody else needs the role {@code slm-operator}.</li>
 * </ul>
 * Agent clients are OAuth clients through which agents act (property {@code change-management.agent-clients},
 * environment variable {@code CHANGE_MANAGEMENT_AGENT_CLIENTS}, comma separated, default none): a token whose authorized
 * party ({@code azp}) is one of them counts as an agent even if it carries the roles of a person, e.g. a token that an
 * agent gateway got by token exchange on behalf of a user.
 * <p>
 * Registered as bean {@code slmOperatorAccess} by {@link SlmOperatorAccessAutoConfiguration}; used by
 * {@link org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmOperator}. The static methods can be used without
 * the bean (the agent clients are then those of the last created bean, or none).
 */
public class SlmOperatorAccess {

    private static volatile Set<String> agentClients = Set.of();

    public SlmOperatorAccess(List<String> configuredAgentClients) {
        configureAgentClients(configuredAgentClients);
    }

    /** Sets the agent clients (also for tests). */
    public static void configureAgentClients(List<String> configured) {
        agentClients = configured == null ? Set.of() : configured.stream()
                .filter(client -> client != null)
                .map(String::trim)
                .filter(client -> !client.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Bean method for {@code @PreAuthorize}: whether the caller may start jobs on targets. */
    public boolean mayStartJobs(Authentication authentication) {
        return decide(authentication) == Decision.ALLOWED;
    }

    /**
     * Decision for an authenticated caller. {@code null} (no authentication) is {@link Decision#NOT_OPERATOR}: internal
     * calls without authentication have to be recognised by the caller of this method.
     */
    public static Decision decide(Authentication authentication) {
        if (authentication == null) {
            return Decision.NOT_OPERATOR;
        }
        if (isAgentClient(authentication)) {
            return Decision.AGENT_OR_DEVICE;
        }
        var authorities = authorities(authentication);
        var byRoles = decide(authorities.stream().filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring("ROLE_".length())).collect(Collectors.toSet()));
        return byRoles == Decision.NOT_OPERATOR && authorities.contains(SlmRoles.API_KEY_AUTHORITY)
                ? Decision.ALLOWED : byRoles;
    }

    /**
     * The same rule for a user whose token is not available, e.g. at the start of a job that waited: by the current
     * realm roles (without prefix {@code ROLE_}). Cannot tell agent clients, which are a property of the token.
     */
    public static Decision decide(Set<String> realmRoles) {
        if (realmRoles.contains(SlmRoles.AGENT) || realmRoles.contains(SlmRoles.DEVICE)) {
            return Decision.AGENT_OR_DEVICE;
        }
        return realmRoles.contains(SlmRoles.OPERATOR) ? Decision.ALLOWED : Decision.NOT_OPERATOR;
    }

    /** Whether the token was issued to one of the configured agent clients ({@code azp}). */
    public static boolean isAgentClient(Authentication authentication) {
        if (!(authentication instanceof AbstractOAuth2TokenAuthenticationToken<?> token)) {
            return false;
        }
        var azp = token.getTokenAttributes().get("azp");
        return azp instanceof String client && agentClients.contains(client);
    }

    /** Whether the caller has the role {@code slm-admin}. */
    public static boolean isAdmin(Authentication authentication) {
        return authentication != null && authorities(authentication).contains("ROLE_" + SlmRoles.ADMIN);
    }

    private static Set<String> authorities(Authentication authentication) {
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    public enum Decision {
        /** May start jobs. */
        ALLOWED,
        /** Agent, device or agent client: never starts jobs itself, proposes a change request instead. */
        AGENT_OR_DEVICE,
        /** Lacks the role {@code slm-operator}. */
        NOT_OPERATOR
    }
}
