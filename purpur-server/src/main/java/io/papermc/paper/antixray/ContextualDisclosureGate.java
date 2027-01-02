package io.papermc.paper.antixray;

/** Native opt-in decision composition. No data access or update ownership. */
final class ContextualDisclosureGate {
    private ContextualDisclosureGate() {}

    static boolean permits(boolean enabled, boolean baselineAllows, boolean scopeAuthorized,
                           ContextVisibility.Decision decision) {
        if (!baselineAllows) return false;
        if (!enabled) return true;
        return scopeAuthorized && decision == ContextVisibility.Decision.REVEAL;
    }
}
