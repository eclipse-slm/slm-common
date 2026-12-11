package org.eclipse.slm.common.keycloak.config;

import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.UsersResource;
import org.keycloak.representations.idm.UserRepresentation;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link KeycloakAdminClient#getUserId} only returns a user with exactly the given name, also if Keycloak returns users
 * whose name only contains it ("max" and "maxi"). See {@link KeycloakAdminClientExactMatchIT} for the same against a
 * real Keycloak.
 */
class KeycloakAdminClientUserLookupTest {

    private final UserRepresentation max = user("id-max", "max");
    private final UserRepresentation maxi = user("id-maxi", "maxi");

    private UsersResource usersResource;
    private KeycloakAdminClient keycloakAdminClient;

    @BeforeEach
    void setUp() {
        usersResource = mock(UsersResource.class);
        var realmResource = mock(RealmResource.class);
        when(realmResource.users()).thenReturn(usersResource);
        var registration = mock(MultiTenantKeycloakRegistration.class);
        when(registration.getRealmResource(anyString())).thenReturn(realmResource);
        keycloakAdminClient = new KeycloakAdminClient(registration);
    }

    @Test
    void usesTheExactUsernameSearch() throws Exception {
        when(usersResource.searchByUsername("max", true)).thenReturn(List.of(max));

        assertThat(keycloakAdminClient.getUserId("max")).isEqualTo("id-max");
        verify(usersResource, never()).search(anyString());
    }

    @Test
    void picksTheUserWithExactlyThisNameAmongSubstringMatches() throws Exception {
        when(usersResource.searchByUsername(anyString(), eq(true))).thenReturn(List.of(maxi, max));

        assertThat(keycloakAdminClient.getUserId("max")).isEqualTo("id-max");
        assertThat(keycloakAdminClient.getUserId("MAXI")).isEqualTo("id-maxi");
    }

    @Test
    void doesNotReturnAUserWhoseNameOnlyContainsTheGivenOne() {
        when(usersResource.searchByUsername(anyString(), eq(true))).thenReturn(List.of(maxi));

        assertThatThrownBy(() -> keycloakAdminClient.getUserId("max"))
                .isInstanceOf(KeycloakUserNotFoundException.class);
    }

    @Test
    void blankUsernameIsNotFound() {
        assertThatThrownBy(() -> keycloakAdminClient.getUserId(""))
                .isInstanceOf(KeycloakUserNotFoundException.class);
        verify(usersResource, never()).searchByUsername(anyString(), eq(true));
    }

    private static UserRepresentation user(String id, String username) {
        var user = new UserRepresentation();
        user.setId(id);
        user.setUsername(username);
        return user;
    }
}
