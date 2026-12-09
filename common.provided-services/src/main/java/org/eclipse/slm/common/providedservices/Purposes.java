package org.eclipse.slm.common.providedservices;

import java.util.Map;
import java.util.Optional;

/** The purposes of interfaces that SLM defines, as short names in {@code slm_services} and as IRIs in the AID. */
public final class Purposes {

    public static final String BASE_IRI = "https://eclipse.dev/slm/aas/purposes/";

    /** The interface serves metrics in the Prometheus exposition format; prometheus-aas scrapes it. */
    public static final String PROMETHEUS_METRICS = BASE_IRI + "prometheus-metrics";
    /** The interface is a web user interface. */
    public static final String WEB_UI = BASE_IRI + "web-ui";
    /** The interface is an API for machines. */
    public static final String API = BASE_IRI + "api";

    private static final Map<String, String> SHORT_NAMES = Map.of(
            "prometheus-metrics", PROMETHEUS_METRICS,
            "web-ui", WEB_UI,
            "api", API);

    private Purposes() {
    }

    /** The IRI of a short name, or the value itself if it is an absolute http(s) IRI; empty otherwise. */
    public static Optional<String> toIri(String value) {
        if (value == null) {
            return Optional.empty();
        }
        if (SHORT_NAMES.containsKey(value)) {
            return Optional.of(SHORT_NAMES.get(value));
        }
        if ((value.startsWith("https://") || value.startsWith("http://")) && value.length() > "https://".length()
                && !value.contains(" ")) {
            return Optional.of(value);
        }
        return Optional.empty();
    }
}
