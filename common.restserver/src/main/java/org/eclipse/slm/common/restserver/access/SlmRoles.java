package org.eclipse.slm.common.restserver.access;

/** Realm roles that decide who may start jobs on targets. */
public final class SlmRoles {

    /** May start jobs on targets. Assigned per user (Platform Management) or service account. */
    public static final String OPERATOR = "slm-operator";

    /** Marks an identity as an AI agent: may read and propose changes, never start jobs itself. */
    public static final String AGENT = "slm-agent";

    /** Marks devices and edge guards: never start jobs, even if they also have {@link #OPERATOR}. */
    public static final String DEVICE = "slm-device";

    public static final String ADMIN = "slm-admin";

    /** Authority of requests authenticated by an API key. */
    public static final String API_KEY_AUTHORITY = "API_KEY";

    private SlmRoles() {
    }
}
