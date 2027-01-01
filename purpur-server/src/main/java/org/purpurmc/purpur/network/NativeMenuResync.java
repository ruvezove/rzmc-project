package org.purpurmc.purpur.network;

/** A deferred correction belongs to the menu instance, never a recycled menu id. */
public final class NativeMenuResync {
    public enum Decision { NONE, REQUESTED_MENU, RECONCILE_CURRENT_MENU }
    public enum SlotUpdate { SEND, RECONCILE, DISCARD }

    /** The creative client also mirrors individual slot updates into its personal menu. */
    public static SlotUpdate slotUpdate(boolean creative, int menuId, int slot, int personalId, int personalSize,
                                        int activeId, int activeSize) {
        if (menuId == personalId) {
            return slot >= 0 && slot < personalSize ? SlotUpdate.SEND : SlotUpdate.RECONCILE;
        }
        if (menuId != activeId) return SlotUpdate.DISCARD;
        if (slot < 0 || slot >= activeSize) return SlotUpdate.RECONCILE;
        // A complete content snapshot is scoped to its own menu on the client,
        // unlike standalone updates that the creative screen mirrors into personal slots.
        return creative ? SlotUpdate.RECONCILE : SlotUpdate.SEND;
    }

    public enum MenuAction { ACCEPT, CLOSE_EXTERNAL, CLOSE_STALE_CLIENT, RECONCILE }

    public static MenuAction menuAction(int reportedId, int personalId, int activeId) {
        if (reportedId < 0) return MenuAction.RECONCILE;
        if (reportedId == activeId) return MenuAction.ACCEPT;
        if (reportedId == personalId) return MenuAction.CLOSE_EXTERNAL;
        if (activeId == personalId) return MenuAction.CLOSE_STALE_CLIENT;
        return MenuAction.RECONCILE;
    }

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
