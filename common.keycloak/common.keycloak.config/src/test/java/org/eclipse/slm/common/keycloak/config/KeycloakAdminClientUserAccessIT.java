package org.eclipse.slm.common.keycloak.config;

import jakarta.ws.rs.ProcessingException;
import org.eclipse.slm.common.keycloak.testing.KeycloakTestContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class KeycloakAdminClientUserAccessIT {

    @Container
    static KeycloakTestContainer keycloakContainer = new KeycloakTestContainer();

    private final MultiTenantKeycloakRegistration registration = mock(MultiTenantKeycloakRegistration.class);
    private final KeycloakAdminClient client = new KeycloakAdminClient(registration);
    private RealmResource realm;
    private String userId;
    private String groupId;

    @BeforeEach
    void setUp() {
        realm = keycloakContainer.getKeycloakAdminClient().realm(KeycloakTestContainer.TEST_REALM);
        when(registration.getRealmResource(anyString())).thenReturn(realm);
        for (var name : List.of("access-direct", "access-group", "access-composite")) {
            realm.roles().create(new RoleRepresentation(name, "", false));
        }
        realm.roles().get("access-direct").addComposites(List.of(role("access-composite")));

        var group = new GroupRepresentation();
        group.setName("access-test");
        try (var response = realm.groups().add(group)) {
            groupId = CreatedResponseUtil.getCreatedId(response);
        }
        realm.groups().group(groupId).roles().realmLevel().add(List.of(role("access-group")));

        var user = new UserRepresentation();
        user.setUsername("access-user");
        user.setEnabled(true);
        try (var response = realm.users().create(user)) {
            userId = CreatedResponseUtil.getCreatedId(response);
        }
        realm.users().get(userId).roles().realmLevel().add(List.of(role("access-direct")));
        realm.users().get(userId).joinGroup(groupId);
    }

    @AfterEach
    void tearDown() {
        realm.users().get(userId).remove();
        realm.groups().group(groupId).remove();
        List.of("access-direct", "access-group", "access-composite").forEach(name -> realm.roles().deleteRole(name));
    }

    private RoleRepresentation role(String name) {
        return realm.roles().get(name).toRepresentation();
    }

    @Test
    void containsDirectInheritedAndGroupRolesAndTheGroups() {
        var access = client.getUserAccess(userId).orElseThrow();

        assertThat(access.realmRoles()).contains("access-direct", "access-composite", "access-group");
        assertThat(access.groupPaths()).contains("/access-test");
    }

    @Test
    void reflectsRevokedRolesAndGroups() {
        realm.users().get(userId).roles().realmLevel().remove(List.of(role("access-direct")));
        realm.users().get(userId).leaveGroup(groupId);

        var access = client.getUserAccess(userId).orElseThrow();

        assertThat(access.realmRoles()).doesNotContain("access-direct", "access-composite", "access-group");
        assertThat(access.groupPaths()).doesNotContain("/access-test");
    }

    @Test
    void disabledAndUnknownUsersHaveNoAccess() {
        var user = realm.users().get(userId).toRepresentation();
        user.setEnabled(false);
        realm.users().get(userId).update(user);

        assertThat(client.getUserAccess(userId)).isEmpty();
        assertThat(client.getUserAccess(UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    void unreachableKeycloakIsAnErrorAndNotMissingAccess() {
        when(registration.getRealmResource(anyString())).thenThrow(new ProcessingException("connection refused"));

        assertThatThrownBy(() -> client.getUserAccess(userId)).isInstanceOf(ProcessingException.class);
    }
}
