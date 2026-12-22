package org.eclipse.slm.common.credentials.vault;

import org.eclipse.slm.common.keycloak.testing.KeycloakTestContainer;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.exceptions.VaultPermissionDeniedException;
import org.eclipse.slm.vault.testing.VaultTestContainer;
import org.eclipse.slm.vault.testing.VaultTestContainerInitializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What members of an owner group may do in Vault with the policy of their group. */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OwnerGroupVaultTest {

    private static final Map<String, String> SECRET = Map.of("key", "value");

    @Container
    private static final VaultTestContainer vaultContainer = new VaultTestContainer();

    @Container
    static KeycloakTestContainer keycloakContainer = new KeycloakTestContainer();

    private VaultClient admin;
    private VaultClient user1;
    private VaultClient user2;
    private String group1;

    @BeforeAll
    void beforeAll() {
        admin = vaultContainer.getVaultAdminClient();
        for (var engine : List.of(OwnerGroupVault.CREDENTIALS_ENGINE, OwnerGroupVault.CAPABILITIES_ENGINE, OwnerGroupVault.RESOURCES_ENGINE)) {
            admin.kv(engine).createKvSecretEngine();
        }
        var initializer = new VaultTestContainerInitializer(vaultContainer, true);
        initializer.initKeycloakJwtAuth(keycloakContainer.getTestRealmIssuerUri(), "testclient");
        for (var group : List.of(KeycloakTestContainer.TEST_USER1_GROUP_ID, KeycloakTestContainer.TEST_USER2_GROUP_ID)) {
            initializer.initUserGroup(group);
            var id = OwnerGroupVault.groupId(admin, group);
            admin.acl().createOrUpdatePolicy(OwnerGroupVault.policyName(id), OwnerGroupVault.policyRules(id));
            admin.acl().addPolicyToGroup(group, OwnerGroupVault.policyName(id));
        }
        group1 = OwnerGroupVault.groupId(admin, KeycloakTestContainer.TEST_USER1_GROUP_ID);
        user1 = vaultContainer.getVaultUserClient(keycloakContainer.getTestRealmAccessTokenForUser1());
        user2 = vaultContainer.getVaultUserClient(keycloakContainer.getTestRealmAccessTokenForUser2());
    }

    private void assertOnlyOwnerGroupReads(String engine, String path) {
        admin.kv(engine).addSecretsToKvEngine(path, SECRET);

        assertThat(user1.kv(engine).getSecretsOfPathOrThrow(path).getData()).isEqualTo(SECRET);
        assertThatThrownBy(() -> user2.kv(engine).getSecretsOfPathOrThrow(path)).isInstanceOf(VaultPermissionDeniedException.class);
        assertThatThrownBy(() -> user2.kv(engine).addSecretsToKvEngine(path, SECRET)).isInstanceOf(RuntimeException.class);
    }

    private void assertOwnerGroupCannotWrite(String engine, String path) {
        assertThatThrownBy(() -> user1.kv(engine).addSecretsToKvEngine(path, Map.of("key", "changed"))).isInstanceOf(RuntimeException.class);
        assertThat(admin.kv(engine).getSecretsOfPathOrThrow(path).getData()).isEqualTo(SECRET);
    }

    @Test
    void credentialsAreReadOnlyForTheOwnerGroup() {
        var path = OwnerGroupVault.credentialPath(group1, UUID.randomUUID());
        assertOnlyOwnerGroupReads(OwnerGroupVault.CREDENTIALS_ENGINE, path);
        assertOwnerGroupCannotWrite(OwnerGroupVault.CREDENTIALS_ENGINE, path);
    }

    @Test
    void capabilitiesAreReadOnlyForTheOwnerGroup() {
        var path = OwnerGroupVault.capabilityPath(group1, UUID.randomUUID());
        assertOnlyOwnerGroupReads(OwnerGroupVault.CAPABILITIES_ENGINE, path);
        assertOwnerGroupCannotWrite(OwnerGroupVault.CAPABILITIES_ENGINE, path);
    }

    @Test
    void devicesAreReadOnlyForTheOwnerGroup() {
        var path = OwnerGroupVault.devicePath(group1, UUID.randomUUID()) + "/ConnectionParameters";
        assertOnlyOwnerGroupReads(OwnerGroupVault.RESOURCES_ENGINE, path);
        assertOwnerGroupCannotWrite(OwnerGroupVault.RESOURCES_ENGINE, path);
    }

    @Test
    void clustersAreWritableForTheOwnerGroup() {
        var path = OwnerGroupVault.clusterPath(group1, UUID.randomUUID());
        assertOnlyOwnerGroupReads(OwnerGroupVault.RESOURCES_ENGINE, path);

        user1.kv(OwnerGroupVault.RESOURCES_ENGINE).addSecretsToKvEngine(path, Map.of("kube_conf", "x"));

        assertThat(admin.kv(OwnerGroupVault.RESOURCES_ENGINE).getSecretsOfPathOrThrow(path).getData()).containsEntry("kube_conf", "x");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "*", "+", "..", "users/a", "0b6f1a52-5a7e-4c55-9f0e-2f8f3d1c7a11/*"})
    void rejectsAnythingButAVaultId(String id) {
        assertThatThrownBy(() -> OwnerGroupVault.policyRules(id)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OwnerGroupVault.credentialPath(id, UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
    }
}
