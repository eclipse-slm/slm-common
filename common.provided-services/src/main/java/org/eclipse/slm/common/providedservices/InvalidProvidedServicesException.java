package org.eclipse.slm.common.providedservices;

/** {@code slm_services} is not valid; the message names the place, e.g. {@code services[0].interfaces[1].port}. */
public class InvalidProvidedServicesException extends Exception {

    private final String path;

    public InvalidProvidedServicesException(String path, String problem) {
        super("Invalid " + ProvidedServicesParser.ARTIFACT_KEY + (path.isEmpty() ? "" : " at " + path) + ": " + problem);
        this.path = path;
    }

    /** Where the problem is, e.g. {@code services[0].interfaces[1].port}; empty: the whole value. */
    public String getPath() {
        return path;
    }
}
