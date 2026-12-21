package org.eclipse.slm.common.access

/** A subject (group path or personal subject {@code /users/<id>}) and the level it has on an object. */
data class AccessGrant(
    val subject: String,
    val accessLevel: AccessLevel
)
