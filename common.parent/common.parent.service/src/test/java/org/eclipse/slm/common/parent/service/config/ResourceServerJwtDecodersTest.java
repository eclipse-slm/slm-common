package org.eclipse.slm.common.parent.service.config;

import org.eclipse.slm.common.utils.keycloak.AudienceValidator;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ResourceServerJwtDecodersTest {

    private static final String ISSUER = "https://slm.example/auth/realms/fabos";

    private final Map<String, AudienceValidator> validators = new HashMap<>();

    private ResourceServerJwtDecoders decoders(String ownClientId, AudienceValidator.Mode mode, List<String> additional) {
        return new ResourceServerJwtDecoders(List.of(ISSUER + "/"), issuer -> ownClientId, mode, additional,
                (issuer, validator) -> {
                    validators.put(issuer, validator);
                    return mock(JwtDecoder.class);
                });
    }

    @Test
    void acceptsOwnClientIdAndAdditionalAudiences() {
        decoders("service_management", AudienceValidator.Mode.ENFORCE, List.of("slm-extra", " "));

        var validator = validators.get(ISSUER + "/");
        assertThat(validator.getMode()).isEqualTo(AudienceValidator.Mode.ENFORCE);
        assertThat(validator.getAcceptedAudiences()).isEqualTo(Set.of("service_management", "slm-extra"));
    }

    @Test
    void returnsDecoderOnlyForConfiguredIssuer() {
        var decoders = decoders("service_management", AudienceValidator.Mode.WARN, List.of());

        assertThat(decoders.forIssuer(ISSUER)).isNotNull();
        assertThat(decoders.forIssuer(ISSUER + "/")).isSameAs(decoders.forIssuer(ISSUER));
        assertThat(decoders.getIssuers()).containsExactly(ISSUER);
        assertThatThrownBy(() -> decoders.forIssuer("https://attacker.example/realms/x"))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoders.forIssuer(null)).isInstanceOf(JwtException.class);
    }

    @Test
    void disablesCheckWithoutAnyAudience() {
        decoders(null, AudienceValidator.Mode.ENFORCE, List.of());

        assertThat(validators.get(ISSUER + "/").getMode()).isEqualTo(AudienceValidator.Mode.OFF);
    }
}
