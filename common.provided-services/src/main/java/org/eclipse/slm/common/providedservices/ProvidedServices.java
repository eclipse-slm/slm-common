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
     * @param dataPoints  values that can be read or written at the interface; empty: none
     */
    public record ServiceInterface(String id, Protocol protocol, int port, String path, String contentType,
                                   List<String> purposes, SecurityScheme security, List<DataPoint> dataPoints) {
        public ServiceInterface {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(protocol, "protocol");
            purposes = purposes == null ? List.of() : List.copyOf(purposes);
            security = security == null ? SecurityScheme.NOSEC : security;
            dataPoints = dataPoints == null ? List.of() : List.copyOf(dataPoints);
        }

        /** An interface without data points. */
        public ServiceInterface(String id, Protocol protocol, int port, String path, String contentType,
                                List<String> purposes, SecurityScheme security) {
            this(id, protocol, port, path, contentType, purposes, security, List.of());
        }
    }

    /**
     * A data point of an interface (an OPC UA node, a Modbus register, a topic, ...).
     *
     * @param id        id, {@code ^[A-Za-z][A-Za-z0-9_]{0,63}$}, unique within the interface
     * @param address   where the value is; interpreted by the protocol
     * @param valueType {@code string}, {@code number}, {@code integer} or {@code boolean}; {@code null}: unknown
     * @param unit      unit; {@code null}: none
     * @param writable  whether the value can be written
     */
    public record DataPoint(String id, String address, String valueType, String unit, boolean writable) {
        public DataPoint {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(address, "address");
        }
    }

    /** The protocols of an interface; {@link #value()} is the spelling in {@code slm_services}. */
    public enum Protocol {
        HTTP("http"), HTTPS("https"), MQTT("mqtt"), MQTTS("mqtts"), MODBUS_TCP("modbus-tcp"), OPCUA("opcua"),
        /** Raw TCP (any socket protocol without a standard binding). */
        TCP("tcp");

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
