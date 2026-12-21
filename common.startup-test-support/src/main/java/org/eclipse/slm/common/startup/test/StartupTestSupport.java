package org.eclipse.slm.common.startup.test;

import com.rabbitmq.client.ConnectionFactory;
import com.sun.net.httpserver.HttpServer;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.mariadb.MariaDBContainer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/**
 * The surroundings a service needs to start: the systems it connects to while the application starts. MariaDB,
 * RabbitMQ and Consul are real containers; Keycloak is a stub that answers the OpenID configuration of the realm (the
 * services read it when they start). Vault, the object store and other clients are mocked in the test itself.
 * <p>
 * Usage in a test class (see {@link StartupTest}):
 * <pre>
 * static final StartupTestSupport.Environment ENV = StartupTestSupport.start("resource_management",
 *         "resource-management", Component.DATABASE, Component.RABBITMQ);
 *
 * &#64;DynamicPropertySource
 * static void properties(DynamicPropertyRegistry registry) { ENV.register(registry); }
 * </pre>
 */
public final class StartupTestSupport {

    public static final String TAG = "startup";

    /** The application.yml of the service without the import of its configuration from Consul. */
    public static final String CONFIG_LOCATION = "spring.config.location=file:target/startup-it/application.yml";

    /** Images of the containers (the versions of the stack of the installer). */
    private static final String MARIADB_IMAGE = "mariadb:11.8";
    private static final String RABBITMQ_IMAGE = "rabbitmq:4-alpine";
    private static final String CONSUL_IMAGE = "hashicorp/consul:2.1.1";

    /** Credentials of the broker (the services get them as properties). */
    private static final String RABBITMQ_USER = "myuser";
    private static final String RABBITMQ_PASSWORD = "secret";

    /** Exchanges the installer creates (role slm of the ansible collection, "Create RabbitMQ exchanges"). */
    private static final List<String> EXCHANGES = List.of("resources", "services", "notifications", "ansible", "change-requests");

    public enum Component { DATABASE, RABBITMQ }

    private static MariaDBContainer mariadb;
    private static GenericContainer<?> rabbitmq;
    private static GenericContainer<?> consul;
    private static HttpServer keycloakStub;

    private StartupTestSupport() { }

    /** What {@link #start} started; registers the addresses as properties of the test. */
    public record Environment(Set<Component> components, int keycloakPort) {

        public void register(DynamicPropertyRegistry registry) {
            registry.add("consul.host", consul::getHost);
            registry.add("consul.port", () -> consul.getMappedPort(8500));
            registry.add("deployment.url", () -> "http://localhost");
            if (components.contains(Component.DATABASE)) {
                registry.add("spring.datasource.url", () -> mariadb.getJdbcUrl() + "?sslMode=disable");
                registry.add("spring.datasource.username", mariadb::getUsername);
                registry.add("spring.datasource.password", mariadb::getPassword);
                registry.add("spring.jpa.hibernate.ddl-auto", () -> "update");
            }
            if (components.contains(Component.RABBITMQ)) {
                registry.add("spring.rabbitmq.host", rabbitmq::getHost);
                registry.add("spring.rabbitmq.port", () -> rabbitmq.getMappedPort(5672));
                registry.add("spring.rabbitmq.username", () -> RABBITMQ_USER);
                registry.add("spring.rabbitmq.password", () -> RABBITMQ_PASSWORD);
            }
        }
    }

