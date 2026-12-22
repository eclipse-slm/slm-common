package org.eclipse.slm.common.credentials;

import org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException;
import org.eclipse.slm.common.credentials.exceptions.CredentialOwnerMismatchException;
import org.eclipse.slm.common.credentials.exceptions.CredentialPermissionDeniedException;
import org.eclipse.slm.common.credentials.model.*;
import org.eclipse.slm.common.credentials.persistence.CredentialEntityLink;
import org.eclipse.slm.common.credentials.persistence.CredentialLinkJpaRepository;
import org.eclipse.slm.common.credentials.persistence.CredentialOwner;
import org.eclipse.slm.common.credentials.persistence.CredentialOwnerJpaRepository;
import org.eclipse.slm.common.credentials.persistence.VaultCredentialRepository;
import org.eclipse.slm.common.credentials.vault.OwnerGroupVault;
import org.eclipse.slm.vault.client.VaultClientFactory;
import org.eclipse.slm.vault.client.auth.VaultJwtAuthentication;
import org.eclipse.slm.vault.client.exceptions.VaultPermissionDeniedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

@Service
public class CredentialsManagerImpl implements CredentialsManager {

    private final static Logger LOG = LoggerFactory.getLogger(CredentialsManagerImpl.class);

    public static final String USER_GROUP_ENTITY_TYPE = "USER_GROUP";

    private final VaultClientFactory vaultClientFactory;

    private final CredentialLinkJpaRepository credentialLinkJpaRepository;

    private final CredentialOwnerJpaRepository credentialOwnerJpaRepository;

    public CredentialsManagerImpl(VaultClientFactory vaultClientFactory,
                                  CredentialLinkJpaRepository credentialLinkJpaRepository,
                                  CredentialOwnerJpaRepository credentialOwnerJpaRepository) {
        this.vaultClientFactory = vaultClientFactory;
        this.credentialLinkJpaRepository = credentialLinkJpaRepository;
        this.credentialOwnerJpaRepository = credentialOwnerJpaRepository;
    }

    @Override
    public List<CredentialReadDTO> getAllCredentialsForUser(List<String> userGroups, String jwtAccessToken) {
        var userCredentials = new ArrayList<CredentialReadDTO>();
        for (var owner : this.credentialOwnerJpaRepository.findByOwnerGroupIn(userGroups)) {
            try {
                userCredentials.add(this.getCredentialByIdForUser(owner.getCredentialId(), jwtAccessToken));
            } catch (CredentialNotFoundException | CredentialPermissionDeniedException e) {
                // Skip credentials that cannot be accessed
            }
        }
        return userCredentials;
    }

    @Override
    public CredentialReadDTO getCredentialByIdForUser(UUID credentialId, String jwtAccessToken)
            throws CredentialNotFoundException, CredentialPermissionDeniedException {
        // same answer as without access, so that it does not tell which ids exist
        var owner = this.credentialOwnerJpaRepository.findById(credentialId).orElseThrow(() ->
                new CredentialPermissionDeniedException("Access denied for credential with id '" + credentialId + "' or credential was not found"));
        try {
            var vaultAuthentication = new VaultJwtAuthentication(vaultClientFactory.getVaultUrl(), jwtAccessToken);
            var vaultCredentialRepository = new VaultCredentialRepository(vaultClientFactory.createClient(vaultAuthentication));
            var credential = vaultCredentialRepository.findCredential(credentialId, owner.getVaultPath()).orElseThrow(() -> new CredentialNotFoundException(credentialId));

            var entityLinks = this.credentialLinkJpaRepository.findByCredentialId(credentialId);
            var entityLinksDTO = CredentialMapper.INSTANCE.toReadDTO(entityLinks);
            var credentialReadDTO = CredentialMapper.INSTANCE.toReadDTO(credential, entityLinksDTO, owner);

            return credentialReadDTO;
        } catch (VaultPermissionDeniedException e) {
            throw new CredentialPermissionDeniedException("Access denied for credential with id '" + credentialId + "' or credential was not found", e);
        }
    }

