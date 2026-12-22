package org.eclipse.slm.common.credentials.persistence;

import org.eclipse.slm.common.credentials.model.Credential;
import org.eclipse.slm.common.credentials.model.CredentialDataKeyPair;
import org.eclipse.slm.common.credentials.model.CredentialDataUsernamePassword;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.testing.VaultTestContainer;
import org.junit.jupiter.api.*;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException;
import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;

@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class VaultCredentialRepositoryTest {

    @Container
    private static final VaultTestContainer vaultContainer = new VaultTestContainer();

    private static final String VAULT_GROUP_ID = UUID.randomUUID().toString();
    private VaultClient vaultAdminClient;
    private VaultCredentialRepository vaultCredentialRepository;

    private final List<String> TEST_CREDENTIAL_SCOPES = List.of("CRED_SCOPE_1");

    @BeforeAll
    void beforeAll() {
        vaultAdminClient = vaultContainer.getVaultAdminClient();
        // Create KV secret engine for testing
        vaultAdminClient.kv(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME).createKvSecretEngine();

        vaultCredentialRepository = new VaultCredentialRepository(vaultAdminClient);
    }

    private static String pathOf(UUID credentialId) {
        return OwnerGroupVault.credentialPath(VAULT_GROUP_ID, credentialId);
    }

    @Nested
    class StoreCredential {
        @Test
        void shouldStoreCredentialUsernamePassword() {
            // Arrange
            var credentialId = UUID.randomUUID();
            var cred = new Credential(credentialId, "", TEST_CREDENTIAL_SCOPES, new CredentialDataUsernamePassword("testuser","testpass"));
            // Act
            vaultCredentialRepository.saveCredential(cred, pathOf(credentialId));
            // Assert | Secrets stored correctly
            var secrets = vaultAdminClient.kv(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME).getSecretsOfPathOrThrow(pathOf(credentialId));
            assertThat(secrets.getData().get("username")).isEqualTo("testuser");
            assertThat(secrets.getData().get("password")).isEqualTo("testpass");
        }

        @Test
        void shouldStoreCredentialKeyPair() {
            // Arrange
            var credentialId = UUID.randomUUID();
            var cred = new Credential(credentialId, "", TEST_CREDENTIAL_SCOPES, new CredentialDataKeyPair("privkey", "pubkey"));
            // Act
            vaultCredentialRepository.saveCredential(cred, pathOf(credentialId));
            // Assert | Secrets stored correctly
            var secrets = vaultAdminClient.kv(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME).getSecretsOfPathOrThrow(pathOf(credentialId));
            assertThat(secrets.getData().get("privateKey")).isEqualTo("privkey");
            assertThat(secrets.getData().get("publicKey")).isEqualTo("pubkey");
        }
    }

    @Nested
    class DeleteCredential {
        @Test
        void shouldDeleteCredentialUsernamePassword() {
            // Arrange
            var credentialId = UUID.randomUUID();
            var cred = new Credential(credentialId, "", TEST_CREDENTIAL_SCOPES, new CredentialDataUsernamePassword("testuser", "testpass"));
            vaultCredentialRepository.saveCredential(cred, pathOf(credentialId));
            // Act
            vaultCredentialRepository.deleteCredential(pathOf(credentialId));
            // Assert | Secrets deleted
            var secretsOptional = vaultAdminClient.kv(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME).getSecretsOfPath(pathOf(credentialId));
            assertThat(secretsOptional).isEmpty();
        }
    }

    @Nested
    class FindCredentialOrThrow {
        @Test
        void returnsCredentialWhenPresent() {
            var credentialId = UUID.randomUUID();
            var cred = new Credential(credentialId, "", TEST_CREDENTIAL_SCOPES, new CredentialDataUsernamePassword("testuser", "testpass"));
            vaultCredentialRepository.saveCredential(cred, pathOf(credentialId));

            var result = vaultCredentialRepository.findCredentialOrThrow(credentialId, pathOf(credentialId));

            assertThat(result.getId()).isEqualTo(credentialId);
            assertThat(result.getScopesRaw()).containsExactlyElementsOf(TEST_CREDENTIAL_SCOPES);
        }

        @Test
        void throwsWhenMissing() {
            var credentialId = UUID.randomUUID();

            assertThatThrownBy(() -> vaultCredentialRepository.findCredentialOrThrow(credentialId, pathOf(credentialId)))
                    .isInstanceOf(CredentialNotFoundException.class);
        }
    }

    @Nested
    class UpdateCredentialScopes {
        @Test
        void updatesScopesWithoutAffectingOtherMetadata() {
            var credentialId = UUID.randomUUID();
            var cred = new Credential(credentialId, "", TEST_CREDENTIAL_SCOPES, new CredentialDataUsernamePassword("testuser", "testpass"));
            vaultCredentialRepository.saveCredential(cred, pathOf(credentialId));

            var updatedScopes = List.of("CRED_SCOPE_1", "CRED_SCOPE_2");
            assertThatCode(() -> vaultCredentialRepository.updateCredentialScopes(credentialId, pathOf(credentialId), updatedScopes))
                    .doesNotThrowAnyException();

            var updated = vaultCredentialRepository.findCredentialOrThrow(credentialId, pathOf(credentialId));
            assertThat(updated.getScopesRaw()).containsExactlyInAnyOrderElementsOf(updatedScopes);
        }
    }

}
