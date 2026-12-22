package org.eclipse.slm.common.keycloak.config;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakGroupNotFoundException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakGroupRuntimeException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserNotFoundException;
import org.eclipse.slm.common.keycloak.config.exceptions.KeycloakUserRuntimeException;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import jakarta.ws.rs.NotFoundException;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

@Component
public class KeycloakAdminClient {

    private final static Logger LOG = LoggerFactory.getLogger(KeycloakAdminClient.class);

    private final MultiTenantKeycloakRegistration multiTenantKeycloakRegistration;

    private static final String defaultRealm = "fabos";

    private static final int PAGE_SIZE = 100;

    @Autowired
    public KeycloakAdminClient(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration) {
        this.multiTenantKeycloakRegistration = multiTenantKeycloakRegistration;
    }

    public List<UserRepresentation> getUsersOfRealm(String realm) {
        var realmResource = this.getKeycloakRealmResource(realm);

        // In pages: without paging parameters Keycloak returns at most 100 users
        var users = new ArrayList<UserRepresentation>();
        List<UserRepresentation> page;
        do {
            page = realmResource.users().list(users.size(), PAGE_SIZE);
            users.addAll(page);
        } while (page.size() == PAGE_SIZE);
        return users;
    }

    public UserRepresentation createUser(String realm, UserRepresentation userRepresentation) throws KeycloakUserRuntimeException {
        var realmResource = this.getKeycloakRealmResource(realm);
        try (var userCreateResponse = realmResource.users().create(userRepresentation)) {
            // Take the id from the response instead of searching by username: the user search of Keycloak also
            // matches users whose name only contains the given one, and a failed create (e.g. existing user) would
            // otherwise return another user.
            var userId = CreatedResponseUtil.getCreatedId(userCreateResponse);
            return realmResource.users().get(userId).toRepresentation();
        } catch(Exception e) {
            throw new KeycloakUserRuntimeException("Error creating user '" + userRepresentation.getUsername() + "'", e);
        }
    }

    public List<RoleRepresentation> getAllRolesOfRealm() {
        var realmResource = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);

