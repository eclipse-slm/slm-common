package org.eclipse.slm.common.parent.service.config;

import org.eclipse.slm.common.keycloak.config.KeycloakOidcConfig;
import org.eclipse.slm.common.keycloak.config.MultiTenantKeycloakRegistration;
import org.eclipse.slm.common.keycloak.config.jwt.IssuerProperties;
import org.eclipse.slm.common.utils.keycloak.AudienceValidator;
import org.eclipse.slm.common.utils.keycloak.CustomJwtDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import java.net.URL;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The {@link JwtDecoder}s of the resource server, one per configured Keycloak realm (issuer). Besides signature,
 * expiry and issuer they check the audience ({@link AudienceValidator}): the token must be issued for this service,
 * i.e. its {@code aud} claim contains the service's own Keycloak client id ({@code resource} of the realm
 * configuration) or one of {@code security.jwt.audience.additional}.
 * <p>
 * {@code security.jwt.audience.mode}: {@code enforce} rejects other tokens, {@code warn} (default) only logs their
 * clients, {@code off} skips the check.
 * <p>
 * Tokens of issuers that are not configured are rejected: use {@link #forIssuer(String)} for every bearer token the
 * service accepts (HTTP and other channels such as WebSocket).
 */
@Component
public class ResourceServerJwtDecoders {

    private static final Logger LOG = LoggerFactory.getLogger(ResourceServerJwtDecoders.class);

    private final Map<String, JwtDecoder> decodersByIssuer;

    @Autowired
    public ResourceServerJwtDecoders(MultiTenantKeycloakRegistration multiTenantKeycloakRegistration,
                                     @Value("${security.jwt.audience.mode:warn}") String mode,
                                     @Value("${security.jwt.audience.additional:}") String[] additionalAudiences) {
        this(issuers(multiTenantKeycloakRegistration),
                issuer -> ownClientId(multiTenantKeycloakRegistration.getOidcConfigByIssuer(issuer)),
                AudienceValidator.Mode.parse(mode, AudienceValidator.Mode.WARN),
                additionalAudiences == null ? List.of() : Arrays.asList(additionalAudiences),
                CustomJwtDecoder::fromIssuer);
    }

    ResourceServerJwtDecoders(List<String> issuers, Function<String, String> ownClientIdOfIssuer,
                              AudienceValidator.Mode mode, List<String> additionalAudiences,
                              BiFunction<String, AudienceValidator, JwtDecoder> decoderFactory) {
        var decoders = new LinkedHashMap<String, JwtDecoder>();
        for (var issuer : issuers) {
            Set<String> audiences = new LinkedHashSet<>();
            var ownClientId = ownClientIdOfIssuer.apply(issuer);
            if (ownClientId != null && !ownClientId.isBlank()) {
                audiences.add(ownClientId);
            }
            additionalAudiences.stream().filter(a -> a != null && !a.isBlank()).map(String::trim)
                    .forEach(audiences::add);
            var effectiveMode = mode;
            if (audiences.isEmpty() && mode != AudienceValidator.Mode.OFF) {
                LOG.warn("No audience known for issuer '{}' (no client id in the realm configuration and no "
                        + "security.jwt.audience.additional): audience check disabled for it", issuer);
                effectiveMode = AudienceValidator.Mode.OFF;
            }
            var validator = new AudienceValidator(audiences, effectiveMode);
            LOG.info("Access tokens of issuer '{}': audience check '{}', accepted audiences {}",
                    issuer, effectiveMode.name().toLowerCase(), audiences);
            decoders.put(normalize(issuer), decoderFactory.apply(issuer, validator));
        }
        this.decodersByIssuer = Map.copyOf(decoders);
    }

    /**
     * @param issuer issuer of the token ({@code iss} claim or what the client states); a trailing "/" is ignored
     * @return the decoder of the configured realm with this issuer
     * @throws JwtException if no realm with this issuer is configured
     */
    public JwtDecoder forIssuer(String issuer) {
        var decoder = issuer == null ? null : decodersByIssuer.get(normalize(issuer));
        if (decoder == null) {
            throw new JwtException("Issuer of the token is not accepted");
        }
        return decoder;
    }

    /**
     * @return the issuers (realm URLs) whose tokens are accepted, as configured
     */
    public Set<String> getIssuers() {
        return decodersByIssuer.keySet();
    }

    private static List<String> issuers(MultiTenantKeycloakRegistration registration) {
        return registration.getIssuers().stream().map(IssuerProperties::getUri).map(URL::toString).toList();
    }

    private static String ownClientId(KeycloakOidcConfig config) {
        return config == null ? null : config.getResource();
    }

    static String normalize(String issuer) {
        var trimmed = issuer.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
