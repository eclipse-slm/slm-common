package org.eclipse.slm.common.utils.keycloak;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.Assert;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks that an access token was issued for this service: its {@code aud} claim must contain at least one of the
 * accepted audiences (usually the Keycloak client id of the service, added to the tokens of the calling clients by an
 * audience mapper). Without it, every token of the realm would be accepted, also one that was only meant for another
 * resource server (e.g. the BaSyx APIs).
 * <p>
 * {@link Mode#WARN} accepts such tokens but logs the calling client ({@code azp}) once, so that missing audience
 * mappers can be found before switching to {@link Mode#ENFORCE}.
 */
public final class AudienceValidator implements OAuth2TokenValidator<Jwt> {

    private static final Logger LOG = LoggerFactory.getLogger(AudienceValidator.class);

    /** Most distinct calling clients remembered for the warnings of {@link Mode#WARN}. */
    private static final int MAX_WARNED_CLIENTS = 1000;

    public enum Mode {
        /** No check. */
        OFF,
        /** Tokens without an accepted audience are accepted, the calling client is logged once. */
        WARN,
        /** Tokens without an accepted audience are rejected. */
        ENFORCE;

        /**
         * @param value off, warn or enforce (case ignored); blank means {@code defaultMode}
         */
        public static Mode parse(String value, Mode defaultMode) {
            if (value == null || value.isBlank()) {
                return defaultMode;
            }
            try {
                return Mode.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "Unknown audience check mode '" + value + "' (expected off, warn or enforce)", e);
            }
        }
    }

    private final Set<String> acceptedAudiences;

    private final Mode mode;

    private final Set<String> warnedClients = ConcurrentHashMap.newKeySet();

    /**
     * @param acceptedAudiences audiences of which the token must contain at least one; blank entries are ignored
     * @param mode              what to do with a token without an accepted audience
     */
    public AudienceValidator(Collection<String> acceptedAudiences, Mode mode) {
        Assert.notNull(mode, "mode cannot be null");
        this.acceptedAudiences = acceptedAudiences == null ? Set.of() : acceptedAudiences.stream()
                .filter(a -> a != null && !a.isBlank()).map(String::trim)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        Assert.isTrue(mode == Mode.OFF || !this.acceptedAudiences.isEmpty(),
                "at least one accepted audience is needed for the audience check");
        this.mode = mode;
    }

    public Set<String> getAcceptedAudiences() {
        return acceptedAudiences;
    }

    public Mode getMode() {
        return mode;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (mode == Mode.OFF) {
            return OAuth2TokenValidatorResult.success();
        }
        List<String> audiences = jwt.getAudience();
        if (audiences != null && audiences.stream().anyMatch(acceptedAudiences::contains)) {
            return OAuth2TokenValidatorResult.success();
        }
        String client = String.valueOf(jwt.getClaimAsString("azp"));
        if (mode == Mode.WARN) {
            if (warnedClients.size() < MAX_WARNED_CLIENTS && warnedClients.add(client)) {
                LOG.warn("Access token of client '{}' has none of the accepted audiences {} (aud={}); accepted only "
                        + "because the audience check is in mode 'warn'", client, acceptedAudiences, audiences);
            }
            return OAuth2TokenValidatorResult.success();
        }
        LOG.debug("Rejected access token of client '{}': none of the accepted audiences {} (aud={})",
                client, acceptedAudiences, audiences);
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN,
                "The token was not issued for this service (audience)", null));
    }
}
