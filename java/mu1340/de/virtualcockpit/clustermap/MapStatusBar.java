package de.virtualcockpit.clustermap;

import java.util.Vector;

/**
 * Whether the stock map's status bar in the navigation tab (altitude, street, map scale, map
 * orientation) is off screen: it is while the phone's map stands in for the stock map ({@link
 * ClusterMap#active()}), as the bar covers the bottom of the phone's map and its scale and
 * orientation describe the stock map. The HMI draws the bar into its own picture; its container
 * (the unit's MapKZBResourceVisibilityProxyContainer, replaced by this archive) listens while it is
 * connected and applies a change on the HMI's own thread.
 */
public final class MapStatusBar {
    public interface Listener {
        /** Called on the thread that changed it; the listener moves to its own thread itself. */
        void mapStatusBarChanged();
    }

    private static final Vector listeners = new Vector();
    private static volatile boolean hidden;

    private MapStatusBar() {
    }

    public static boolean hidden() {
        return hidden;
    }

    public static void add(Listener listener) {
        synchronized (listeners) {
            if (!listeners.contains(listener)) {
                listeners.addElement(listener);
            }
        }
    }

    public static void remove(Listener listener) {
        listeners.removeElement(listener);
    }

    /** Tells the listeners when it changes; returns whether it did. */
    static boolean setHidden(boolean hide) {
        synchronized (MapStatusBar.class) {
            if (hidden == hide) {
                return false;
            }

            hidden = hide;
        }

        Object[] all = listeners.toArray();

        for (int i = 0; i < all.length; i++) {
            ((Listener) all[i]).mapStatusBarChanged();
        }

        return true;
    }

}
