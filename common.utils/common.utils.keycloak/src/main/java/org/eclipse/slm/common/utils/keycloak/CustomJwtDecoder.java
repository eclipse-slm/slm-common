package org.eclipse.slm.common.utils.keycloak;

import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.util.Assert;
import org.springframework.web.client.RestTemplate;

public class CustomJwtDecoder {

    /**
     * Decoder that checks signature, expiry and issuer only. Resource servers should use
     * {@link #fromIssuer(String, OAuth2TokenValidator)} with an {@link AudienceValidator}.
     */
    public static JwtDecoder fromIssuer(String issuer) {
        return fromIssuer(issuer, null);
    }

    /**
     * @param additionalValidator further check of the token after signature, expiry and issuer, e.g. an
     *                            {@link AudienceValidator}; may be {@code null}
     */
    public static JwtDecoder fromIssuer(String issuer, OAuth2TokenValidator<Jwt> additionalValidator) {
        HttpComponentsClientHttpRequestFactory requestFactory = new HttpComponentsClientHttpRequestFactory();
        var restTemplate = new RestTemplate(requestFactory);

        Assert.hasText(issuer, "issuer cannot be empty");
        var jwtDecoder = NimbusJwtDecoder.withIssuerLocation(issuer).restOperations(restTemplate).build();
        jwtDecoder.setJwtValidator(validator(issuer, additionalValidator));

        return jwtDecoder;
    }

    static OAuth2TokenValidator<Jwt> validator(String issuer, OAuth2TokenValidator<Jwt> additionalValidator) {
        OAuth2TokenValidator<Jwt> issuerValidator = JwtValidators.createDefaultWithIssuer(issuer);
        return additionalValidator == null
                ? issuerValidator
                : new DelegatingOAuth2TokenValidator<>(issuerValidator, additionalValidator);
    }

}
