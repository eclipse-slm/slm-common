package org.eclipse.slm.common.providedservices;

import org.eclipse.slm.common.providedservices.ProvidedServices.DataPoint;
import org.eclipse.slm.common.providedservices.ProvidedServices.ProvidedService;
import org.eclipse.slm.common.providedservices.ProvidedServices.Protocol;
import org.eclipse.slm.common.providedservices.ProvidedServices.SecurityScheme;
import org.eclipse.slm.common.providedservices.ProvidedServices.ServiceInterface;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads {@code slm_services} as a playbook reports it with {@code set_stats} (JSON objects as {@link Map}s, arrays as
 * {@link List}s), strictly: unknown keys, wrong types and values out of range are errors, so that typos in a playbook
 * show up as a failed job instead of a missing interface.
 *
 * <pre>{@code
 * slm_services:
 *   version: 1
 *   services:
 *     - name: node_exporter
 *       interfaces:
 *         - id: metrics
 *           protocol: http          # http | https | mqtt | mqtts | modbus-tcp | opcua | tcp
 *           port: 9100
 *           path: /metrics          # http(s) only, optional
 *           content_type: text/plain
 *           purposes: [prometheus-metrics]
 *           security: nosec         # nosec | basic | bearer
 *           data_points:            # optional
 *             - id: temperature     # ^[A-Za-z][A-Za-z0-9_]{0,63}$, unique within the interface
 *               address: ns=2;s=Temp   # where the value is, interpreted by the protocol
 *               value_type: number  # string | number | integer | boolean, optional
 *               unit: Cel           # optional
 *               writable: false     # optional, default false
 * }</pre>
 */
public final class ProvidedServicesParser {

    /** The key in the artifact data of a job. */
    public static final String ARTIFACT_KEY = "slm_services";
    public static final int CURRENT_VERSION = 1;
    /** Values that Ansible masked (no_log) are rejected: they cannot be what the playbook meant. */
    public static final String MASK = "********";

