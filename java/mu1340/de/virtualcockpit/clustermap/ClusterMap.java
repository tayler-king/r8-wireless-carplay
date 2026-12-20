package de.virtualcockpit.clustermap;

/**
 * The phone's CarPlay map in the virtual cockpit's navigation tab (R8, MU1340: the MMI draws the
 * whole cockpit picture on display 0, ScreenRes 4, kombi type 4).
 *
 * <p>The phone streams its instrument-cluster map (AirPlay stream 111) to the hook in dio_manager,
 * which hands it to altscreen_render; the renderer decodes it on the unit's own libnvss_video as
 * displayable {@link #LAYER} and says over its control link ({@link RendererLink}) when a picture
 * is up. From then until the stream ends, every stock context that shows the navigation map
 * (displayables 19, 39 or 51) is switched as its CarPlay twin: the same displayables with the map
 * replaced by the layer and the stock map's own overlays (route guidance box, junction,
 * intersection and landmark views, map in map) left out. The HMI keeps believing its own context is
 * up (the twin maps back to it), so the navigation tab, its stages and popups work as before; the
 * stock map controller goes on placing and fading the map displayables for each stage (full screen,
 * Sport small stage), and the layer follows the map displayable of the HMI's context. The stage
 * also selects the phone's view area (full, Sport, Classic) over the hook's bus ({@link HookBus}).
 * While the phone's map stands in, the stock map's status bar (altitude, street, map scale, map
 * orientation), which the HMI draws over the map, is off screen ({@link MapStatusBar}).
 *
 * <p>Everything here is guarded: a failure leaves the stock behaviour until the next start. The
 * file {@link #SWITCH_FILE} saying {@code off} keeps the stock map and stops the phone's cluster
 * stream from the next connection on.
 */
public final class ClusterMap {
    /** The renderer's displayable id (altscreen_render ALTSCREEN_LAYER). */
    public static final int LAYER = 99;

    public static final String SWITCH_FILE = "/mnt/persist/carplay/clustermap";

    /**
     * Map viewer, Google Earth and the R8's third map displayable, which the stock map controller
     * places together.
     */
    static final int[] MAPS = {19, 39, 51};

    /**
     * The stock map's own layers: route guidance (KDK), intersection, 3D intersection, junction,
     * landmark, map in map.
     */
    static final int[] OVERLAYS = {20, 21, 22, 23, 24, 50};

    public static final int STAGE_FULL = 0;
    public static final int STAGE_SPORT = 1;
    public static final int STAGE_CLASSIC = 2;

    /**
     * The watcher looks at the stage every tick and at the switch file every SWITCH_FILE_TICKS ticks.
     */
    static final long TICK_MS = 1000;

    static final int SWITCH_FILE_TICKS = 5;

    /** What the display manager provides. */
    public interface Host {
        /** The external context the HMI has on the terminal (the base class's getCurrentContextID). */
        int currentContext(int terminal);

        /**
         * Switches the terminal to an internal context directly, without the HMI's request bookkeeping.
         */
        void switchInternal(int internalContext, int terminal);

        /** Positions a displayable directly. */
        void position(int displayable, int terminal, int x, int y);

        /** Sets a displayable's opacity (0..100) directly. */
        void opacity(int displayable, int terminal, int percent);

        /** Fades a displayable's opacity (0..100) directly. */
        void fade(int displayable, int terminal, int percent, int milliseconds);

        /** STAGE_FULL, STAGE_SPORT or STAGE_CLASSIC for the cockpit's layout now. */
        int stage();

        /**
         * The y at which the stock map controller puts the map displayables on the large stage (R8:
         * -16).
         */
        int largeStageMapY();

        /**
         * The monitor the HMI's own context switches hold (the display manager), so a re-switch cannot
         * interleave.
         */
        Object lock();

        void log(String message);
    }

    private final Host host;
    private static volatile boolean standingIn;
    private int base = -1;
    private int[] twinOf = new int[0]; // stock context -> CarPlay twin, or -1
    private int[] mapOf = new int[0]; // stock context -> index in MAPS of the map it shows, or -1
    private int[] standsFor = new int[0]; // twin - base -> the stock context it last stood for
    private volatile boolean video;
    private volatile boolean disabled;
    private volatile boolean failed;
    private final int[] mapX = new int[MAPS.length];
    private final int[] mapY = new int[MAPS.length];
    private final int[] mapOpacity = {100, 100, 100};
    private final boolean[] placed = new boolean[MAPS.length];
    private int layerX = Integer.MIN_VALUE;
    private int layerY;
    private int layerOpacity = -1; // what the layer was last given
    private int lastZone = -1;
    private HookBus bus;

