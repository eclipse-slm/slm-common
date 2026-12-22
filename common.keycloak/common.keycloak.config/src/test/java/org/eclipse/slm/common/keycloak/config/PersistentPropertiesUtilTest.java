package org.eclipse.slm.common.keycloak.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PersistentPropertiesUtilTest {

    @TempDir
    Path directory;

    @Test
    void loadsAKeycloakConfigurationFile() throws Exception {
        var file = this.directory.resolve("slm-keycloak.json");
        Files.writeString(file, """
                {
                  "realm": "Fabos",
                  "auth-server-url": "https://keycloak.example/auth/",
                  "ssl-required": "external",
                  "resource": "slm",
                  "credentials": { "secret": "s3cret" },
                  "confidential-port": 0,
                  "unknown-property": true
                }
                """);

        var config = PersistentPropertiesUtil.loadFromFile(file.toFile(), KeycloakOidcConfig.class);

        assertThat(config).isNotNull();
        assertThat(config.getRealm()).isEqualTo("Fabos");
        assertThat(config.getAuthServerUrl()).isEqualTo("https://keycloak.example/auth/");
        assertThat(config.getResource()).isEqualTo("slm");
        assertThat(config.getCredentials().getSecret()).isEqualTo("s3cret");
        assertThat(config.getTokenServerUrl())
                .isEqualTo("https://keycloak.example/auth/realms/Fabos/protocol/openid-connect/token");
    }
}
