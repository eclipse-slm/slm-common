package org.eclipse.slm.common.accesscheck;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Configures the {@link ResourceAccessClient} ({@code slm.access-check.resource-management-url}) and a
 * {@link JwtDecoder} for the Keycloak tokens of the callers ({@code slm.access-check.jwk-set-uri}, issuer checked if
 * {@code slm.access-check.issuer} is set, audience if {@code slm.access-check.audiences} is set). The keys are read
 * over the internal URL of Keycloak, the issuer is its external URL, which Keycloak puts into every token (fixed hostname).
 */
@AutoConfiguration
@EnableConfigurationProperties(AccessCheckProperties.class)
public class AccessCheckAutoConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(AccessCheckAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "slm.access-check", name = "resource-management-url")
    public ResourceAccessClient resourceAccessClient(AccessCheckProperties properties) {
        return new ResourceAccessClient(RestClient.builder(), properties.resourceManagementUrl(),
                properties.cacheTtl(), properties.cacheSize());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "slm.access-check", name = "jwk-set-uri")
    public JwtDecoder accessCheckJwtDecoder(AccessCheckProperties properties) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri()).build();
        OAuth2TokenValidator<Jwt> validator = properties.issuer() == null || properties.issuer().isBlank()
                ? JwtValidators.createDefault()
                : JwtValidators.createDefaultWithIssuer(properties.issuer());
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validator, audienceValidator(properties)));
        return decoder;
    }

    /**
     * Accepts tokens whose {@code aud} claim contains one of {@code slm.access-check.audiences}; every token if none
     * is configured.
     */
    static OAuth2TokenValidator<Jwt> audienceValidator(AccessCheckProperties properties) {
        var audiences = properties.audiences();
        if (audiences.isEmpty()) {
            LOG.warn("slm.access-check.audiences is not set: the audience of the access tokens is not checked");
            return jwt -> OAuth2TokenValidatorResult.success();
        }
        return new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
                aud -> aud != null && aud.stream().anyMatch(audiences::contains));
    }
}
