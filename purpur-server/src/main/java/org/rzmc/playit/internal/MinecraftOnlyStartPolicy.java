package org.rzmc.playit.internal;

final class MinecraftOnlyStartPolicy {
    private MinecraftOnlyStartPolicy() {}

    static boolean allows(boolean explicitlyEnabled, boolean loopbackPolicyVerified,
                          boolean verifiedGameAuthentication, boolean whitelist, boolean enforceWhitelist,
                          boolean stopping, String bindIp, int port) {
        return explicitlyEnabled && loopbackPolicyVerified && verifiedGameAuthentication && whitelist && enforceWhitelist
            && !stopping && "127.0.0.1".equals(bindIp) && port > 0 && port <= 65535;
    }
}