    @Override
    public CredentialData getCredentialDataById(UUID credentialId, String impersonatedGroupId) throws CredentialNotFoundException, CredentialPermissionDeniedException {
        var owner = this.getOwnerOrThrow(credentialId);
        if (!owner.getOwnerGroup().equals(impersonatedGroupId)) {
            throw new CredentialPermissionDeniedException("Access denied for credential with id '" + credentialId + "' or credential was not found");
        }
        try {
            var vaultCredentialRepository = new VaultCredentialRepository(vaultClientFactory.createAdminClient());
            var credential = vaultCredentialRepository.findCredential(credentialId, owner.getVaultPath()).orElseThrow(() -> new CredentialNotFoundException(credentialId));

            return credential.getData();
        } catch (VaultPermissionDeniedException e) {
            throw new CredentialPermissionDeniedException("Access denied for credential with id '" + credentialId + "' or credential was not found", e);
        }
    }

    @Override
    public List<CredentialReadDTO> getCredentialsOfEntityForUser(String entityId, String entityType, String jwt) {
        var entityCredentialLinks = this.credentialLinkJpaRepository.findByEntityIdAndEntityType(entityId.toString(), entityType);
        var entityCredentials = new ArrayList<CredentialReadDTO>();
        for (var link : entityCredentialLinks) {
            var credentialId = link.getCredentialId();
            try {
                var credentialReadDTO = this.getCredentialByIdForUser(credentialId, jwt);
                entityCredentials.add(credentialReadDTO);
            } catch (CredentialNotFoundException | CredentialPermissionDeniedException e) {
                // Skip credentials that cannot be accessed
            }
        }

        return entityCredentials;
    }

    @Override
    public void createCredential(Credential credential, List<CredentialEntityLinkCreateDTO> linkedEntities, String fullPathOwnerGroupId) {
        this.storeCredentialOfOwner(credential, fullPathOwnerGroupId);
        // Add implicit link to user entity if not already present
        var optionalUserEntityLink = linkedEntities.stream().filter(linkedEntity -> linkedEntity.getEntityType().equals(USER_GROUP_ENTITY_TYPE)).findFirst();
        linkedEntities = new ArrayList<>(linkedEntities); // Make sure list is mutable
        if (optionalUserEntityLink.isEmpty()) {
            var credentialUserLink = new CredentialEntityLinkCreateDTO(USER_GROUP_ENTITY_TYPE, fullPathOwnerGroupId);
            linkedEntities.add(credentialUserLink);
        }
        // Store entity links
        for (var linkedEntity : linkedEntities) {
            this.linkCredentialToEntity(credential.getId(), linkedEntity);
        }
        LOG.info("Created credential with id '{}' for user group '{}' and linked it to entities: {}",
                credential.getId(), fullPathOwnerGroupId, linkedEntities);
    }

    /**
     * Stores the secret below the owner group and records the owner. An existing credential keeps its owner and path.
     *
     * @throws CredentialOwnerMismatchException if the credential exists and belongs to another group
     */
    private void storeCredentialOfOwner(Credential credential, String fullPathOwnerGroupId) {
        var vaultAdminClient = this.vaultClientFactory.createAdminClient();
        var vaultCredentialRepository = new VaultCredentialRepository(vaultAdminClient);

        var existingOwner = this.credentialOwnerJpaRepository.findById(credential.getId());
        if (existingOwner.isPresent()) {
            if (!existingOwner.get().getOwnerGroup().equals(fullPathOwnerGroupId)) {
                throw new CredentialOwnerMismatchException(credential.getId());
            }
            vaultCredentialRepository.saveCredential(credential, existingOwner.get().getVaultPath());
            return;
        }

        // Record the owner first: without it nobody would find a stored secret again
        var path = OwnerGroupVault.credentialPath(
                OwnerGroupVault.groupId(vaultAdminClient, fullPathOwnerGroupId), credential.getId());
        this.credentialOwnerJpaRepository.saveAndFlush(new CredentialOwner(credential.getId(), fullPathOwnerGroupId, path));
        try {
            vaultCredentialRepository.saveCredential(credential, path);
        } catch (RuntimeException e) {
            this.credentialOwnerJpaRepository.deleteById(credential.getId());
            throw e;
        }
    }