    public ClusterMap(Host host) {
        this.host = host;
    }

    public void log(String message) {
        host.log(message);
    }

    /**
     * The renderer's link, the hook's bus and the watcher (switch file, stage), each on a daemon
     * thread of its own.
     */
    public void startLinks() {
        disabled = switchedOff();

        if (disabled) {
            host.log("cluster map: switched off (" + SWITCH_FILE + ")");
        }

        RendererLink.start(this);
        HookBus.start(this);
        Thread watcher =
            new Thread(
                new Runnable() {
            public void run() {
                for (int tick = 1; ; tick++) {
                    try {
                        Thread.sleep(TICK_MS);
                    } catch (InterruptedException interrupted) {
                        return;
                    }
                    try {
                        if (tick % SWITCH_FILE_TICKS == 0) {
                            setDisabled(switchedOff());
                        }

                        stageMayHaveChanged();
                    } catch (Throwable error) {
                        host.log("cluster map: watcher: " + error);
                    }
                }
            }
        },
                "cluster-map-watch");

        watcher.setDaemon(true);
        watcher.start();
    }

    static boolean switchedOff() {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(SWITCH_FILE);
            byte[] text = new byte[8];
            int n = in.read(text);

            return n >= 3 && text[0] == 'o' && text[1] == 'f' && text[2] == 'f';
        } catch (java.io.IOException absent) {
            return false;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (java.io.IOException ignored) {
                    // read-only
                }
            }
        }
    }

    // ---- the contexts
    // -----------------------------------------------------------------------------------------

    static boolean contains(int[] list, int value) {
        if (list == null) {
            return false;
        }

        for (int i = 0; i < list.length; i++) {
            if (list[i] == value) {
                return true;
            }
        }

        return false;
    }

    /** The index of a map displayable in MAPS, or -1. */
    static int mapIndex(int displayable) {
        for (int i = 0; i < MAPS.length; i++) {
            if (MAPS[i] == displayable) {
                return i;
            }
        }

        return -1;
    }

    /** The index in MAPS of the first map displayable in a context's list, or -1. */
    static int firstMap(int[] list) {
        if (list == null) {
            return -1;
        }

        for (int i = 0; i < list.length; i++) {
            int m = mapIndex(list[i]);

            if (m >= 0) {
                return m;
            }
        }

        return -1;
    }

    /** The CarPlay twin of a stock context's displayables, or null when it shows no map. */
    static int[] twin(int[] stock) {
        if (firstMap(stock) < 0) {
            return null;
        }

        int[] out = new int[stock.length];
        int n = 0;
        boolean layered = false;

        for (int i = 0; i < stock.length; i++) {
            int d = stock[i];

            if (contains(OVERLAYS, d) || d == LAYER) {
                continue;
            }

            if (mapIndex(d) >= 0) {
                if (layered) {
                    continue;
                }

                d = LAYER;
                layered = true;
            }

            out[n++] = d;
        }

        int[] exact = new int[n];

        System.arraycopy(out, 0, exact, 0, n);

        return exact;
    }

    static boolean same(int[] a, int[] b) {
        if (a.length != b.length) {
            return false;
        }

        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }

        return true;
    }

    /**
     * Adds the twins to the stock context lists: the returned array is the stock one, extended by the
     * distinct twins at the first free ids. LISTS[i] is null where the stock defines no context i.
     */
    public synchronized int[][] define(int[][] lists) {
        int[] twins = new int[lists.length];
        int[][] found = new int[lists.length][];
        int count = 0;

        for (int i = 0; i < lists.length; i++) {
            twins[i] = -1;
            int[] t = twin(lists[i]);

            if (t == null) {
                continue;
            }

            int k = 0;

            while (k < count && !same(found[k], t)) {
                k++;
            }

            if (k == count) {
                found[count++] = t;
            }

            twins[i] = k;
        }

        base = lists.length;
        twinOf = new int[lists.length];
        mapOf = new int[lists.length];

        for (int i = 0; i < lists.length; i++) {
            twinOf[i] = twins[i] < 0 ? -1 : base + twins[i];
            mapOf[i] = twins[i] < 0 ? -1 : firstMap(lists[i]);
        }

        standsFor = new int[count];

        for (int k = 0; k < count; k++) {
            standsFor[k] = -1;
        }

        int[][] out = new int[lists.length + count][];

        System.arraycopy(lists, 0, out, 0, lists.length);
        System.arraycopy(found, 0, out, lists.length, count);
        host.log("cluster map: " + count + " CarPlay contexts from " + base);

        return out;
    }

    public synchronized boolean isTwin(int internal) {
        return base >= 0 && internal >= base && internal < base + standsFor.length;
    }

    public synchronized int twinFor(int external) {
        return external >= 0 && external < twinOf.length ? twinOf[external] : -1;
    }

    /** Whether the phone's map stands in for the stock map now. */
    public static boolean standsIn() {
        return standingIn;
    }

    public static boolean isStockMap(int displayable) {
        return mapIndex(displayable) >= 0;
    }

    public static boolean isStockOverlay(int displayable) {
        return contains(OVERLAYS, displayable);
    }

    public boolean active() {
        return video && !disabled && !failed;
    }

    /**
     * getMappedInternalContext: a stock map context goes out as its twin while the phone's map is up.
     */
    public synchronized int internal(int external) {
        int twin = active() ? twinFor(external) : -1;

        if (twin < 0) {
            return external;
        }

        standsFor[twin - base] = external;

        return twin;
    }

    /**
     * getMappedExternalContext: a twin is reported as the stock context it stood for (also after a
     * failure).
     */
    public synchronized int external(int internal) {
        if (!isTwin(internal)) {
            return internal;
        }

        int stock = standsFor[internal - base];

        return stock >= 0 ? stock : internal;
    }

    // ---- the layer follows the map of the HMI's context
    // ----------------------------------------------------------

    /** The stock map controller placed a displayable on a terminal. */
    public void mapPlaced(int displayable, int terminal, int x, int y) {
        int m = mapIndex(displayable);

        if (terminal != 0 || m < 0) {
            return;
        }

        int ly = y - host.largeStageMapY();

        synchronized (this) {
            mapX[m] = x;
            mapY[m] = ly;
            placed[m] = true;
        }

        applyLayer(false);
        stageMayHaveChanged();
    }

    /**
     * The display manager sent a map displayable's opacity (only calls that reach it, as the stock
     * cache filters).
     */
    public void mapFaded(int displayable, int terminal, int percent) {
        int m = mapIndex(displayable);

        if (terminal != 0 || m < 0) {
            return;
        }

        synchronized (this) {
            mapOpacity[m] = percent;
        }

        applyLayer(false);
    }

    /**
     * The display manager fades a map displayable: the layer fades along when it stands for that map.
     */
    public void mapFading(int displayable, int terminal, int percent, int milliseconds) {
        int m = mapIndex(displayable);

        if (terminal != 0 || m < 0) {
            return;
        }

        synchronized (this) {
            mapOpacity[m] = percent;
        }

        if (currentMap() != m) {
            return;
        }

        synchronized (this) {
            layerOpacity = percent;
        }

        host.fade(LAYER, 0, percent, milliseconds);
    }

    /** After the HMI switched a terminal: the layer takes the place of the new context's map. */
    public void switched(int external, int terminal) {
        if (terminal != 0) {
            return;
        }

        applyLayer(false);
    }

    synchronized int mapOfContext(int context) {
        return context >= 0 && context < mapOf.length ? mapOf[context] : -1;
    }

    /** The index in MAPS of the map displayable the HMI's context on terminal 0 shows, or -1. */
    int currentMap() {
        return mapOfContext(host.currentContext(0));
    }

    /**
     * Gives the layer the place and opacity of the current context's map; FORCE sends them even when
     * unchanged.
     */
    void applyLayer(boolean force) {
        int m = currentMap();

        if (m < 0) {
            return;
        }

        int x;
        int y;
        int opacity;
        boolean place;
        boolean fade;

        synchronized (this) {
            x = placed[m] ? mapX[m] : 0;
            y = placed[m] ? mapY[m] : 0;
            opacity = mapOpacity[m];
            place = force || x != layerX || y != layerY;
            fade = force || opacity != layerOpacity;
            layerX = x;
            layerY = y;
            layerOpacity = opacity;
        }

        if (place) {
            host.position(LAYER, 0, x, y);
        }

        if (fade) {
            host.opacity(LAYER, 0, opacity);
        }
    }

    // ---- the phone's map comes and goes
    // --------------------------------------------------------------------------

    /** The renderer says whether the phone's map is on the layer. */
    public void videoChanged(boolean on) {
        if (video == on) {
            return;
        }

        video = on;
        host.log(
            "cluster map: phone's map "
            + (on ? "on the layer" : "gone")
            + (disabled ? " (switched off)" : ""));
        standInChanged();
        reapplyOrFail();
    }

    public void setDisabled(boolean off) {
        if (disabled == off) {
            return;
        }

        disabled = off;
        host.log("cluster map: " + (off ? "switched off (" + SWITCH_FILE + ")" : "switched on"));
        standInChanged();
        sendConfig();
        reapplyOrFail();
    }

    /**
     * Ends the cluster map until the next start: stock contexts again; twins already confirmed still
     * map back.
     */
    public void fail(Throwable error) {
        if (failed) {
            return;
        }

        failed = true;
        host.log("cluster map: off after " + error);
        standInChanged();
        sendConfig();
        try {
            reapply();
        } catch (Throwable again) {
            host.log("cluster map: stock context not restored: " + again);
        }
    }

    /**
     * Updates the stock map's snapshots and status bar while the phone's map stands in.
     */
    void standInChanged() {
        boolean hide = active();

        standingIn = hide;

        try {
            if (MapStatusBar.setHidden(hide)) {
                host.log("cluster map: stock map's status bar " + (hide ? "hidden" : "back"));
            }
        } catch (Throwable error) {
            host.log("cluster map: status bar: " + error);
        }
    }

    /**
     * Whether the phone should stream its cluster map at all (CMD_ALT_CFG, read at the next
     * connection).
     */
    public boolean enabled() {
        return !disabled && !failed;
    }

    public boolean isVideo() {
        return video;
    }

    void reapplyOrFail() {
        try {
            reapply();
        } catch (Throwable error) {
            fail(error);
        }
    }

    /**
     * The context the HMI has on terminal 0 goes out again, as its twin or as itself, whichever
     * applies now. Only a twin going out looks at the stage (a failure may run this inside the
     * display manager's monitor).
     */
    public void reapply() {
        String note;
        boolean twin;

        synchronized (host.lock()) {
            int current = host.currentContext(0);

            if (current < 0 || twinFor(current) < 0) {
                return;
            }

            int internal = internal(current);

            twin = isTwin(internal);

            if (twin) {
                applyLayer(true);
            }

            host.switchInternal(internal, 0);
            note =
                "cluster map: context "
                + current
                + " now "
                + (twin ? "CarPlay twin " + internal : "stock");
        }

        host.log(note);

        if (twin) {
            stageMayHaveChanged();
        }
    }

    // ---- the hook: configuration and the phone's view area
    // -------------------------------------------------------

    public synchronized void attach(HookBus bus) {
        this.bus = bus;
    }

    synchronized HookBus bus() {
        return bus;
    }

    void sendConfig() {
        HookBus b = bus();

        if (b != null) {
            b.sendConfig(enabled());
        }
    }

    /**
     * The view area the phone should use for the stage now (sent when it changes and whenever the
     * hook connects).
     */
    public int zone() {
        int stage = host.stage();

        return stage == STAGE_SPORT || stage == STAGE_CLASSIC ? stage : STAGE_FULL;
    }

    public void stageMayHaveChanged() {
        int zone = zone();
        HookBus b;

        synchronized (this) {
            if (zone == lastZone) {
                return;
            }

            lastZone = zone;
            b = bus;
        }

        host.log(
            "cluster map: stage "
            + (zone == STAGE_SPORT ? "sport" : zone == STAGE_CLASSIC ? "classic" : "full screen"));

        if (b != null) {
            b.sendZone(zone);
        }
    }

}
