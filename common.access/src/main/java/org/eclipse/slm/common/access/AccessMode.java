package org.eclipse.slm.common.access;

/**
 * Kind of access to an object. The access policies do not distinguish them; the modes matter for the bypass of
 * privileged callers: the system role may read and execute everything, but not change or delete.
 */
public enum AccessMode {
    READ,
    EXECUTE,
    WRITE
}
