package org.eclipse.slm.common.credentials.vault;

import org.eclipse.slm.vault.client.VaultClient;

import java.util.UUID;

/**
 * Where the secrets of the objects of an owner group are stored in Vault, and the policy that gives the group access.
 * <p>
 * Every path starts with the id of the Vault group of the owner group:
 * <pre>
 * credentials/&lt;group id&gt;/&lt;credential id&gt;
 * capabilities/&lt;group id&gt;/&lt;capability service id&gt;
 * resources/&lt;group id&gt;/devices/&lt;resource id&gt;/&lt;name&gt;
 * resources/&lt;group id&gt;/clusters/&lt;cluster id&gt;
 * </pre>
 * so one policy per group, assigned once when the group is created, covers all its secrets. The policy list of a Vault
 * group can only be replaced as a whole: adding a policy per object lost policies when objects were created
 * concurrently.
 * <p>
 * The id is used and not the name, because the name of a deleted group can be given to a new group, which must not
 * inherit secrets that were left behind. Store the path with the object instead of building it again for a read.
 */
public final class OwnerGroupVault {

    public static final String CREDENTIALS_ENGINE = "credentials";
    public static final String CAPABILITIES_ENGINE = "capabilities";
    public static final String RESOURCES_ENGINE = "resources";

    private static final String POLICY_PREFIX = "owner-group_";

    private OwnerGroupVault() {
    }

    /**
     * Id of the Vault group of an owner group.
     *
     * @param fullPathOwnerGroupId full path of the group, e.g. {@code /users/<user id>} or {@code /userGroups/<name>}
     * @throws org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException if it has no Vault group
     */
    public static String groupId(VaultClient vaultAdminClient, String fullPathOwnerGroupId) {
        return requireGroupId(vaultAdminClient.acl().getGroupByName(fullPathOwnerGroupId).getId());
    }

    public static String credentialPath(String vaultGroupId, UUID credentialId) {
        return requireGroupId(vaultGroupId) + "/" + credentialId;
    }

    public static String capabilityPath(String vaultGroupId, UUID capabilityServiceId) {
        return requireGroupId(vaultGroupId) + "/" + capabilityServiceId;
    }

    /** Folder of the secrets of a device. */
    public static String devicePath(String vaultGroupId, UUID resourceId) {
        return requireGroupId(vaultGroupId) + "/devices/" + resourceId;
    }

    public static String clusterPath(String vaultGroupId, UUID clusterId) {
        return requireGroupId(vaultGroupId) + "/clusters/" + clusterId;
    }

    public static String policyName(String vaultGroupId) {
        return POLICY_PREFIX + requireGroupId(vaultGroupId);
    }

    /**
     * Rules of {@link #policyName}: read all secrets of the group; write only those of clusters, as the install job of a
     * cluster stores the kubeconfig with the token of the user.
     */
    public static String policyRules(String vaultGroupId) {
        var group = requireGroupId(vaultGroupId);
        return rule(CREDENTIALS_ENGINE, group + "/*", "\"read\", \"list\"")
                + rule(CAPABILITIES_ENGINE, group + "/*", "\"read\", \"list\"")
                + rule(RESOURCES_ENGINE, group + "/devices/*", "\"read\", \"list\"")
                + rule(RESOURCES_ENGINE, group + "/clusters/*", "\"create\", \"update\", \"read\", \"list\"");
    }

    private static String rule(String engine, String path, String capabilities) {
        return "path \"" + engine + "/data/" + path + "\" { capabilities = [" + capabilities + "] }\n";
    }

    /** The id becomes part of a policy: anything but the UUID Vault generates could widen the rules. */
    private static String requireGroupId(String vaultGroupId) {
        if (vaultGroupId == null || !vaultGroupId.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
            throw new IllegalArgumentException("Invalid id of a Vault group: '" + vaultGroupId + "'");
        }
        return vaultGroupId;
    }
}
