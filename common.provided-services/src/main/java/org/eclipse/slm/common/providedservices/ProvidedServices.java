package org.eclipse.slm.common.providedservices;

import java.util.List;
import java.util.Objects;

/**
 * What a playbook reports with {@code set_stats} under {@value ProvidedServicesParser#ARTIFACT_KEY}: the services it
 * installed and how they are reached. Built and checked by {@link ProvidedServicesParser}.
 *
 * @param version  format version, {@value ProvidedServicesParser#CURRENT_VERSION}
 * @param services the services; empty: none (anymore)
 */
public record ProvidedServices(int version, List<ProvidedService> services) {

    public ProvidedServices {
        services = services == null ? List.of() : List.copyOf(services);
    }

    /** No services. */
    public static ProvidedServices none() {
        return new ProvidedServices(ProvidedServicesParser.CURRENT_VERSION, List.of());
    }

    /** Whether any service has an interface (not named {@code isEmpty}, so that JSON mappers do not see a property). */
    public boolean hasInterfaces() {
        return services.stream().anyMatch(s -> !s.interfaces().isEmpty());
    }

    /**
     * A service.
     *
     * @param name       name, {@code ^[a-z][a-z0-9_]{0,31}$} without {@code __}
     * @param interfaces its interfaces
     */
    public record ProvidedService(String name, List<ServiceInterface> interfaces) {
        public ProvidedService {
            Objects.requireNonNull(name, "name");
            interfaces = interfaces == null ? List.of() : List.copyOf(interfaces);
        }
    }

    /**
     * An interface of a service. The host is never part of it: it is always the address of the resource.
     *
     * @param id          id, unique within the service, same rule as the service name
     * @param protocol    protocol
     * @param port        port, 1 to 65535
     * @param path        path for HTTP(S), starting with {@code /}; {@code null}: none
     * @param contentType content type; {@code null}: none
     * @param purposes    what the interface is for, as IRIs (short names are expanded by the parser)
     * @param security    security scheme
     */
    public record ServiceInterface(String id, Protocol protocol, int port, String path, String contentType,
                                   List<String> purposes, SecurityScheme security) {
        public ServiceInterface {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(protocol, "protocol");
            purposes = purposes == null ? List.of() : List.copyOf(purposes);
            security = security == null ? SecurityScheme.NOSEC : security;
        }
    }

    /** The protocols of an interface; {@link #value()} is the spelling in {@code slm_services}. */
    public enum Protocol {
        HTTP("http"), HTTPS("https"), MQTT("mqtt"), MQTTS("mqtts"), MODBUS_TCP("modbus-tcp"), OPCUA("opcua");

        private final String value;

        Protocol(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }

        public boolean isHttp() {
            return this == HTTP || this == HTTPS;
        }
    }

    /** The security schemes of an interface; {@link #value()} is the spelling in {@code slm_services}. */
    public enum SecurityScheme {
        NOSEC("nosec"), BASIC("basic"), BEARER("bearer");

        private final String value;

        SecurityScheme(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }
    }
}
