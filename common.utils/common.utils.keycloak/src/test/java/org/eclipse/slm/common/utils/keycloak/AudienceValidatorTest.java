package org.eclipse.slm.common.utils.keycloak;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AudienceValidatorTest {

    private static final String ISSUER = "https://slm.example/auth/realms/fabos";

    private static Jwt token(String issuer, List<String> audiences) {
        var builder = Jwt.withTokenValue("t").header("alg", "RS256").issuer(issuer).subject("user")
                .claim("azp", "some-client").issuedAt(Instant.now().minusSeconds(10))
                .expiresAt(Instant.now().plusSeconds(300));
        if (audiences != null) {
            builder.audience(audiences);
        }
        return builder.build();
    }

    @Test
    void enforceAcceptsTokenWithOneAcceptedAudience() {
        var validator = new AudienceValidator(List.of("service_management", "extra"), AudienceValidator.Mode.ENFORCE);

        assertThat(validator.validate(token(ISSUER, List.of("basyx", "service_management"))).hasErrors()).isFalse();
        assertThat(validator.validate(token(ISSUER, List.of("extra"))).hasErrors()).isFalse();
    }

    @Test
    void enforceRejectsTokenForAnotherResourceServer() {
        var validator = new AudienceValidator(List.of("service_management"), AudienceValidator.Mode.ENFORCE);

        var result = validator.validate(token(ISSUER, List.of("basyx")));

        assertThat(result.hasErrors()).isTrue();
        assertThat(result.getErrors()).extracting(e -> e.getErrorCode()).containsExactly("invalid_token");
    }

    @Test
    void enforceRejectsTokenWithoutAudience() {
        var validator = new AudienceValidator(List.of("service_management"), AudienceValidator.Mode.ENFORCE);

        assertThat(validator.validate(token(ISSUER, null)).hasErrors()).isTrue();
    }

    @Test
    void warnAndOffAcceptEveryToken() {
        var warn = new AudienceValidator(List.of("service_management"), AudienceValidator.Mode.WARN);
        var off = new AudienceValidator(List.of(), AudienceValidator.Mode.OFF);

        assertThat(warn.validate(token(ISSUER, List.of("basyx"))).hasErrors()).isFalse();
        // logged once per client, still accepted
        assertThat(warn.validate(token(ISSUER, List.of("basyx"))).hasErrors()).isFalse();
        assertThat(off.validate(token(ISSUER, null)).hasErrors()).isFalse();
    }

    @Test
    void blankAudiencesAreIgnoredAndCheckNeedsOne() {
        var validator = new AudienceValidator(List.of(" a ", ""), AudienceValidator.Mode.ENFORCE);
        assertThat(validator.getAcceptedAudiences()).isEqualTo(Set.of("a"));

        assertThatThrownBy(() -> new AudienceValidator(List.of(" "), AudienceValidator.Mode.ENFORCE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parsesMode() {
        assertThat(AudienceValidator.Mode.parse("Enforce", AudienceValidator.Mode.WARN))
                .isEqualTo(AudienceValidator.Mode.ENFORCE);
        assertThat(AudienceValidator.Mode.parse(" ", AudienceValidator.Mode.WARN)).isEqualTo(AudienceValidator.Mode.WARN);
        assertThatThrownBy(() -> AudienceValidator.Mode.parse("strict", AudienceValidator.Mode.WARN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void decoderValidatorChecksIssuerAndAudience() {
        var validator = CustomJwtDecoder.validator(ISSUER,
                new AudienceValidator(List.of("service_management"), AudienceValidator.Mode.ENFORCE));

        assertThat(validator.validate(token(ISSUER, List.of("service_management"))).hasErrors()).isFalse();
        assertThat(validator.validate(token(ISSUER, List.of("basyx"))).hasErrors()).isTrue();
        assertThat(validator.validate(token("https://other/realms/x", List.of("service_management"))).hasErrors())
                .isTrue();
    }
}