    /**
     * Starts the containers and the Keycloak stub (once per JVM) and writes the configuration of the service.
     *
     * @param applicationName {@code spring.application.name} of the service (key of its configuration in Consul)
     * @param keycloakClientId client of the service in the realm
     * @param components what else the service needs besides Consul and Keycloak
     */
    public static synchronized Environment start(String applicationName, String keycloakClientId, Component... components) {
        Set<Component> needed = components.length == 0 ? EnumSet.noneOf(Component.class) : EnumSet.of(components[0], components);
        try {
            writeServiceConfig();
            if (needed.contains(Component.DATABASE) && mariadb == null) {
                mariadb = new MariaDBContainer(MARIADB_IMAGE);
                mariadb.start();
            }
            if (needed.contains(Component.RABBITMQ) && rabbitmq == null) {
                rabbitmq = new GenericContainer<>(RABBITMQ_IMAGE)
                        .withEnv("RABBITMQ_DEFAULT_USER", RABBITMQ_USER).withEnv("RABBITMQ_DEFAULT_PASS", RABBITMQ_PASSWORD)
                        .withExposedPorts(5672).waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));
                rabbitmq.start();
                declareExchanges();
            }
            if (consul == null) {
                consul = new GenericContainer<>(CONSUL_IMAGE).withExposedPorts(8500)
                        .waitingFor(Wait.forLogMessage(".*cluster leadership acquired.*", 1));
                consul.start();
            }
            if (keycloakStub == null) {
                startKeycloakStub();
            }
            putKeycloakConfig(applicationName, keycloakClientId);
        } catch (IOException | InterruptedException | TimeoutException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("The surroundings of the start-up test could not be started", e);
        }
        return new Environment(needed, keycloakStub.getAddress().getPort());
    }

    /**
     * The application.yml of the service is used (a test resource of the same name would shadow it on the classpath),
     * without {@code spring.config.import: consul:}: that needs the Consul agent of the installation.
     */
    private static void writeServiceConfig() throws IOException {
        var config = Path.of("target/startup-it/application.yml");
        Files.createDirectories(config.getParent());
        Files.writeString(config, Files.readString(Path.of("target/classes/application.yml"))
                .replaceAll("(?m)^\\s*import:\\s*\"?consul:\"?\\s*$", ""));
    }

    private static void declareExchanges() throws IOException, TimeoutException {
        var factory = new ConnectionFactory();
        factory.setHost(rabbitmq.getHost());
        factory.setPort(rabbitmq.getMappedPort(5672));
        factory.setUsername(RABBITMQ_USER);
        factory.setPassword(RABBITMQ_PASSWORD);
        try (var connection = factory.newConnection(); var channel = connection.createChannel()) {
            for (var exchange : EXCHANGES) {
                channel.exchangeDeclare(exchange, "topic", true);
            }
        }
    }

    /** Keycloak is not started: the services only read the OpenID configuration and the keys of the realm at start. */
    private static void startKeycloakStub() throws IOException, NoSuchAlgorithmException {
        keycloakStub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var publicKey = (RSAPublicKey) generator.generateKeyPair().getPublic();
        var encoder = Base64.getUrlEncoder().withoutPadding();
        var jwks = ("{\"keys\": [{\"kty\": \"RSA\", \"use\": \"sig\", \"alg\": \"RS256\", \"kid\": \"startup-test\", \"n\": \""
                + encoder.encodeToString(unsigned(publicKey.getModulus().toByteArray())) + "\", \"e\": \""
                + encoder.encodeToString(unsigned(publicKey.getPublicExponent().toByteArray())) + "\"}]}")
                .getBytes(StandardCharsets.UTF_8);
        var issuer = "http://localhost:" + keycloakStub.getAddress().getPort() + "/auth/realms/fabos";
        var configuration = ("{\"issuer\": \"" + issuer + "\", \"jwks_uri\": \"" + issuer + "/protocol/openid-connect/certs\", "
                + "\"token_endpoint\": \"" + issuer + "/protocol/openid-connect/token\", "
                + "\"authorization_endpoint\": \"" + issuer + "/protocol/openid-connect/auth\", "
                + "\"subject_types_supported\": [\"public\"], \"id_token_signing_alg_values_supported\": [\"RS256\"]}")
                .getBytes(StandardCharsets.UTF_8);
        keycloakStub.createContext("/", exchange -> {
            var response = exchange.getRequestURI().getPath().endsWith("/certs") ? jwks : configuration;
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        keycloakStub.start();
    }

    /** BigInteger.toByteArray() has a leading zero byte for positive numbers whose first bit is set. */
    private static byte[] unsigned(byte[] bytes) {
        if (bytes.length > 1 && bytes[0] == 0) {
            return java.util.Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return bytes;
    }

    /** Client configuration of the realm in the Consul KV, where the installer puts it (config/&lt;application&gt;/keycloak). */
    private static void putKeycloakConfig(String applicationName, String clientId) throws IOException, InterruptedException {
        var config = "{\"realm\": \"fabos\", \"auth-server-url\": \"http://localhost:" + keycloakStub.getAddress().getPort()
                + "/auth/\", \"ssl-required\": \"none\", \"resource\": \"" + clientId
                + "\", \"credentials\": {\"secret\": \"secret\"}, \"confidential-port\": 0}";
        var request = HttpRequest.newBuilder(URI.create("http://" + consul.getHost() + ":" + consul.getMappedPort(8500)
                        + "/v1/kv/config/" + applicationName + "/keycloak"))
                .PUT(HttpRequest.BodyPublishers.ofString(config)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Putting the Keycloak configuration into Consul failed: HTTP " + response.statusCode());
        }
    }
}
