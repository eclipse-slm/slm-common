package org.eclipse.slm.common.credentials;

import org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException;
import org.eclipse.slm.common.credentials.exceptions.CredentialPermissionDeniedException;
import org.eclipse.slm.common.credentials.exceptions.CredentialOwnerMismatchException;
import org.eclipse.slm.common.credentials.model.*;
import org.eclipse.slm.common.credentials.persistence.CredentialOwner;
import org.eclipse.slm.common.credentials.persistence.CredentialOwnerJpaRepository;
import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.exceptions.VaultGroupNotFoundException;
import org.eclipse.slm.common.credentials.persistence.CredentialEntityLink;
import org.eclipse.slm.common.credentials.persistence.CredentialLinkJpaRepository;
import org.eclipse.slm.common.credentials.persistence.VaultCredentialRepository;
import org.eclipse.slm.common.keycloak.testing.KeycloakTestContainer;
import org.eclipse.slm.vault.client.VaultClient;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.vault.testing.VaultTestContainer;
import org.eclipse.slm.vault.testing.VaultTestContainerInitializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CredentialManagerImplTest {

    @Container
    private static final VaultTestContainer vaultContainer = new VaultTestContainer();

    @Container
    static KeycloakTestContainer keycloakContainer = new KeycloakTestContainer();

    private VaultClient vaultAdminClient;
    private VaultClient vaultClientUser1;
    private VaultClient vaultClientUser2;
    private VaultCredentialRepository vaultCredentialRepository;

    private CredentialLinkJpaRepository credentialLinkJpaRepository;
    private CredentialOwnerJpaRepository credentialOwnerJpaRepository;
    private VaultClientFactory vaultClientFactory;
    private CredentialsManagerImpl credentialManager;

    private UUID entityId;
    private final String TEST_ENTITY_TYPE = "TEST_ENTITY";
    private final String TEST_CREDENTIAL_SCOPE1 = "CRED_SCOPE_1";
    private final String TEST_CREDENTIAL_SCOPE2 = "CRED_SCOPE_2";

    @BeforeAll
    void beforeAll() {
        vaultAdminClient = vaultContainer.getVaultAdminClient();
        vaultAdminClient.kv(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME).createKvSecretEngine();

        vaultCredentialRepository = new VaultCredentialRepository(vaultAdminClient);

        var vaultTestContainerInitializer = new VaultTestContainerInitializer(vaultContainer, true);
        vaultTestContainerInitializer.initKeycloakJwtAuth(keycloakContainer.getTestRealmIssuerUri(), "testclient");
        vaultTestContainerInitializer.initUserGroup(KeycloakTestContainer.TEST_USER1_GROUP_ID);
        vaultTestContainerInitializer.initUserGroup(KeycloakTestContainer.TEST_USER2_GROUP_ID);
        // One policy per group, assigned once
        for (var group : List.of(KeycloakTestContainer.TEST_USER1_GROUP_ID, KeycloakTestContainer.TEST_USER2_GROUP_ID)) {
            var vaultGroupId = OwnerGroupVault.groupId(vaultAdminClient, group);
            vaultAdminClient.acl().createOrUpdatePolicy(OwnerGroupVault.policyName(vaultGroupId), OwnerGroupVault.policyRules(vaultGroupId));
            vaultAdminClient.acl().addPolicyToGroup(group, OwnerGroupVault.policyName(vaultGroupId));
        }

        var accessTokenUser1 = keycloakContainer.getTestRealmAccessTokenForUser1();
        vaultClientUser1 = vaultContainer.getVaultUserClient(accessTokenUser1);
        var accessTokenUser2 = keycloakContainer.getTestRealmAccessTokenForUser2();
        vaultClientUser2 = vaultContainer.getVaultUserClient(accessTokenUser2);
    }

    @BeforeEach
    void setup() {
        credentialLinkJpaRepository = mock(CredentialLinkJpaRepository.class);
        credentialOwnerJpaRepository = inMemoryOwners();
        vaultClientFactory = mock(VaultClientFactory.class);
        when(vaultClientFactory.createAdminClient()).thenReturn(vaultAdminClient);
        when(vaultClientFactory.createClient(any())).thenReturn(vaultClientUser1);
        when(vaultClientFactory.getVaultUrl()).thenReturn(vaultContainer.getVaultUrl());

        credentialManager = new CredentialsManagerImpl(vaultClientFactory, credentialLinkJpaRepository, credentialOwnerJpaRepository);
        entityId = UUID.randomUUID();
    }

    private Credential newUserPassCredential() {
        var credentialData = new CredentialDataUsernamePassword("alice", "secret");
        return new Credential(null, "", List.of(TEST_CREDENTIAL_SCOPE1), credentialData);
    }

    private Credential newKeyPairCredential() {
        var  credentialData = new CredentialDataKeyPair("priv", "pub");
        return new Credential(null, "", List.of(TEST_CREDENTIAL_SCOPE2), credentialData);
    }

    private void store(Credential credential) {
        credentialManager.createCredential(credential, List.of(), KeycloakTestContainer.TEST_USER1_GROUP_ID);
        clearInvocations(credentialLinkJpaRepository);
    }

    private String pathOf(Credential credential) {
        return OwnerGroupVault.credentialPath(
                OwnerGroupVault.groupId(vaultAdminClient, KeycloakTestContainer.TEST_USER1_GROUP_ID), credential.getId());
    }

    private static CredentialOwnerJpaRepository inMemoryOwners() {
        var owners = new ConcurrentHashMap<UUID, CredentialOwner>();
        var repository = mock(CredentialOwnerJpaRepository.class);
        when(repository.findById(any())).thenAnswer(i -> Optional.ofNullable(owners.get(i.<UUID>getArgument(0))));
        when(repository.saveAndFlush(any())).thenAnswer(i -> {
            CredentialOwner owner = i.getArgument(0);
            owners.put(owner.getCredentialId(), owner);
            return owner;
        });
        when(repository.findByOwnerGroupIn(any())).thenAnswer(i -> owners.values().stream()
                .filter(o -> i.<Collection<String>>getArgument(0).contains(o.getOwnerGroup())).toList());
        doAnswer(i -> owners.remove(i.<CredentialOwner>getArgument(0).getCredentialId())).when(repository).delete(any());
        doAnswer(i -> owners.remove(i.<UUID>getArgument(0))).when(repository).deleteById(any());
        return repository;
    }

    @Nested
    class OwnerGroups {
        private final String user1 = KeycloakTestContainer.TEST_USER1_GROUP_ID;
        private final String user2 = KeycloakTestContainer.TEST_USER2_GROUP_ID;

        @Test
        void credentialsCreatedConcurrentlyAreAllAccessible() throws Exception {
            var policiesBefore = vaultAdminClient.acl().getGroupByName(user1).getPolicies();
            var credentials = IntStream.range(0, 20).mapToObj(i -> newUserPassCredential()).toList();
            try (var pool = Executors.newFixedThreadPool(20)) {
                var results = pool.invokeAll(credentials.stream().<Callable<Void>>map(c -> () -> {
                    credentialManager.createCredential(c, List.of(), user1);
                    return null;
                }).toList());
                for (var result : results) {
                    result.get();
                }
            }

            assertThat(credentialManager.getAllCredentialsForUser(List.of(user1), keycloakContainer.getTestRealmAccessTokenForUser1()))
                    .extracting(CredentialReadDTO::getId)
                    .containsExactlyInAnyOrderElementsOf(credentials.stream().map(Credential::getId).toList());
            assertThat(vaultAdminClient.acl().getGroupByName(user1).getPolicies()).isEqualTo(policiesBefore);
        }

        @Test
        void readDtoHasOwnerAndPath() {
            var credential = newUserPassCredential();
            store(credential);

            var result = credentialManager.getCredentialByIdForUser(credential.getId(), keycloakContainer.getTestRealmAccessTokenForUser1());

            assertThat(result.getOwnerGroup()).isEqualTo(user1);
            assertThat(result.getVaultPath()).isEqualTo(pathOf(credential));
        }

        @Test
        void otherGroupHasNoAccess() {
            var credential = newUserPassCredential();
            store(credential);

            assertThat(credentialManager.getCredentialDataById(credential.getId(), user1)).isNotNull();
            assertThatThrownBy(() -> credentialManager.getCredentialDataById(credential.getId(), user2))
                    .isInstanceOf(CredentialPermissionDeniedException.class);
            when(vaultClientFactory.createClient(any())).thenReturn(vaultClientUser2);
            assertThatThrownBy(() -> credentialManager.getCredentialByIdForUser(credential.getId(), "token of user 2"))
                    .isInstanceOf(CredentialPermissionDeniedException.class);
        }

        @Test
        void existingCredentialKeepsItsOwner() {
            var credential = newUserPassCredential();
            store(credential);
            var changed = new Credential(credential.getId(), "", List.of(), new CredentialDataUsernamePassword("mallory", "x"));

            assertThatThrownBy(() -> credentialManager.createCredential(changed, List.of(), user2))
                    .isInstanceOf(CredentialOwnerMismatchException.class);
            var data = (CredentialDataUsernamePassword) credentialManager.getCredentialDataById(credential.getId(), user1);
            assertThat(data.getUsername()).isEqualTo("alice");

            credentialManager.createCredential(changed, List.of(), user1);
            data = (CredentialDataUsernamePassword) credentialManager.getCredentialDataById(credential.getId(), user1);
            assertThat(data.getUsername()).isEqualTo("mallory");
        }

        @Test
        void deletesOnlyTheCredentialsOfTheGroup() {
            var credential = newUserPassCredential();
            var other = newUserPassCredential();
            store(credential);
            credentialManager.createCredential(other, List.of(), user2);

            credentialManager.deleteCredentialsOfOwnerGroup(user1);

            assertThatThrownBy(() -> credentialManager.getCredentialDataById(credential.getId(), user1))
                    .isInstanceOf(CredentialNotFoundException.class);
            assertThat(vaultAdminClient.kv(VaultCredentialRepository.VAULT_SECRET_ENGINE_NAME).getSecretsOfPath(pathOf(credential))).isEmpty();
            assertThat(credentialManager.getCredentialDataById(other.getId(), user2)).isNotNull();
        }

        @Test
        void groupWithoutVaultGroupCannotOwnCredentials() {
            var credential = newUserPassCredential();

            assertThatThrownBy(() -> credentialManager.createCredential(credential, List.of(), "/userGroups/unknown"))
                    .isInstanceOf(VaultGroupNotFoundException.class);
            assertThat(credentialOwnerJpaRepository.findById(credential.getId())).isEmpty();
        }
    }

    @Nested
    class GetCredentialByIdForCurrentUser {
        @Test
        void returnsDtoForAccessibleCredential() {
            var credential = newUserPassCredential();
            store(credential);

            var result = credentialManager.getCredentialByIdForUser(credential.getId(), keycloakContainer.getTestRealmAccessTokenForUser1());

            // Top-level DTO has id and scopes; the actual credential data is nested in `data`
            assertThat(result).isNotNull();
            assertThat(result.getId()).isEqualTo(credential.getId());
            assertThat(result.getScopesRaw()).isEqualTo(List.of(TEST_CREDENTIAL_SCOPE1));
            assertThat(result.getData())
                    .isInstanceOf(CredentialDataUsernamePasswordReadDTO.class)
                    .satisfies(d -> {
                        var cast = (CredentialDataUsernamePasswordReadDTO) d;
                        assertThat(cast.getCredentialDataType()).isEqualTo(CredentialDataType.USERNAME_PASSWORD);
                        assertThat(cast.getUsername()).isEqualTo("alice");
                    });
        }

        @Test
        void throwsWhenCredentialMissing() {
            var missingId = UUID.randomUUID();

            assertThatThrownBy(() -> credentialManager.getCredentialByIdForUser(missingId, keycloakContainer.getTestRealmAccessTokenForUser1()))
                    .isInstanceOf(CredentialPermissionDeniedException.class)
                    .hasMessageContaining(missingId.toString());
        }
    }

    @Nested
    class CreateCredential {
        @Test
        void storesCredentialAndLink() {
            // Arrange
            var credential = newUserPassCredential();
            var captor = ArgumentCaptor.forClass(CredentialEntityLink.class);
            // Act
            credentialManager.createCredential(credential, List.of(new CredentialEntityLinkCreateDTO(TEST_ENTITY_TYPE, entityId.toString())), KeycloakTestContainer.TEST_USER1_GROUP_ID);
            // Assert
            var stored = vaultCredentialRepository.findCredential(credential.getId(), pathOf(credential)).orElseThrow();
            assertThat(stored.getId()).isEqualTo(credential.getId());
            // Expect two save calls (one for the credential link itself and possibly one for an audit/other link)
            verify(credentialLinkJpaRepository, times(2)).save(captor.capture());
            List<CredentialEntityLink> savedLinks = captor.getAllValues();
            assertThat(savedLinks).hasSize(2);
            assertThat(savedLinks).anyMatch(link ->
                    Objects.equals(link.getEntityId(), KeycloakTestContainer.TEST_USER1_GROUP_ID)
                            && Objects.equals(link.getEntityType(), CredentialsManagerImpl.USER_GROUP_ENTITY_TYPE));
            assertThat(savedLinks).anyMatch(link ->
                    Objects.equals(link.getEntityId(), entityId.toString())
                            && Objects.equals(link.getEntityType(), TEST_ENTITY_TYPE));
        }
    }

    @Nested
    class DeleteCredential {
        @Test
        void deletesCredentialAndLinks() {
            var credential = newKeyPairCredential();
            store(credential);
            var link = new CredentialEntityLink(1L, credential.getId(), TEST_ENTITY_TYPE, entityId.toString());
            when(credentialLinkJpaRepository.findByCredentialId(credential.getId())).thenReturn(List.of(link));

            credentialManager.deleteCredential(credential.getId());

            verify(credentialLinkJpaRepository).deleteAll(List.of(link));
            assertThatThrownBy(() -> vaultCredentialRepository.findCredential(credential.getId(), pathOf(credential)))
                    .isInstanceOf(CredentialNotFoundException.class);
        }
    }

    @Nested
    class DeleteCredentialForUser {
        @Test
        void deletesWhenUserHasAccess() {
            var credential = newUserPassCredential();
            store(credential);
            var link = new CredentialEntityLink(2L, credential.getId(), TEST_ENTITY_TYPE, entityId.toString());
            when(credentialLinkJpaRepository.findByCredentialId(credential.getId())).thenReturn(List.of(link));

            credentialManager.deleteCredentialForUser(credential.getId(), keycloakContainer.getTestRealmAccessTokenForUser1());

            verify(credentialLinkJpaRepository).deleteAll(List.of(link));
            assertThatThrownBy(() -> vaultCredentialRepository.findCredential(credential.getId(), pathOf(credential)))
                    .isInstanceOf(CredentialNotFoundException.class);
        }

        @Test
        void rejectsWhenUserHasNoAccess() {
            var credential = newUserPassCredential();
            store(credential);

            when(vaultClientFactory.createClient(any())).thenReturn(vaultClientUser2);

            assertThatThrownBy(() -> credentialManager.deleteCredentialForUser(credential.getId(), keycloakContainer.getTestRealmAccessTokenForUser2()))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @Nested
    class DeleteOrUnlinkCredentialsOfEntity {
        @Test
        void deletesCredentialWhenOnlyLinkedToEntity() {
            var credential = newUserPassCredential();
            var link = new CredentialEntityLink(3L, credential.getId(), TEST_ENTITY_TYPE, entityId.toString());
            when(credentialLinkJpaRepository.findByEntityIdAndEntityType(entityId.toString(), TEST_ENTITY_TYPE)).thenReturn(List.of(link));
            when(credentialLinkJpaRepository.findByCredentialId(credential.getId())).thenReturn(List.of(link));

            var managerSpy = Mockito.spy(credentialManager);
            doNothing().when(managerSpy).deleteCredential(credential.getId());

            managerSpy.deleteOrUnlinkCredentialsOfEntity(entityId, TEST_ENTITY_TYPE);

            verify(managerSpy).deleteCredential(credential.getId());
            verify(credentialLinkJpaRepository).delete(link);
        }

        @Test
        void onlyUnlinksWhenCredentialHasMultipleLinks() {
            var credential = newUserPassCredential();
            var link1 = new CredentialEntityLink(4L, credential.getId(), TEST_ENTITY_TYPE, entityId.toString());
            var anotherEntity = UUID.randomUUID();
            var link2 = new CredentialEntityLink(5L, credential.getId(), TEST_ENTITY_TYPE, anotherEntity.toString());

            when(credentialLinkJpaRepository.findByEntityIdAndEntityType(entityId.toString(), TEST_ENTITY_TYPE)).thenReturn(List.of(link1));
            when(credentialLinkJpaRepository.findByCredentialId(credential.getId())).thenReturn(List.of(link1, link2));

            var managerSpy = Mockito.spy(credentialManager);
            doNothing().when(managerSpy).deleteCredential(any());

            managerSpy.deleteOrUnlinkCredentialsOfEntity(entityId, TEST_ENTITY_TYPE);

            verify(managerSpy, never()).deleteCredential(credential.getId());
            verify(credentialLinkJpaRepository).delete(link1);
        }
    }

    @Nested
    class UpdateCredentialScopes {
        @Test
        void addsScopesToExistingCredential() {
            var credential = newUserPassCredential();
            store(credential);

            credentialManager.addCredentialScopes(credential.getId(), List.of(TEST_CREDENTIAL_SCOPE2));

            var updated = vaultCredentialRepository.findCredentialOrThrow(credential.getId(), pathOf(credential));
            assertThat(updated.getScopesRaw())
                    .containsExactlyInAnyOrder(TEST_CREDENTIAL_SCOPE1, TEST_CREDENTIAL_SCOPE2);
        }

        @Test
        void removesScopesFromExistingCredential() {
            var credentialData = new CredentialDataUsernamePassword("alice", "secret");
            var credential = new Credential(null, "", List.of(TEST_CREDENTIAL_SCOPE1, TEST_CREDENTIAL_SCOPE2), credentialData);
            store(credential);

            credentialManager.removeCredentialScopes(credential.getId(), List.of(TEST_CREDENTIAL_SCOPE1));

            var updated = vaultCredentialRepository.findCredentialOrThrow(credential.getId(), pathOf(credential));
            assertThat(updated.getScopesRaw()).containsExactly(TEST_CREDENTIAL_SCOPE2);
        }

        @Test
        void noOpWhenScopesEmpty() {
            var credential = newUserPassCredential();
            store(credential);

            credentialManager.addCredentialScopes(credential.getId(), List.of());
            credentialManager.removeCredentialScopes(credential.getId(), List.of());

            var updated = vaultCredentialRepository.findCredentialOrThrow(credential.getId(), pathOf(credential));
            assertThat(updated.getScopesRaw()).containsExactly(TEST_CREDENTIAL_SCOPE1);
        }
    }

    @Nested
    class LinkCredentialToEntity {
        @Test
        void createsLinkWhenNotAlreadyLinked() {
            var credentialId = UUID.randomUUID();
            var link = new CredentialEntityLinkCreateDTO(TEST_ENTITY_TYPE, entityId.toString());
            when(credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(entityId.toString(), TEST_ENTITY_TYPE, credentialId))
                    .thenReturn(List.of());

            credentialManager.linkCredentialToEntity(credentialId, link);

            verify(credentialLinkJpaRepository).save(any(CredentialEntityLink.class));
        }

        @Test
        void noOpWhenAlreadyLinked() {
            var credentialId = UUID.randomUUID();
            var link = new CredentialEntityLinkCreateDTO(TEST_ENTITY_TYPE, entityId.toString());
            var existing = new CredentialEntityLink(10L, credentialId, TEST_ENTITY_TYPE, entityId.toString());
            when(credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(entityId.toString(), TEST_ENTITY_TYPE, credentialId))
                    .thenReturn(List.of(existing));

            credentialManager.linkCredentialToEntity(credentialId, link);

            verify(credentialLinkJpaRepository, never()).save(any(CredentialEntityLink.class));
        }
    }

    @Nested
    class DeleteCredentialEntityLink {
        @Test
        void deletesLinkWhenPresent() {
            var credentialId = UUID.randomUUID();
            var credential = new Credential(credentialId, "dummy", List.of(TEST_CREDENTIAL_SCOPE1), new CredentialDataUsernamePassword("user", "pw"));
            store(credential);
            var link = new CredentialEntityLink(11L, credentialId, TEST_ENTITY_TYPE, entityId.toString());
            when(credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(entityId.toString(), TEST_ENTITY_TYPE, credentialId))
                    .thenReturn(List.of(link));

            credentialManager.deleteCredentialEntityLink(credentialId, TEST_ENTITY_TYPE, entityId.toString(), false);

            verify(credentialLinkJpaRepository).deleteAll(List.of(link));
        }

        @Test
        void deletesCredentialWhenOnlyUserGroupLinksRemainAndFlagEnabled() {
            // Arrange
            var credentialId = UUID.randomUUID();
            var credential = new Credential(credentialId, "dummy", List.of(), new CredentialDataUsernamePassword("user", "pw"));
            store(credential);
            var link = new CredentialEntityLink(12L, credentialId, TEST_ENTITY_TYPE, entityId.toString());
            var userGroupLink = new CredentialEntityLink(13L, credentialId, CredentialsManagerImpl.USER_GROUP_ENTITY_TYPE, KeycloakTestContainer.TEST_USER1_GROUP_ID);
            when(credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(entityId.toString(), TEST_ENTITY_TYPE, credentialId))
                    .thenReturn(List.of(link));
            when(credentialLinkJpaRepository.findByCredentialId(credentialId)).thenReturn(List.of(userGroupLink));
            // Act
            credentialManager.deleteCredentialEntityLink(credentialId, TEST_ENTITY_TYPE, entityId.toString(), true);
            // Assert
            verify(credentialLinkJpaRepository).deleteAll(List.of(link));
            assertThatThrownBy(() -> vaultCredentialRepository.findCredential(credentialId, pathOf(credential)))
                    .isInstanceOf(CredentialNotFoundException.class);

        }

        @Test
        void doesNotDeleteCredentialWhenNonUserGroupLinksRemain() {
            var credentialId = UUID.randomUUID();
            var credential = new Credential(credentialId, "dummy", List.of(TEST_CREDENTIAL_SCOPE1), new CredentialDataUsernamePassword("user", "pw"));
            store(credential);
            var link = new CredentialEntityLink(14L, credentialId, TEST_ENTITY_TYPE, entityId.toString());
            var otherLink = new CredentialEntityLink(15L, credentialId, "OTHER_ENTITY", UUID.randomUUID().toString());
            when(credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(entityId.toString(), TEST_ENTITY_TYPE, credentialId))
                    .thenReturn(List.of(link));
            when(credentialLinkJpaRepository.findByCredentialId(credentialId)).thenReturn(List.of(otherLink));

            var managerSpy = Mockito.spy(credentialManager);
            doNothing().when(managerSpy).deleteCredential(any());

            managerSpy.deleteCredentialEntityLink(credentialId, TEST_ENTITY_TYPE, entityId.toString(), true);

            verify(credentialLinkJpaRepository).deleteAll(List.of(link));
            verify(managerSpy, never()).deleteCredential(credentialId);
        }
    }
}
