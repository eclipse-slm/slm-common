package org.eclipse.slm.common.accesscheck;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AccessCheckAudienceTest {

    private static Jwt token(String... audiences) {
        var builder = Jwt.withTokenValue("t").header("alg", "RS256").subject("user")
                .issuedAt(Instant.now().minusSeconds(10)).expiresAt(Instant.now().plusSeconds(300));
        if (audiences.length > 0) {
            builder.audience(Arrays.asList(audiences));
        }
        return builder.build();
    }

    private static AccessCheckProperties properties(List<String> audiences) {
        return new AccessCheckProperties(null, null, null, null, "http://keycloak/certs", audiences);
    }

    @Test
    void checksAudienceIfConfigured() {
        var validator = AccessCheckAutoConfiguration.audienceValidator(properties(List.of("basyx", " ")));

        assertThat(validator.validate(token("account", "basyx")).hasErrors()).isFalse();
        assertThat(validator.validate(token("service_management")).hasErrors()).isTrue();
        assertThat(validator.validate(token()).hasErrors()).isTrue();
    }

    @Test
    void acceptsEveryAudienceIfNotConfigured() {
        var validator = AccessCheckAutoConfiguration.audienceValidator(properties(null));

        assertThat(validator.validate(token("anything")).hasErrors()).isFalse();
    }
}