    private CredentialOwner getOwnerOrThrow(UUID credentialId) {
        return this.credentialOwnerJpaRepository.findById(credentialId)
                .orElseThrow(() -> new CredentialNotFoundException(credentialId));
    }

    @Override
    public long countCredentialsOfOwnerGroup(String fullPathOwnerGroupId) {
        return this.credentialOwnerJpaRepository.countByOwnerGroup(fullPathOwnerGroupId);
    }

    @Override
    public void deleteCredentialsOfOwnerGroup(String fullPathOwnerGroupId) {
        for (var owner : this.credentialOwnerJpaRepository.findByOwnerGroupIn(List.of(fullPathOwnerGroupId))) {
            this.deleteCredential(owner.getCredentialId());
        }
    }

    @Override
    public void deleteCredential(UUID credentialId) {
        // Find all links for the credential
        var credentialEntityLinks = this.credentialLinkJpaRepository.findByCredentialId(credentialId);
        this.credentialLinkJpaRepository.deleteAll(credentialEntityLinks);
        // Delete credential from Vault
        var vaultCredentialRepository = new VaultCredentialRepository(vaultClientFactory.createAdminClient());
        this.credentialOwnerJpaRepository.findById(credentialId).ifPresent(owner -> {
            vaultCredentialRepository.deleteCredential(owner.getVaultPath());
            this.credentialOwnerJpaRepository.delete(owner);
        });
        LOG.info("Deleted credential with id '{}'", credentialId);
    }

    @Override
    public void deleteCredentialForUser(UUID credentialId, String jwtAccessToken) {
        // Check if user has access to the credential
        this.getCredentialByIdForUser(credentialId, jwtAccessToken);
        // If no exception was thrown, the user has access and we can delete the credential
        this.deleteCredential(credentialId);
    }

    @Override
    public void deleteOrUnlinkCredentialOfEntity(UUID entityId, UUID credentialId) {
        var entityCredentialLinks = this.credentialLinkJpaRepository.findByCredentialId(credentialId);
        if (entityCredentialLinks.size() == 1) {
            // Only linked to this entity, delete credential
            this.deleteCredential(credentialId);
            LOG.info("Deleted credential with id '{}'", credentialId);
        } else {
            // Delete the links between the credential and the entity
            var linksToDelete = this.credentialLinkJpaRepository.findByEntityIdAndCredentialId(entityId.toString(), credentialId);
            this.credentialLinkJpaRepository.deleteAll(linksToDelete);
            LOG.info("Unlinked credential with id '{}' from entity '{}' of type '{}'", credentialId, entityId, linksToDelete.get(0).getEntityType());
        }
    }

    @Override
    public void deleteOrUnlinkCredentialsOfEntity(UUID entityId, String entityType) {
        var entityCredentialLinks = this.credentialLinkJpaRepository.findByEntityIdAndEntityType(entityId.toString(), entityType);
        for (var link : entityCredentialLinks) {
            var credentialId = link.getCredentialId();
            var allLinksForCredential = this.credentialLinkJpaRepository.findByCredentialId(credentialId);
            if (allLinksForCredential.size() <= 1) {
                // Only linked to this entity, delete credential
                this.deleteCredential(credentialId);
            }
            // Delete the link between the credential and the entity
            this.credentialLinkJpaRepository.delete(link);
            LOG.info("Unlinked credential with id '{}' from entity '{}' of type '{}'", credentialId, entityId, link.getEntityType());
        }
    }