        return realmResource.roles().list();
    }

    public RoleRepresentation createRealmRole(String roleName)
    {
        var realmResource = this.getKeycloakRealmResource(this.defaultRealm);
        var newRole = new RoleRepresentation();
        newRole.setName(roleName);
        try {
            realmResource.roles().create(newRole);
        } catch(Exception e) {
            LOG.info("Realm role '" + newRole + "' already exists");
        }

        return newRole;
    }

    public void createRealmRoleAndAssignToUser(String userId, String roleName)
    {
        // Create role
        var realmResource = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);
        var createdRole = this.createRealmRole(roleName);
        // Add user to newly created role
        var userResource = realmResource.users().get(userId);
        createdRole = realmResource.roles().get(createdRole.getName()).toRepresentation();
        userResource.roles().realmLevel().add(Arrays.asList(createdRole));
    }

    public void assignUserToRealmRole(String roleName, String userId) {
        var realmResource = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);
        var userResource = realmResource.users().get(userId);
        var realmRole = realmResource.roles().get(roleName).toRepresentation();
        userResource.roles().realmLevel().add(Arrays.asList(realmRole));
    }

    /** Names of the realm roles assigned directly to the user, without roles inherited from composites or groups. */
    public Set<String> getRealmRolesOfUser(String userId) {
        var realmResource = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);
        return realmResource.users().get(userId).roles().realmLevel().listAll()
                .stream()
                .map(RoleRepresentation::getName)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * What a new access token of the user would currently carry: effective realm roles (including those inherited from
     * composites and groups) and group memberships. For checks on behalf of a user whose token is not available.
     *
     * @return empty if the user does not exist (any more) or is disabled
     * @throws RuntimeException if Keycloak cannot be asked; callers must not treat this as missing rights
     */
    public Optional<KeycloakUserAccess> getUserAccess(String userId) {
        try {
            var user = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm).users().get(userId);
            if (!Boolean.TRUE.equals(user.toRepresentation().isEnabled())) {
                return Optional.empty();
            }
            var roles = user.roles().realmLevel().listEffective().stream()
                    .map(RoleRepresentation::getName).collect(Collectors.toSet());
            var groups = user.groups(0, Integer.MAX_VALUE).stream()
                    .map(GroupRepresentation::getPath).collect(Collectors.toSet());
            return Optional.of(new KeycloakUserAccess(userId, roles, groups));
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    /** Assigns the realm roles to the user. Fails without assigning any of them if one of the roles does not exist. */
    public void assignRealmRolesToUser(String userId, Collection<String> roleNames) {
        if (roleNames.isEmpty()) {
            return;
        }
        var realmResource = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);
        var roles = roleNames.stream().map(name -> realmResource.roles().get(name).toRepresentation()).toList();
        realmResource.users().get(userId).roles().realmLevel().add(roles);
    }

    /**
     * Removes directly assigned realm roles from the user; roles the user does not have are ignored. Access tokens that
     * were already issued keep the roles until they expire, see {@link #logoutUser(String)}.
     */
    public void removeRealmRolesFromUser(String userId, Collection<String> roleNames) {
        var realmResource = this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);
        var assignedRoles = realmResource.users().get(userId).roles().realmLevel();
        var toRemove = assignedRoles.listAll().stream().filter(role -> roleNames.contains(role.getName())).toList();
        if (!toRemove.isEmpty()) {
            assignedRoles.remove(toRemove);
        }
    }

    /**
     * Ends all sessions of the user, so that no new access tokens can be obtained without a new login. Access tokens
     * that were already issued stay valid until they expire.
     */
    public void logoutUser(String userId) {
        this.getKeycloakRealmResource(KeycloakAdminClient.defaultRealm).users().get(userId).logout();
    }

    public void deleteRealmRoles(List<String> realmRoleNames) {
        realmRoleNames
                .stream()
                .forEach(realmRole -> deleteRealmRole(realmRole));
    }

    public void deleteRealmRole(String roleName)
    {
        var realmResource = getKeycloakRealmResource(KeycloakAdminClient.defaultRealm);
        try {
            realmResource.roles().deleteRole(roleName);
        } catch(Exception e) {
            LOG.info("Error deleting role '" + roleName + "': " + e);
        }
    }

    private RealmResource getKeycloakRealmResource(JwtAuthenticationToken jwtAuthenticationToken) {
        return multiTenantKeycloakRegistration.getRealmResource(KeycloakTokenUtil.getRealm(jwtAuthenticationToken));
    }

    private RealmResource getKeycloakRealmResource(String realm) {
        return multiTenantKeycloakRegistration.getRealmResource(realm);
    }

    public List<UserRepresentation> getUsersOfGroup(String realm, String keycloakGroupName) throws KeycloakGroupNotFoundException {
        var realmResource = this.getKeycloakRealmResource(realm);
        var realmGroups = realmResource.groups().groups();

        var groupRepresentation = realmGroups.stream().filter(g -> g.getName().equals(keycloakGroupName)).findFirst();

        if (groupRepresentation.isPresent()) {
            var groupResource = realmResource.groups().group(groupRepresentation.get().getId());
            var members = groupResource.members();
            return members;
        }
        else {
            throw new KeycloakGroupNotFoundException(keycloakGroupName);
        }
    }

    public void assignUserToGroup(String realm, String keycloakGroupName, UUID userId) throws KeycloakGroupNotFoundException, KeycloakUserNotFoundException {
        var realmResource = this.getKeycloakRealmResource(realm);
        var user = realmResource.users().get(userId.toString());

        if (user != null) {
            var userGroup = findGroupByName(realmResource, keycloakGroupName)
                    .orElseThrow(() -> new KeycloakGroupNotFoundException(keycloakGroupName));
            user.joinGroup(userGroup.getId());
        }
        else {
            throw new KeycloakUserNotFoundException(userId);
        }
    }

    public void removeUserFromGroup(String realm, String keycloakGroupName, UUID userId) throws KeycloakGroupNotFoundException, KeycloakUserNotFoundException {
        var realmResource = this.getKeycloakRealmResource(realm);

        var user = realmResource.users().get(userId.toString());
        if (user != null) {
            var realmGroups = realmResource.groups().groups();
            var groupRepresentation = realmGroups.stream().filter(g -> g.getName().equals(keycloakGroupName)).findFirst();
            if (groupRepresentation.isPresent()) {
                user.leaveGroup(groupRepresentation.get().getId());
            }
            else {
                throw new KeycloakGroupNotFoundException(keycloakGroupName);
            }
        }
        else {
            throw new KeycloakUserNotFoundException(userId);
        }
    }

    public List<GroupRepresentation> getGroupsOfUser(String realm, UUID userId) throws KeycloakUserNotFoundException {
        var realmResource = this.getKeycloakRealmResource(realm);

        var user = realmResource.users().get(userId.toString());
        if (user != null) {
            return user.groups();
        }
        else {
            throw new KeycloakUserNotFoundException(userId);
        }
    }

    public GroupRepresentation createGroup(String realm, String groupName, Map<String, List<String>> attributes) {
        var realmResource = this.getKeycloakRealmResource(realm);
        var newGroup = new GroupRepresentation();
        newGroup.setName(groupName);
        newGroup.setAttributes(attributes);
        try {
            Response response = realmResource.groups().add(newGroup);
            if (response.getStatus() != 201) {
                var objectMapper = JsonMapper.builder().build();
                LOG.error("Error creating Keycloak group '" + groupName + "': " + objectMapper.writeValueAsString(response));
            }
        } catch(Exception e) {
            LOG.info("Group '" + groupName + "' already exists");
        }

        return newGroup;
    }

    public void createChildGroup(String realm, String groupName, String groupDescription, String parentGroupname, Map<String, List<String>> attributes)
            throws KeycloakGroupNotFoundException, KeycloakGroupRuntimeException {
        var realmResource = this.getKeycloakRealmResource(realm);

        var parentGroup = findTopLevelGroup(realmResource, parentGroupname)
                .orElseThrow(() -> new KeycloakGroupNotFoundException(parentGroupname));

        try {
            var childGroup = new GroupRepresentation();
            childGroup.setName(groupName);
            childGroup.setDescription(groupDescription);
            childGroup.setAttributes(attributes);
            var subGroupCreateResponse = realmResource.groups().group(parentGroup.getId()).subGroup(childGroup);
        } catch(Exception e) {
            throw new KeycloakGroupRuntimeException("Error creating child group '" + groupName + "' under parent group '" + parentGroupname + "'", e);
        }
    }

    public void deleteGroup(String groupname)
            throws KeycloakGroupNotFoundException, KeycloakGroupRuntimeException {
        var realmResource = this.getKeycloakRealmResource(defaultRealm);

        var foundGroup = findTopLevelGroup(realmResource, groupname)
                .orElseThrow(() -> new KeycloakGroupNotFoundException(groupname));

        try {
            realmResource.groups().group(foundGroup.getId()).remove();
        } catch(Exception e) {
            throw new KeycloakGroupRuntimeException("Error deleting group '" + groupname + "'", e);
        }
    }

    public void deleteChildGroup(String realm, String childGroupName, String parentGroupname)
            throws KeycloakGroupNotFoundException, KeycloakGroupRuntimeException {
        var realmResource = this.getKeycloakRealmResource(realm);

        var parentGroup = findTopLevelGroup(realmResource, parentGroupname)
                .orElseThrow(() -> new KeycloakGroupNotFoundException(parentGroupname));

        var childGroups = realmResource.groups()
                .group(parentGroup.getId())
                .getSubGroups(0, Integer.MAX_VALUE, false);
        var optionalChildGroup = childGroups
                .stream()
                .filter(g -> g.getName().equals(childGroupName))
                .findFirst();
        if (optionalChildGroup.isEmpty()) {
            throw new KeycloakGroupNotFoundException(childGroupName);
        }

        try {
            realmResource.groups().group(optionalChildGroup.get().getId()).remove();
        } catch(Exception e) {
            throw new KeycloakGroupRuntimeException("Error deleting child group '" + childGroupName + "' under parent group '" + parentGroupname + "'", e);
        }
    }

    public List<String> getUserIdsAssignedToRole(String roleName) {
        var userIds = new ArrayList<String>();

        var realmResource = this.getKeycloakRealmResource(defaultRealm);
        var roleRepresentation = realmResource.roles().get(roleName).toRepresentation();

        if (roleRepresentation != null) {
            // In pages: without paging parameters Keycloak returns at most 100 members
            Collection<UserRepresentation> page;
            do {
                page = realmResource.roles().get(roleName).getRoleUserMembers(userIds.size(), PAGE_SIZE);
                page.forEach(user -> userIds.add(user.getId()));
            } while (page.size() == PAGE_SIZE);

            LOG.debug("Users with role '" + roleName + "': " + userIds);
        } else {
            LOG.warn("Role '" + roleName + "' not found in realm '" + defaultRealm + "'");
        }

        return userIds;
    }

    /**
     * Id of the user with exactly this username (case-insensitive, Keycloak stores usernames in lower case). The plain
     * user search of Keycloak also matches users whose name only contains the given one, so it is not used here.
     */
    public String getUserId(String username) throws KeycloakUserNotFoundException {
        var realmResource = this.getKeycloakRealmResource(defaultRealm);

        return findUserByUsername(realmResource, username)
                .map(UserRepresentation::getId)
                .orElseThrow(() -> new KeycloakUserNotFoundException(username));
    }

    private static Optional<UserRepresentation> findUserByUsername(RealmResource realmResource, String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return realmResource.users().searchByUsername(username, true)
                .stream()
                .filter(user -> username.equalsIgnoreCase(user.getUsername()))
                .findFirst();
    }

    /**
     * Top level group with exactly this name. The group search of Keycloak matches substrings unless {@code exact} is
     * set, and even then also returns top level groups that only have a matching sub group.
     */
    private static Optional<GroupRepresentation> findTopLevelGroup(RealmResource realmResource, String groupName) {
        return searchGroupsExact(realmResource, groupName)
                .stream()
                .filter(group -> groupName.equals(group.getName()))
                .findFirst();
    }

    /**
     * Group with exactly this name: a top level group if there is one, otherwise the first sub group with this name
     * (breadth first).
     */
    private static Optional<GroupRepresentation> findGroupByName(RealmResource realmResource, String groupName) {
        var toVisit = new ArrayDeque<GroupRepresentation>(searchGroupsExact(realmResource, groupName));
        while (!toVisit.isEmpty()) {
            var group = toVisit.poll();
            if (groupName.equals(group.getName())) {
                return Optional.of(group);
            }
            if (group.getSubGroups() != null) {
                toVisit.addAll(group.getSubGroups());
            }
        }
        return Optional.empty();
    }

    private static List<GroupRepresentation> searchGroupsExact(RealmResource realmResource, String groupName) {
        if (groupName == null || groupName.isBlank()) {
            return List.of();
        }
        return realmResource.groups().groups(groupName, true, 0, Integer.MAX_VALUE, true);
    }

    public List<String> getAllUserIds() {
        var userIds = new ArrayList<String>();
        var realmResource = this.getKeycloakRealmResource(defaultRealm);
        var users = realmResource.users().list();

        for (UserRepresentation user : users) {
            userIds.add(user.getId());
        }

        LOG.debug("All user IDs in realm '" + defaultRealm + "': " + userIds);
        return userIds;
    }

    public void setUserPassword(String userId, String password, boolean temporaryPassword) {
        var realmResource = this.getKeycloakRealmResource(defaultRealm);

        var credentialRepresentation = new CredentialRepresentation();
        credentialRepresentation.setType(CredentialRepresentation.PASSWORD);
        credentialRepresentation.setValue(password);
        credentialRepresentation.setTemporary(temporaryPassword);

        realmResource.users().get(userId).resetPassword(credentialRepresentation);
    }

    public void deleteUser(String realm, String keycloakUserId) {
        var realmResource = this.getKeycloakRealmResource(realm);

        realmResource.users().get(keycloakUserId).remove();
    }

    /**
     * Ids of the members of the group with the full path (e.g. {@code /users/<id>}). Looks the group up by its path:
     * since Keycloak 23 the group list only contains top level groups without their sub groups, so a search through
     * that list never found sub groups like the personal groups of the users.
     */
    public List<String> getUserIdsByGroupPath(String realm, String groupPath) {
        var realmResource = getKeycloakRealmResource(realm);
        GroupRepresentation group;
        try {
            group = realmResource.getGroupByPath(groupPath);
        } catch (NotFoundException e) {
            group = null;
        }
        if (group == null) {
            LOG.warn("Group not found by path '{}' in realm '{}'", groupPath, realm);
            return List.of();
        }
        return realmResource.groups().group(group.getId()).members(0, Integer.MAX_VALUE)
                .stream()
                .map(UserRepresentation::getId)
                .collect(Collectors.toList());
    }
}
