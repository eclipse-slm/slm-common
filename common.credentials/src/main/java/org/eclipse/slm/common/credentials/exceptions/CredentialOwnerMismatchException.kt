package org.eclipse.slm.common.credentials.exceptions

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus
import java.util.UUID

/** An existing credential was to be stored for another owner group than its own. */
@ResponseStatus(HttpStatus.CONFLICT)
class CredentialOwnerMismatchException(credentialId: UUID) :
    RuntimeException("Credential with id '$credentialId' exists and belongs to another owner group")
