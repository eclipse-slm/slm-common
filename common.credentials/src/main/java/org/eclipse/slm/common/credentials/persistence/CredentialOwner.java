package org.eclipse.slm.common.credentials.persistence;

import jakarta.persistence.*;
import org.springframework.data.domain.Persistable;

import java.util.UUID;

/** Owner group of a credential and the path of its secret in the Vault engine {@code credentials}. */
@Entity
@Table(name = "credential_owner", indexes = @Index(name = "idx_credential_owner_group", columnList = "owner_group"))
public class CredentialOwner implements Persistable<UUID> {

    @Id
    @Column(name = "credential_id", nullable = false, length = 36)
    private UUID credentialId;

    /** Full path of the owner group, e.g. {@code /users/<user id>}. */
    @Column(name = "owner_group", nullable = false, length = 200)
    private String ownerGroup;

    @Column(name = "vault_path", nullable = false, length = 200)
    private String vaultPath;

    /** Saving a new object always inserts: a second one with the same id fails instead of taking the credential over. */
    @Transient
    private boolean isNew = true;

    protected CredentialOwner() {
    }

    public CredentialOwner(UUID credentialId, String ownerGroup, String vaultPath) {
        this.credentialId = credentialId;
        this.ownerGroup = ownerGroup;
        this.vaultPath = vaultPath;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public UUID getId() {
        return this.credentialId;
    }

    @Override
    public boolean isNew() {
        return this.isNew;
    }

    public UUID getCredentialId() {
        return this.credentialId;
    }

    public String getOwnerGroup() {
        return this.ownerGroup;
    }

    public String getVaultPath() {
        return this.vaultPath;
    }
}
