package org.eclipse.slm.common.providedservices;

import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultQualifier;
import org.eclipse.slm.aas.submodeltemplates.aid.AidDataPoint;
import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;
import org.eclipse.slm.aas.submodeltemplates.aid.AidProtocol;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSecurityScheme;
import org.eclipse.slm.common.providedservices.ProvidedServices.Protocol;
import org.eclipse.slm.common.providedservices.ProvidedServices.SecurityScheme;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Maps {@link ProvidedServices} to the interfaces of an Asset Interfaces Description ({@link AidInterfaceSpec}, built
 * into a submodel by the AAS SDK's {@code AidSubmodelBuilder}).
 */
public final class ProvidedServicesAid {

    /** The qualifier type that records who reported an interface, e.g. {@code capability:<id>}. */
    public static final String SOURCE_QUALIFIER_TYPE = "SLM/Source";

    private ProvidedServicesAid() {
    }

    /** The idShort of an interface in the AID: {@code <service>__<interface id>}. */
    public static String interfaceIdShort(String serviceName, String interfaceId) {
        return serviceName + "__" + interfaceId;
    }

    /**
     * The AID interfaces of the services.
     *
     * @param host   address of the resource the services run on (IPv6 without brackets is fine)
     * @param source value of the {@value #SOURCE_QUALIFIER_TYPE} qualifier, e.g. {@code capability:<id>}
     */
    public static List<AidInterfaceSpec> toInterfaces(ProvidedServices services, String host, String source) {
        Objects.requireNonNull(services, "services");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(source, "source");
        var qualifier = new DefaultQualifier.Builder().type(SOURCE_QUALIFIER_TYPE).valueType(DataTypeDefXsd.STRING)
                .value(source).build();
        var result = new ArrayList<AidInterfaceSpec>();
        for (var service : services.services()) {
            for (var itf : service.interfaces()) {
                result.add(new AidInterfaceSpec(interfaceIdShort(service.name(), itf.id()), service.name(),
                        protocol(itf.protocol()), host, itf.port(), itf.path(), itf.contentType(), itf.purposes(),
                        security(itf.security()), List.of(qualifier), dataPoints(itf)));
            }
        }
        return result;
    }

    private static List<AidDataPoint> dataPoints(ProvidedServices.ServiceInterface itf) {
        return itf.dataPoints().stream()
                .map(d -> new AidDataPoint(d.id(), d.address(), d.valueType(), d.unit(), d.writable())).toList();
    }

    private static AidProtocol protocol(Protocol protocol) {
        return switch (protocol) {
            case HTTP -> AidProtocol.HTTP;
            case HTTPS -> AidProtocol.HTTPS;
            case MQTT -> AidProtocol.MQTT;
            case MQTTS -> AidProtocol.MQTTS;
            case MODBUS_TCP -> AidProtocol.MODBUS_TCP;
            case OPCUA -> AidProtocol.OPCUA;
            case TCP -> AidProtocol.TCP;
        };
    }

    private static AidSecurityScheme security(SecurityScheme scheme) {
        return switch (scheme) {
            case NOSEC -> AidSecurityScheme.NOSEC;
            case BASIC -> AidSecurityScheme.BASIC;
            case BEARER -> AidSecurityScheme.BEARER;
        };
    }
}
