package org.eclipse.slm.common.keycloak.config;

import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakGroupNotFoundException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserNotFoundException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserRuntimeException;
import org.eclipse.slm.common.keycloak.testing.KeycloakTestContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Users and groups are looked up by their exact name: the searches of Keycloak also match names that only contain the
 * given one ("max" finds "maxi").
 */
@Testcontainers
class KeycloakAdminClientExactMatchIT {

    @Container
    static KeycloakTestContainer keycloakContainer = new KeycloakTestContainer();

    private static final String REALM = KeycloakTestContainer.TEST_REALM;

    private RealmResource realmResource;
    private KeycloakAdminClient keycloakAdminClient;
    private final List<String> createdUserIds = new ArrayList<>();
    private final List<String> createdGroupNames = new ArrayList<>();

    @BeforeEach
    void setUp() {
        realmResource = keycloakContainer.getKeycloakAdminClient().realm(REALM);
        var registration = mock(MultiTenantKeycloakRegistration.class);
        // getUserId and deleteGroup use the default realm of the client
        when(registration.getRealmResource(anyString())).thenReturn(realmResource);
        keycloakAdminClient = new KeycloakAdminClient(registration);
    }

    @AfterEach
    void tearDown() {
        createdUserIds.forEach(id -> realmResource.users().get(id).remove());
        createdUserIds.clear();
        for (var name : createdGroupNames) {
            realmResource.groups().groups(name, true, 0, 10, true).stream()
                    .filter(g -> g.getName().equals(name))
                    .forEach(g -> realmResource.groups().group(g.getId()).remove());
        }
        createdGroupNames.clear();
    }

    @Test
    void getUserIdReturnsTheUserWithExactlyThisName() throws Exception {
        var max = createUser("max");
        var maxi = createUser("maxi");

        assertThat(keycloakAdminClient.getUserId("max")).isEqualTo(max.getId());
        assertThat(keycloakAdminClient.getUserId("maxi")).isEqualTo(maxi.getId());
        assertThat(keycloakAdminClient.getUserId("MAX")).isEqualTo(max.getId());
    }

    @Test
    void getUserIdDoesNotMatchAUserWhoseNameOnlyContainsTheGivenOne() throws Exception {
        createUser("maxi");

        assertThatThrownBy(() -> keycloakAdminClient.getUserId("max"))
                .isInstanceOf(KeycloakUserNotFoundException.class);
        assertThatThrownBy(() -> keycloakAdminClient.getUserId("axi"))
                .isInstanceOf(KeycloakUserNotFoundException.class);
        // testuser1 and testuser2 exist in the test realm
        assertThatThrownBy(() -> keycloakAdminClient.getUserId("testuser"))
                .isInstanceOf(KeycloakUserNotFoundException.class);
    }

    @Test
    void createUserReturnsTheCreatedUser() throws Exception {
        createUser("maxi");

        var max = createUser("max");

        assertThat(max.getUsername()).isEqualTo("max");
        assertThat(realmResource.users().get(max.getId()).toRepresentation().getUsername()).isEqualTo("max");
    }

    @Test
    void createUserFailsForAnExistingUsername() throws Exception {
        createUser("max");

        var duplicate = new UserRepresentation();
        duplicate.setUsername("max");
        duplicate.setEnabled(true);

        assertThatThrownBy(() -> keycloakAdminClient.createUser(REALM, duplicate))
                .isInstanceOf(KeycloakUserRuntimeException.class);
    }

    @Test
    void deleteGroupDoesNotDeleteAGroupWhoseNameOnlyContainsTheGivenOne() {
        createTopLevelGroup("vendor-maxi");

        assertThatThrownBy(() -> keycloakAdminClient.deleteGroup("vendor-max"))
                .isInstanceOf(KeycloakGroupNotFoundException.class);
        assertThat(topLevelGroupExists("vendor-maxi")).isTrue();
    }

    @Test
    void deleteGroupDoesNotDeleteTheParentOfASubGroupWithThisName() throws Exception {
        createTopLevelGroup("parent-x");
        keycloakAdminClient.createChildGroup(REALM, "vendor-y", "", "parent-x", Map.of());

        assertThatThrownBy(() -> keycloakAdminClient.deleteGroup("vendor-y"))
                .isInstanceOf(KeycloakGroupNotFoundException.class);
        assertThat(topLevelGroupExists("parent-x")).isTrue();
    }

    @Test
    void deleteGroupDeletesTheGroupWithExactlyThisName() throws Exception {
        createTopLevelGroup("vendor-max");
        createTopLevelGroup("vendor-maxi");

        keycloakAdminClient.deleteGroup("vendor-max");

        assertThat(topLevelGroupExists("vendor-max")).isFalse();
        assertThat(topLevelGroupExists("vendor-maxi")).isTrue();
    }

    @Test
    void childGroupsAreCreatedAndDeletedUnderTheParentWithExactlyThisName() throws Exception {
        createTopLevelGroup("team");
        createTopLevelGroup("teams");

        keycloakAdminClient.createChildGroup(REALM, "child", "", "team", Map.of());
        assertThat(subGroupNames("team")).containsExactly("child");
        assertThat(subGroupNames("teams")).isEmpty();

        assertThatThrownBy(() -> keycloakAdminClient.deleteChildGroup(REALM, "child", "tea"))
                .isInstanceOf(KeycloakGroupNotFoundException.class);
        keycloakAdminClient.deleteChildGroup(REALM, "child", "team");
        assertThat(subGroupNames("team")).isEmpty();
    }

    @Test
    void assignUserToGroupJoinsTheGroupWithExactlyThisName() throws Exception {
        var max = createUser("max");
        createTopLevelGroup("vendor-max");
        createTopLevelGroup("vendor-maxi");

        keycloakAdminClient.assignUserToGroup(REALM, "vendor-max", UUID.fromString(max.getId()));

        assertThat(realmResource.users().get(max.getId()).groups())
                .extracting(GroupRepresentation::getName)
                .containsExactly("vendor-max");
        assertThatThrownBy(() -> keycloakAdminClient.assignUserToGroup(REALM, "vendor-ma", UUID.fromString(max.getId())))
                .isInstanceOf(KeycloakGroupNotFoundException.class);
    }

    @Test
    void assignUserToGroupFindsASubGroup() throws Exception {
        var max = createUser("max");
        createTopLevelGroup("parent-x");
        keycloakAdminClient.createChildGroup(REALM, max.getId(), "", "parent-x", Map.of());

        keycloakAdminClient.assignUserToGroup(REALM, max.getId(), UUID.fromString(max.getId()));

        assertThat(realmResource.users().get(max.getId()).groups())
                .extracting(GroupRepresentation::getPath)
                .containsExactly("/parent-x/" + max.getId());
    }

    private UserRepresentation createUser(String username) throws Exception {
        var user = new UserRepresentation();
        user.setUsername(username);
        user.setEnabled(true);
        var created = keycloakAdminClient.createUser(REALM, user);
        createdUserIds.add(created.getId());
        return created;
    }

    private void createTopLevelGroup(String name) {
        keycloakAdminClient.createGroup(REALM, name, Map.of());
        createdGroupNames.add(name);
    }

    private boolean topLevelGroupExists(String name) {
        return realmResource.groups().groups().stream().anyMatch(g -> g.getName().equals(name));
    }

    private List<String> subGroupNames(String parentName) {
        var parent = realmResource.groups().groups().stream()
                .filter(g -> g.getName().equals(parentName)).findFirst().orElseThrow();
        return realmResource.groups().group(parent.getId()).getSubGroups(0, 100, true).stream()
                .map(GroupRepresentation::getName).toList();
    }
}
