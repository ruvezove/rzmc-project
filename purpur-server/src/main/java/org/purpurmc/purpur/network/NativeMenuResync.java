package org.purpurmc.purpur.network;

/** A deferred correction belongs to the menu instance, never a recycled menu id. */
public final class NativeMenuResync {
    public enum Decision { NONE, REQUESTED_MENU, RECONCILE_CURRENT_MENU }
    private Object requested;

    public void request(Object menu) {
        requested = java.util.Objects.requireNonNull(menu);
    }

    /** A full native snapshot of the active menu supersedes a pending correction. */
    public void snapshotSent(Object snapshotMenu, Object activeMenu) {
        if (snapshotMenu == activeMenu) requested = null;
    }

    /** When a menu closes without a fresh snapshot, reconcile only the active menu. */
    public Decision take(Object activeMenu) {
        final Object previous = requested;
        requested = null;
        if (previous == null) return Decision.NONE;
        return previous == activeMenu ? Decision.REQUESTED_MENU : Decision.RECONCILE_CURRENT_MENU;
    }
}
