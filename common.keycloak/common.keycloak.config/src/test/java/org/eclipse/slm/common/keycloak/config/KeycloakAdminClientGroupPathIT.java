package org.eclipse.slm.common.keycloak.config;

import org.eclipse.slm.common.keycloak.testing.KeycloakTestContainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class KeycloakAdminClientGroupPathIT {

    @Container
    static KeycloakTestContainer keycloakContainer = new KeycloakTestContainer();

    private KeycloakAdminClient keycloakAdminClient;

    @BeforeEach
    void setUp() {
        var registration = mock(MultiTenantKeycloakRegistration.class);
        when(registration.getRealmResource(KeycloakTestContainer.TEST_REALM))
                .thenReturn(keycloakContainer.getKeycloakAdminClient().realm(KeycloakTestContainer.TEST_REALM));
        keycloakAdminClient = new KeycloakAdminClient(registration);
    }

    @Test
    void membersOfSubGroupAreFoundByPath() {
        var userIds = keycloakAdminClient.getUserIdsByGroupPath(
                KeycloakTestContainer.TEST_REALM, KeycloakTestContainer.TEST_USER1_GROUP_ID);

        assertThat(userIds).containsExactly(KeycloakTestContainer.TEST_USER1_ID);
    }

    @Test
    void unknownGroupPathHasNoMembers() {
        var userIds = keycloakAdminClient.getUserIdsByGroupPath(
                KeycloakTestContainer.TEST_REALM, "/users/00000000-0000-0000-0000-000000000000");

        assertThat(userIds).isEmpty();
    }
}
