package org.eclipse.slm.common.access

import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken

data class UserContext @JvmOverloads constructor(
    val groups: Set<String>,
    val isAdmin: Boolean,
    val accessToken: String = "",
    /** Role slm-system: may read and execute everything ({@code AccessMode.READ/EXECUTE}), but not change or delete; not an admin. */
    val isSystem: Boolean = false,
    /**
     * Subject of the token (claim {@code sub}). Its personal subject {@code /users/<userId>} counts like a group, so
     * service accounts (agents, devices), which are in no group, can be given access to single objects as well.
     */
    val userId: String? = null
) {

    /** The subjects access policies are matched against: the groups and the personal subject {@code /users/<userId>}. */
    val subjects: Set<String>
        get() = if (userId.isNullOrBlank()) groups else groups + (USER_SUBJECT_PREFIX + userId)

    companion object {
        /** Prefix of the personal subject of a user or service account: {@code /users/<sub>}. */
        const val USER_SUBJECT_PREFIX = "/users/"

        @JvmStatic
        fun fromJwt(jwt: JwtAuthenticationToken): UserContext = UserContext(
            KeycloakTokenUtil.getGroups(jwt),
            KeycloakTokenUtil.isAdmin(jwt),
            KeycloakTokenUtil.getToken(jwt),
            KeycloakTokenUtil.isSystem(jwt),
            KeycloakTokenUtil.getUserUuid(jwt)
        )
    }
}
