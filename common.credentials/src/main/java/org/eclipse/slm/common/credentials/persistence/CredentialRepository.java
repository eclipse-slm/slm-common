package org.eclipse.slm.common.credentials.persistence;

import org.eclipse.slm.common.credentials.model.Credential;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage of the secrets of credentials. The path of a credential is chosen when it is created
 * ({@link org.eclipse.slm.common.credentials.vault.OwnerGroupVault#credentialPath}) and kept in {@link CredentialOwner}.
 */
public interface CredentialRepository {

    /** Stores the credential at the path, an existing one is overwritten. */
    void saveCredential(Credential credential, String path);

    /**
     * @throws org.eclipse.slm.common.credentials.exceptions.CredentialNotFoundException if there is no secret at the path
     */
    Optional<Credential> findCredential(UUID id, String path);

    Credential findCredentialOrThrow(UUID id, String path);

    void deleteCredential(String path);

    void updateCredentialScopes(UUID credentialId, String path, List<String> scopes);
}
