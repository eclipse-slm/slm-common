package org.eclipse.slm.common.keycloak.config;

import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.RoleResource;
import org.keycloak.admin.client.resource.RoleScopeResource;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Answers;

import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Reading, assigning and removing the realm roles of a user. */
class KeycloakAdminClientUserRolesTest {

    private static final String USER_ID = "id-max";

    private final RoleRepresentation operator = new RoleRepresentation("slm-operator", null, false);
    private final RoleRepresentation approver = new RoleRepresentation("slm-approver", null, false);

    private RealmResource realm;
    private UserResource user;
    private RoleScopeResource assignedRoles;
    private KeycloakAdminClient keycloakAdminClient;

    @BeforeEach
    void setUp() {
        realm = mock(RealmResource.class, Answers.RETURNS_DEEP_STUBS);
        user = mock(UserResource.class, Answers.RETURNS_DEEP_STUBS);
        assignedRoles = mock(RoleScopeResource.class);
        when(realm.users().get(USER_ID)).thenReturn(user);
        when(user.roles().realmLevel()).thenReturn(assignedRoles);
        var registration = mock(MultiTenantKeycloakRegistration.class);
        when(registration.getRealmResource(anyString())).thenReturn(realm);
        keycloakAdminClient = new KeycloakAdminClient(registration);
    }

    @Test
    void readsTheDirectlyAssignedRoles() {
        when(assignedRoles.listAll()).thenReturn(List.of(operator, approver));

        assertThat(keycloakAdminClient.getRealmRolesOfUser(USER_ID)).containsExactly("slm-approver", "slm-operator");
    }

    @Test
    void assignsNothingIfOneRoleDoesNotExist() {
        var existing = mock(RoleResource.class);
        when(existing.toRepresentation()).thenReturn(operator);
        var missing = mock(RoleResource.class);
        when(missing.toRepresentation()).thenThrow(new NotFoundException());
        when(realm.roles().get("slm-operator")).thenReturn(existing);
        when(realm.roles().get("missing")).thenReturn(missing);

        assertThatThrownBy(() -> keycloakAdminClient.assignRealmRolesToUser(USER_ID, List.of("slm-operator", "missing")))
                .isInstanceOf(NotFoundException.class);
        verify(assignedRoles, never()).add(anyList());
    }

    @Test
    void removesOnlyRolesTheUserHas() {
        when(assignedRoles.listAll()).thenReturn(List.of(operator));

        keycloakAdminClient.removeRealmRolesFromUser(USER_ID, List.of("slm-operator", "slm-approver"));

        verify(assignedRoles).remove(List.of(operator));
    }

    @Test
    void endsTheSessionsOfTheUser() {
        keycloakAdminClient.logoutUser(USER_ID);

        verify(user).logout();
    }

    @Test
    void readsAllPagesOfTheUsersWithARole() {
        var role = mock(RoleResource.class);
        when(realm.roles().get("slm-operator")).thenReturn(role);
        when(role.toRepresentation()).thenReturn(operator);
        when(role.getRoleUserMembers(0, 100)).thenReturn(new HashSet<>(users(0, 100)));
        when(role.getRoleUserMembers(100, 100)).thenReturn(new HashSet<>(users(100, 5)));

        assertThat(keycloakAdminClient.getUserIdsAssignedToRole("slm-operator")).hasSize(105).contains("id-0", "id-104");
    }

    @Test
    void readsAllPagesOfTheUsersOfARealm() {
        when(realm.users().list(0, 100)).thenReturn(users(0, 100));
        when(realm.users().list(100, 100)).thenReturn(users(100, 1));

        assertThat(keycloakAdminClient.getUsersOfRealm("fabos")).hasSize(101);
    }

    private static List<UserRepresentation> users(int first, int count) {
        return IntStream.range(first, first + count).mapToObj(i -> {
            var user = new UserRepresentation();
            user.setId("id-" + i);
            return user;
        }).toList();
    }
}