    private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9_]{0,31}$");
    private static final Set<String> ROOT_KEYS = Set.of("version", "services");
    private static final Set<String> SERVICE_KEYS = Set.of("name", "interfaces");
    private static final Set<String> INTERFACE_KEYS = Set.of("id", "protocol", "port", "path", "content_type",
            "purposes", "security", "data_points");
    private static final Set<String> DATA_POINT_KEYS = Set.of("id", "address", "value_type", "unit", "writable");
    private static final Pattern DATA_POINT_ID = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    private static final Set<String> VALUE_TYPES = Set.of("string", "number", "integer", "boolean");

    private ProvidedServicesParser() {
    }

    /**
     * @param value the value of {@value #ARTIFACT_KEY} in the artifact data
     * @throws InvalidProvidedServicesException if it is not valid, with the place of the first problem
     */
    public static ProvidedServices parse(Object value) throws InvalidProvidedServicesException {
        var root = map(value, "");
        checkKeys(root, ROOT_KEYS, "");
        var version = integer(root.get("version"), "version");
        if (version != CURRENT_VERSION) {
            throw new InvalidProvidedServicesException("version", "unsupported version " + version
                    + ", expected " + CURRENT_VERSION);
        }
        var services = new ArrayList<ProvidedService>();
        var names = new HashSet<String>();
        var list = list(root.get("services"), "services");
        for (var i = 0; i < list.size(); i++) {
            var path = "services[" + i + "]";
            var service = parseService(list.get(i), path);
            if (!names.add(service.name())) {
                throw new InvalidProvidedServicesException(path + ".name", "duplicate service name '" + service.name() + "'");
            }
            services.add(service);
        }
        return new ProvidedServices(version, services);
    }

    private static ProvidedService parseService(Object value, String path) throws InvalidProvidedServicesException {
        var map = map(value, path);
        checkKeys(map, SERVICE_KEYS, path);
        var name = name(map.get("name"), path + ".name");
        var interfaces = new ArrayList<ServiceInterface>();
        var ids = new HashSet<String>();
        var list = list(map.get("interfaces"), path + ".interfaces");
        for (var i = 0; i < list.size(); i++) {
            var itfPath = path + ".interfaces[" + i + "]";
            var itf = parseInterface(list.get(i), itfPath);
            if (!ids.add(itf.id())) {
                throw new InvalidProvidedServicesException(itfPath + ".id", "duplicate interface id '" + itf.id() + "'");
            }
            interfaces.add(itf);
        }
        return new ProvidedService(name, interfaces);
    }

    private static ServiceInterface parseInterface(Object value, String path) throws InvalidProvidedServicesException {
        var map = map(value, path);
        checkKeys(map, INTERFACE_KEYS, path);
        var id = name(map.get("id"), path + ".id");
        var protocol = enumValue(map.get("protocol"), path + ".protocol", Protocol.values(), true);
        var port = integer(map.get("port"), path + ".port");
        if (port < 1 || port > 65535) {
            throw new InvalidProvidedServicesException(path + ".port", "must be between 1 and 65535, was " + port);
        }
        String httpPath = null;
        if (map.get("path") != null) {
            httpPath = string(map.get("path"), path + ".path");
            if (!protocol.isHttp()) {
                throw new InvalidProvidedServicesException(path + ".path", "only allowed for http and https");
            }
            if (!httpPath.startsWith("/") || httpPath.contains(" ")) {
                throw new InvalidProvidedServicesException(path + ".path", "must start with '/' and contain no spaces");
            }
        }
        var contentType = map.get("content_type") == null ? null : string(map.get("content_type"), path + ".content_type");
        var purposes = new ArrayList<String>();
        if (map.get("purposes") != null) {
            var list = list(map.get("purposes"), path + ".purposes");
            for (var i = 0; i < list.size(); i++) {
                var p = path + ".purposes[" + i + "]";
                var s = string(list.get(i), p);
                var iri = Purposes.toIri(s).orElseThrow(() -> new InvalidProvidedServicesException(p,
                        "unknown purpose '" + s + "' (use prometheus-metrics, web-ui, api or an absolute http(s) IRI)"));
                if (!purposes.contains(iri)) {
                    purposes.add(iri);
                }
            }
        }
        var security = map.get("security") == null ? SecurityScheme.NOSEC
                : enumValue(map.get("security"), path + ".security", SecurityScheme.values(), false);
        var dataPoints = new ArrayList<DataPoint>();
        if (map.get("data_points") != null) {
            var list = list(map.get("data_points"), path + ".data_points");
            var ids = new HashSet<String>();
            for (var i = 0; i < list.size(); i++) {
                var dp = parseDataPoint(list.get(i), path + ".data_points[" + i + "]");
                if (!ids.add(dp.id())) {
                    throw new InvalidProvidedServicesException(path + ".data_points[" + i + "].id",
                            "duplicate data point id '" + dp.id() + "'");
                }
                dataPoints.add(dp);
            }
        }
        return new ServiceInterface(id, protocol, port, httpPath, contentType, purposes, security, dataPoints);
    }

    private static DataPoint parseDataPoint(Object value, String path) throws InvalidProvidedServicesException {
        var map = map(value, path);
        checkKeys(map, DATA_POINT_KEYS, path);
        var id = string(map.get("id"), path + ".id");
        if (!DATA_POINT_ID.matcher(id).matches()) {
            throw new InvalidProvidedServicesException(path + ".id", "'" + id + "' must match " + DATA_POINT_ID.pattern());
        }
        var address = string(map.get("address"), path + ".address");
        String valueType = null;
        if (map.get("value_type") != null) {
            valueType = string(map.get("value_type"), path + ".value_type");
            if (!VALUE_TYPES.contains(valueType)) {
                throw new InvalidProvidedServicesException(path + ".value_type",
                        "'" + valueType + "' is not one of string, number, integer, boolean");
            }
        }
        var unit = map.get("unit") == null ? null : string(map.get("unit"), path + ".unit");
        var writable = false;
        if (map.get("writable") != null) {
            if (!(map.get("writable") instanceof Boolean b)) {
                throw new InvalidProvidedServicesException(path + ".writable",
                        "expected a boolean, was " + describe(map.get("writable")));
            }
            writable = b;
        }
        return new DataPoint(id, address, valueType, unit, writable);
    }

    private static void checkKeys(Map<?, ?> map, Set<String> allowed, String path) throws InvalidProvidedServicesException {
        for (var key : map.keySet()) {
            if (!(key instanceof String k) || !allowed.contains(k)) {
                throw new InvalidProvidedServicesException(path.isEmpty() ? String.valueOf(key) : path + "." + key,
                        "unknown key (allowed: " + String.join(", ", allowed.stream().sorted().toList()) + ")");
            }
        }
    }

    private static Map<?, ?> map(Object value, String path) throws InvalidProvidedServicesException {
        if (value instanceof Map<?, ?> m) {
            return m;
        }
        throw new InvalidProvidedServicesException(path, "expected an object, was " + describe(value));
    }

    private static List<?> list(Object value, String path) throws InvalidProvidedServicesException {
        if (value instanceof List<?> l) {
            return l;
        }
        throw new InvalidProvidedServicesException(path, "expected a list, was " + describe(value));
    }

    private static String string(Object value, String path) throws InvalidProvidedServicesException {
        if (!(value instanceof String s) || s.isBlank()) {
            throw new InvalidProvidedServicesException(path, "expected a non-empty string, was " + describe(value));
        }
        if (s.contains(MASK)) {
            throw new InvalidProvidedServicesException(path, "the value is masked (no_log); report it unmasked");
        }
        return s;
    }

    private static String name(Object value, String path) throws InvalidProvidedServicesException {
        var s = string(value, path);
        if (!NAME.matcher(s).matches() || s.contains("__")) {
            throw new InvalidProvidedServicesException(path, "'" + s + "' must match " + NAME.pattern()
                    + " and must not contain '__'");
        }
        return s;
    }

    /** Integers also as strings: Ansible turns templated numbers into strings. */
    private static int integer(Object value, String path) throws InvalidProvidedServicesException {
        if (value instanceof Integer || value instanceof Long || value instanceof Short) {
            return Math.toIntExact(((Number) value).longValue());
        }
        if (value instanceof String s && s.matches("\\d{1,9}")) {
            return Integer.parseInt(s);
        }
        throw new InvalidProvidedServicesException(path, "expected an integer, was " + describe(value));
    }

    private static <E extends Enum<E>> E enumValue(Object value, String path, E[] values, boolean protocol)
            throws InvalidProvidedServicesException {
        var s = string(value, path);
        for (var e : values) {
            var spelling = protocol ? ((Protocol) (Object) e).value() : ((SecurityScheme) (Object) e).value();
            if (spelling.equals(s)) {
                return e;
            }
        }
        var allowed = Arrays.stream(values)
                .map(e -> protocol ? ((Protocol) (Object) e).value() : ((SecurityScheme) (Object) e).value()).toList();
        throw new InvalidProvidedServicesException(path, "'" + s + "' is not one of " + String.join(", ", allowed));
    }

    private static String describe(Object value) {
        return value == null ? "missing" : value.getClass().getSimpleName() + " '" + value + "'";
    }
}
