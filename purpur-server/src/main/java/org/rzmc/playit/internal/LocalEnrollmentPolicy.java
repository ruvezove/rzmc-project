package org.rzmc.playit.internal;

/** Enrollment alone never accepts or forwards game connections. */
final class LocalEnrollmentPolicy {
    private LocalEnrollmentPolicy() {}

    static boolean allows(boolean explicitlyEnabled, boolean loopbackPolicyVerified,
                          boolean whitelist, boolean enforceWhitelist,
                          boolean stopping, String bindIp, int port) {
        return explicitlyEnabled && loopbackPolicyVerified && whitelist && enforceWhitelist
            && !stopping && "127.0.0.1".equals(bindIp) && port > 0 && port <= 65535;
    }
}
