package org.eclipse.slm.common.keycloak.config;

import java.util.Set;

/**
 * Current rights of a user in Keycloak, see {@link KeycloakAdminClient#getUserAccess}.
 *
 * @param realmRoles effective realm roles, including inherited ones
 * @param groupPaths full paths of the groups the user is a direct member of, like the claim {@code groups}
 */
public record KeycloakUserAccess(String userId, Set<String> realmRoles, Set<String> groupPaths) {

    public KeycloakUserAccess {
        realmRoles = Set.copyOf(realmRoles);
        groupPaths = Set.copyOf(groupPaths);
    }
}
