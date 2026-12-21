package org.eclipse.slm.common.access;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What an access policy grants on its objects. Levels are ordered: each one includes the ones before it.
 * <ul>
 *     <li>{@link #READ}: see the object ({@link AccessMode#READ}).</li>
 *     <li>{@link #OPERATE}: also run operations on it, e.g. start jobs or propose changes ({@link AccessMode#EXECUTE}).</li>
 *     <li>{@link #OWNER}: everything, also change or delete the object and decide who else may access it
 *     ({@link AccessMode#WRITE}).</li>
 * </ul>
 * A policy without a level ({@code null}, all policies created before levels existed) grants {@link #OWNER}.
 */
public enum AccessLevel {
    READ,
    OPERATE,
    OWNER;

    /** The level a policy with this (possibly missing) level grants. */
    public static AccessLevel orOwner(AccessLevel level) {
        return level == null ? OWNER : level;
    }

    /** The lowest level that allows the given mode. */
    public static AccessLevel required(AccessMode mode) {
        return switch (mode) {
            case READ -> READ;
            case EXECUTE -> OPERATE;
            case WRITE -> OWNER;
        };
    }

    public boolean allows(AccessMode mode) {
        return this.compareTo(required(mode)) >= 0;
    }

    /** All levels that allow the given mode. */
    public static Set<AccessLevel> allowing(AccessMode mode) {
        return Arrays.stream(values()).filter(level -> level.allows(mode)).collect(Collectors.toSet());
    }
}
