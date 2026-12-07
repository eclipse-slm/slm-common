# slm-common

Shared modules of the Eclipse SLM services: the base for services and their clients,
security (Keycloak, multiple tenants, API keys), messaging, credentials, persistence and
REST helpers. The core services in [eclipse-slm/slm](https://github.com/eclipse-slm/slm),
the [Ansible service](https://github.com/eclipse-slm/slm-ansible-service) and other
services build on them.

| Module | Content |
|---|---|
| `common.parent.service` | Base of a service: web security (Keycloak tenants, API keys), Jackson, OpenAPI, actuator, system variables. Consul is optional. |
| `common.parent.client` | Base of a service client (`AbstractApiClient`) |
| `common.restclient` | Feign support: authentication interceptors, error decoding, client factory |
| `common.restserver` | Authorization annotations for REST endpoints |
| `common.keycloak.*` | Keycloak tenant configuration, service account client, Testcontainers support |
| `common.credentials` | Credential model and the Vault backed repository |
| `common.messaging` | RabbitMQ events, exchanges, listeners and senders |
| `common.access` | Access control policies |
| `common.model` | Base entities, state transitions, system variables, deployment types |
| `common.minio.*` | Client for the S3 object storage |
| `common.database.testing` | MariaDB Testcontainer |
| `common.utils.*` | File, Jackson and Keycloak token utilities |
| `common.openapi-spec-test-support` | Generation of OpenAPI specifications in tests |

All artifacts have the group `org.eclipse.slm` and the package `org.eclipse.slm.common.*`.
Versions follow semantic versioning, starting with `1.0.0`; snapshots are published to
`https://central.sonatype.com/repository/maven-snapshots/`.

```xml
<dependency>
    <groupId>org.eclipse.slm</groupId>
    <artifactId>common.parent.service</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

## Build

```
mvn verify -Dgpg.skip=true
```

## Release

`main` always carries the next version as snapshot (`X.Y.Z-SNAPSHOT`). Tagging a commit
with `X.Y.Z` publishes that version to Maven Central and creates the GitHub release
(`.github/workflows/release.yml`). A release build fails if the project or any dependency
is a snapshot. Afterwards raise `main` to the next snapshot.

## History

The modules were part of `eclipse-slm/slm` (directory `common/`) until 2026-12 and were
moved here with their history.