    @Override
    public void linkCredentialToEntity(UUID credentialId, CredentialEntityLinkCreateDTO entityLink) {
        var existingLinks = this.credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(
                entityLink.getEntityId(),
                entityLink.getEntityType(),
                credentialId);
        if (!existingLinks.isEmpty()) {
            LOG.info("Credential '{}' already linked to entity '{}' of type '{}'", credentialId, entityLink.getEntityId(), entityLink.getEntityType());
            return;
        }
        var credentialEntityLink = new CredentialEntityLink(null, credentialId, entityLink.getEntityType(), entityLink.getEntityId());
        this.credentialLinkJpaRepository.save(credentialEntityLink);
        LOG.info("Linked credential '{}' to entity '{}' of type '{}'", credentialId, entityLink.getEntityId(), entityLink.getEntityType());
    }

    @Override
    public void deleteCredentialEntityLink(UUID credentialId, String entityType, String entityId, boolean deleteIfOrphaned) {
        // Get credential to check if it exists and to have a copy before deletion
        var owner = this.getOwnerOrThrow(credentialId);
        var vaultCredentialRepository = new VaultCredentialRepository(vaultClientFactory.createAdminClient());
        var credential = vaultCredentialRepository.findCredential(credentialId, owner.getVaultPath())
                .orElseThrow(() -> new CredentialNotFoundException(credentialId));
        // Delete the link between the credential and the entity
        var links = this.credentialLinkJpaRepository.findByEntityIdAndEntityTypeAndCredentialId(entityId, entityType, credentialId);
        if (links.isEmpty()) {
            LOG.info("No credential link found for credential '{}' and entity '{}' of type '{}'", credentialId, entityId, entityType);
        } else {
            this.credentialLinkJpaRepository.deleteAll(links);
            LOG.info("Deleted credential link for credential '{}' and entity '{}' of type '{}'", credentialId, entityId, entityType);
        }

        if (!deleteIfOrphaned) {
            return;
        }

        // Check if credential is orphaned (no remaining links or only linked to user groups)
        var remainingLinks = this.credentialLinkJpaRepository.findByCredentialId(credentialId);
        var isOrphanedByLinks = remainingLinks.stream()
                .allMatch(link -> USER_GROUP_ENTITY_TYPE.equals(link.getEntityType()));
        // Check if credential has no scopes
        var isOrphanedByScopes = credential.getScopesRaw().isEmpty();
        // Delete credential if orphaned
        if (isOrphanedByLinks && isOrphanedByScopes) {
            this.deleteCredential(credentialId);
            LOG.info("Deleted orphaned credential with id '{}'", credentialId);
        }
    }

    @Override
    public void addCredentialScopes(UUID credentialId, List<String> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            return;
        }
        var owner = this.getOwnerOrThrow(credentialId);
        var vaultCredentialRepository = new VaultCredentialRepository(vaultClientFactory.createAdminClient());
        var credential = vaultCredentialRepository.findCredential(credentialId, owner.getVaultPath())
                .orElseThrow(() -> new CredentialNotFoundException(credentialId));
        var updatedScopes = new LinkedHashSet<>(credential.getScopesRaw());
        updatedScopes.addAll(scopes);
        vaultCredentialRepository.updateCredentialScopes(
                credentialId,
                owner.getVaultPath(),
                new ArrayList<>(updatedScopes));
        LOG.info("Added scopes {} to credential '{}'", scopes, credentialId);
    }

    @Override
    public void removeCredentialScopes(UUID credentialId, List<String> scopes) {
        if (scopes == null || scopes.isEmpty()) {
            return;
        }
        var owner = this.getOwnerOrThrow(credentialId);
        var vaultCredentialRepository = new VaultCredentialRepository(vaultClientFactory.createAdminClient());
        var credential = vaultCredentialRepository.findCredential(credentialId, owner.getVaultPath())
                .orElseThrow(() -> new CredentialNotFoundException(credentialId));
        var updatedScopes = new LinkedHashSet<>(credential.getScopesRaw());
        updatedScopes.removeAll(scopes);
        vaultCredentialRepository.updateCredentialScopes(credentialId, owner.getVaultPath(), new ArrayList<>(updatedScopes));
        LOG.info("Removed scopes {} from credential '{}'", scopes, credentialId);
    }
}
