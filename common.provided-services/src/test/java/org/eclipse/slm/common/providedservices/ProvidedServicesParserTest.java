package org.eclipse.slm.common.providedservices;

import org.eclipse.slm.aas.submodeltemplates.aid.AidProtocol;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSecurityScheme;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSubmodelBuilder;
import org.eclipse.slm.common.providedservices.ProvidedServices.Protocol;
import org.eclipse.slm.common.providedservices.ProvidedServices.SecurityScheme;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProvidedServicesParserTest {

    /** cc-base's report, as the artifact data of a job arrives (numbers may be strings). */
    private static Map<String, Object> nodeExporter() {
        var itf = new HashMap<String, Object>();
        itf.put("id", "metrics");
        itf.put("protocol", "http");
        itf.put("port", 9100);
        itf.put("path", "/metrics");
        itf.put("content_type", "text/plain");
        itf.put("purposes", List.of("prometheus-metrics"));
        var service = new HashMap<String, Object>(Map.of("name", "node_exporter", "interfaces", List.of(itf)));
        return new HashMap<>(Map.of("version", 1, "services", List.of(service)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstInterface(Map<String, Object> root) {
        var service = ((List<Map<String, Object>>) root.get("services")).get(0);
        return ((List<Map<String, Object>>) service.get("interfaces")).get(0);
    }

    private static void assertInvalid(Map<String, Object> value, String path, String message) {
        assertThatThrownBy(() -> ProvidedServicesParser.parse(value))
                .isInstanceOf(InvalidProvidedServicesException.class)
                .hasMessageContaining(message)
                .satisfies(e -> assertThat(((InvalidProvidedServicesException) e).getPath()).isEqualTo(path));
    }

    @Test
    void parsesTheReportOfCcBase() throws Exception {
        var services = ProvidedServicesParser.parse(nodeExporter());

        assertThat(services.version()).isEqualTo(1);
        assertThat(services.services()).singleElement().satisfies(s -> {
            assertThat(s.name()).isEqualTo("node_exporter");
            assertThat(s.interfaces()).singleElement().satisfies(i -> {
                assertThat(i.id()).isEqualTo("metrics");
                assertThat(i.protocol()).isEqualTo(Protocol.HTTP);
                assertThat(i.port()).isEqualTo(9100);
                assertThat(i.path()).isEqualTo("/metrics");
                assertThat(i.contentType()).isEqualTo("text/plain");
                assertThat(i.purposes()).containsExactly(Purposes.PROMETHEUS_METRICS);
                assertThat(i.security()).isEqualTo(SecurityScheme.NOSEC);
            });
        });
    }

    @Test
    void acceptsNumbersAsStringsIrisAndNoServices() throws Exception {
        var value = nodeExporter();
        value.put("version", "1");
        firstInterface(value).put("port", "9100");
        firstInterface(value).put("purposes", List.of("https://example.com/purpose", "api"));
        firstInterface(value).put("security", "bearer");

        var itf = ProvidedServicesParser.parse(value).services().get(0).interfaces().get(0);
        assertThat(itf.port()).isEqualTo(9100);
        assertThat(itf.purposes()).containsExactly("https://example.com/purpose", Purposes.API);
        assertThat(itf.security()).isEqualTo(SecurityScheme.BEARER);

        var none = ProvidedServicesParser.parse(Map.of("version", 1, "services", List.of()));
        assertThat(none.hasInterfaces()).isFalse();
    }

    @Test
    void namesTheFirstProblem() {
        var unknownRoot = nodeExporter();
        unknownRoot.put("servcies", List.of());
        assertInvalid(unknownRoot, "servcies", "unknown key");

        var host = nodeExporter();
        firstInterface(host).put("host", "10.0.0.1");
        assertInvalid(host, "services[0].interfaces[0].host", "unknown key");

        var port = nodeExporter();
        firstInterface(port).put("port", 70000);
        assertInvalid(port, "services[0].interfaces[0].port", "between 1 and 65535");

        var protocol = nodeExporter();
        firstInterface(protocol).put("protocol", "ftp");
        assertInvalid(protocol, "services[0].interfaces[0].protocol", "not one of");

        var pathForMqtt = nodeExporter();
        firstInterface(pathForMqtt).put("protocol", "mqtt");
        assertInvalid(pathForMqtt, "services[0].interfaces[0].path", "only allowed for http");

        var relativePath = nodeExporter();
        firstInterface(relativePath).put("path", "metrics");
        assertInvalid(relativePath, "services[0].interfaces[0].path", "must start with '/'");

        var purpose = nodeExporter();
        firstInterface(purpose).put("purposes", List.of("metrics"));
        assertInvalid(purpose, "services[0].interfaces[0].purposes[0]", "unknown purpose");

        var masked = nodeExporter();
        firstInterface(masked).put("content_type", "********");
        assertInvalid(masked, "services[0].interfaces[0].content_type", "masked");

        var name = nodeExporter();
        firstInterface(name).put("id", "my__metrics");
        assertInvalid(name, "services[0].interfaces[0].id", "must not contain '__'");

        var version = nodeExporter();
        version.put("version", 2);
        assertInvalid(version, "version", "unsupported version");

        assertThatThrownBy(() -> ProvidedServicesParser.parse("text"))
                .isInstanceOf(InvalidProvidedServicesException.class).hasMessageContaining("expected an object");
    }

    @Test
    void rejectsDuplicates() {
        var services = nodeExporter();
        @SuppressWarnings("unchecked")
        var list = (List<Object>) services.get("services");
        services.put("services", List.of(list.get(0), list.get(0)));
        assertInvalid(services, "services[1].name", "duplicate service name");
    }

    @Test
    void mapsToAidInterfacesThatTheSdkBuilds() throws Exception {
        var services = ProvidedServicesParser.parse(nodeExporter());

        var interfaces = ProvidedServicesAid.toInterfaces(services, "fd00::5", "capability:42");

        assertThat(interfaces).singleElement().satisfies(i -> {
            assertThat(i.idShort()).isEqualTo("node_exporter__metrics");
            assertThat(i.title()).isEqualTo("node_exporter");
            assertThat(i.protocol()).isEqualTo(AidProtocol.HTTP);
            assertThat(i.base()).isEqualTo("http://[fd00::5]:9100");
            assertThat(i.security()).isEqualTo(AidSecurityScheme.NOSEC);
            assertThat(i.purposeIris()).containsExactly(Purposes.PROMETHEUS_METRICS);
            assertThat(i.qualifiers()).singleElement().satisfies(q -> {
                assertThat(q.getType()).isEqualTo("SLM/Source");
                assertThat(q.getValue()).isEqualTo("capability:42");
            });
        });
        assertThat(AidSubmodelBuilder.build("AssetInterfacesDescription-1", interfaces).getSubmodelElements()).hasSize(1);
    }

    private static Map<String, Object> tcpWithDataPoints() {
        var root = nodeExporter();
        var itf = firstInterface(root);
        itf.put("protocol", "tcp");
        itf.put("port", 3000);
        itf.remove("path");
        itf.put("data_points", List.of(
                Map.of("id", "press_state", "address", "STATE?", "value_type", "string"),
                Map.of("id", "force", "address", "FORCE", "value_type", "number", "unit", "N", "writable", true)));
        return root;
    }

    @Test
    void parsesTcpWithDataPointsAndMapsThemToAid() throws Exception {
        var services = ProvidedServicesParser.parse(tcpWithDataPoints());

        var itf = services.services().get(0).interfaces().get(0);
        assertThat(itf.protocol()).isEqualTo(Protocol.TCP);
        assertThat(itf.dataPoints()).hasSize(2);
        assertThat(itf.dataPoints().get(0).writable()).isFalse();
        assertThat(itf.dataPoints().get(1).unit()).isEqualTo("N");

        var interfaces = ProvidedServicesAid.toInterfaces(services, "10.0.0.7", "capability:1");
        assertThat(interfaces.get(0).protocol()).isEqualTo(AidProtocol.TCP);
        assertThat(interfaces.get(0).base()).isEqualTo("tcp://10.0.0.7:3000");
        assertThat(interfaces.get(0).dataPoints()).hasSize(2);
        assertThat(AidSubmodelBuilder.build("AssetInterfacesDescription-1", interfaces).getSubmodelElements()).hasSize(1);
    }

    @Test
    void rejectsInvalidDataPoints() {
        var noPath = tcpWithDataPoints();
        firstInterface(noPath).put("path", "/x");
        assertInvalid(noPath, "services[0].interfaces[0].path", "only allowed for http");

        var badType = tcpWithDataPoints();
        firstInterface(badType).put("data_points", List.of(Map.of("id", "a", "address", "x", "value_type", "float")));
        assertInvalid(badType, "services[0].interfaces[0].data_points[0].value_type", "not one of");

        var unknown = tcpWithDataPoints();
        firstInterface(unknown).put("data_points", List.of(Map.of("id", "a", "address", "x", "foo", 1)));
        assertInvalid(unknown, "services[0].interfaces[0].data_points[0].foo", "unknown key");

        var duplicate = tcpWithDataPoints();
        var dp = Map.of("id", "a", "address", "x");
        firstInterface(duplicate).put("data_points", List.of(dp, dp));
        assertInvalid(duplicate, "services[0].interfaces[0].data_points[1].id", "duplicate data point id");

        var badId = tcpWithDataPoints();
        firstInterface(badId).put("data_points", List.of(Map.of("id", "1a", "address", "x")));
        assertInvalid(badId, "services[0].interfaces[0].data_points[0].id", "must match");

        var badWritable = tcpWithDataPoints();
        firstInterface(badWritable).put("data_points", List.of(Map.of("id", "a", "address", "x", "writable", "yes")));
        assertInvalid(badWritable, "services[0].interfaces[0].data_points[0].writable", "expected a boolean");
    }
}
