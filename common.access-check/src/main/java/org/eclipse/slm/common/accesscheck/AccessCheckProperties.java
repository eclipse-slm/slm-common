package org.eclipse.slm.common.accesscheck;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Settings of the access check.
 *
 * @param resourceManagementUrl base URL of the Resource Management (internal), e.g.
 *                              {@code http://resource-management:9010}; without it there is no
 *                              {@link ResourceAccessClient}
 * @param cacheTtl              how long an answer is reused for the same token and resource (default 30 s): access
 *                              changes reach the service after at most this time
 * @param cacheSize             most cached answers (default 10000)
 * @param issuer                expected issuer of the tokens (the external realm URL Keycloak puts into every token);
 *                              checked if set
 * @param jwkSetUri             where to read the keys of Keycloak, usually over its internal URL, e.g.
 *                              {@code http://keycloak:8080/auth/realms/fabos/protocol/openid-connect/certs}; without it
 *                              no {@code JwtDecoder} is configured here
 * @param audiences             audiences of which the token must contain at least one (usually the Keycloak client
 *                              id of this service, or {@code basyx} for an AAS server); checked if set
 */
@ConfigurationProperties("slm.access-check")
public record AccessCheckProperties(String resourceManagementUrl, Duration cacheTtl, Integer cacheSize,
                                    String issuer, String jwkSetUri, List<String> audiences) {

    public AccessCheckProperties {
        cacheTtl = cacheTtl == null ? Duration.ofSeconds(30) : cacheTtl;
        cacheSize = cacheSize == null ? 10_000 : cacheSize;
        audiences = audiences == null ? List.of() : audiences.stream().filter(a -> a != null && !a.isBlank()).map(String::trim).toList();
    }
}
