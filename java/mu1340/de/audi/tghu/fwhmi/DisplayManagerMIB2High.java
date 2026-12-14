package de.audi.tghu.fwhmi;

import de.audi.atip.base.IFrameworkAccess;
import de.audi.atip.hmi.HMIService;
import de.audi.atip.hmi.HMITerminal;
import de.audi.atip.hmi.event.ScreenDebugInfoEvent;
import de.audi.atip.hmi.view.IDisplayListener;
import de.audi.atip.mmicombi.IViewSizeManager;
import de.audi.tghu.hmi.evo.HMITerminalEvo;
import de.esolutions.fw.util.commons.Buffer;
import de.esolutions.fw.util.commons.error.DumpInfoProvider;
import de.esolutions.hmi.widgets.audi.base.HMITerminalImpl;
import de.esolutions.hmi.widgets.audi.base.Layout;
import de.virtualcockpit.clustermap.ClusterMap;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import org.dsi.ifc.displaymanagement.DSIDisplayManagement;
import org.dsi.ifc.displaymanagement.DisplayContext;
import org.dsi.ifc.global.ResourceLocator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

/**
 * The unit's own DisplayManagerMIB2High (MHI2_ER_AU62x_P5099_MU1340), unchanged except where marked
 * "cluster map": on an MMI that draws the whole virtual cockpit (kombi type 4, the R8), the phone's
 * CarPlay map (altscreen_render, displayable 99) stands in for the stock navigation map while
 * CarPlay streams it (de.virtualcockpit.clustermap). Every cluster-map call is guarded; a failure
 * there leaves the stock behaviour.
 */
public class DisplayManagerMIB2High extends de.audi.tghu.fwhmi.DisplayManager
implements IDisplayListener, IDisplayManagerKombiControl {
    private static final boolean SHOW_DM_INFO = Boolean.getBoolean("showDisplayManagerInfo");
    int[] visibleKDKs = new int[8];
    /* cluster map */
    private static final String CLUSTER_MAP_LOG = "/tmp/carplay_clustermap.log";
    private ClusterMap clusterMap;
    private BundleContext clusterMapContext;
    private DSIDisplayManagement clusterMapDsi;
    /* the terminal of the switch in progress: switchContext maps its context while it holds this monitor */
    private int clusterMapTerminal = -1;

    public DisplayManagerMIB2High(IFrameworkAccess var1) {
        super(var1);
        var1.getErrorMgr()
        .registerDumpInfoProvider(
            new de.audi.tghu.fwhmi.DisplayManagerMIB2High.DisplayManagerProvider());

        for (int var2 = 0; var2 < this.visibleKDKs.length; var2++) {
            this.visibleKDKs[var2] = -1;
        }

        /* cluster map: only where the MMI draws the cockpit picture itself */
        try {
            if (var1.getKombiType() == 4) {
                this.clusterMap = new ClusterMap(new MapHost());
            }
        } catch (Throwable var3) {
            this.clusterMap = null;
            this.clusterMapLog("cluster map: off, " + var3);
        }
    }

    protected int getMappedInternalContext(int var1) {
        /* cluster map: terminal 0's switches */
        ClusterMap var2 = this.clusterMap;

        if (var2 != null && this.clusterMapTerminal == 0) {
            try {
                return var2.internal(var1);
            } catch (Throwable var3) {
                this.clusterMapFailed(var3);
            }
        }

        return var1;
    }

    protected int getMappedExternalContext(int var1) {
        /* cluster map */
        ClusterMap var2 = this.clusterMap;

        if (var2 != null) {
            try {
                return var2.external(var1);
            } catch (Throwable var3) {
                this.clusterMapFailed(var3);
            }
        }

        return var1;
    }

    /* cluster map: the HMI always sees its own contexts' displayables, so the stock map controller goes on placing and
     * fading the map displayables, which the layer follows */
    public int[] getDisplayables(int var1) {
        DisplayContext[] var2 = this.dc;

        if (this.clusterMap != null
            && var2 != null
            && var1 >= 0
            && var1 < var2.length
            && var2[var1] != null) {
            return var2[var1].getDisplayableList();
        }

        return super.getDisplayables(var1);
    }

    protected void defineContexts() {
        if (this.framework.getKombiType() == 4) {
            this.dc = new DisplayContext[158];
        }
        else {
            this.dc = new DisplayContext[79];
        }

        this.dc[0] = new DisplayContext(0, new int[] {16});
        this.dc[1] = new DisplayContext(1, new int[] {16, 26});
        this.dc[2] = new DisplayContext(2, new int[] {16, 25});
        this.dc[7] = new DisplayContext(7, new int[] {16, 34});
        this.dc[3] = new DisplayContext(3, new int[] {16, 17});
        this.dc[4] = new DisplayContext(4, new int[] {16, 18});
        this.dc[5] = new DisplayContext(5, new int[] {16, 0});
        this.dc[6] = new DisplayContext(6, new int[] {16, 27});
        this.dc[8] = new DisplayContext(8, new int[] {16, 37});
        this.dc[9] = new DisplayContext(9, new int[] {16, 35});
        this.dc[33] = new DisplayContext(33, new int[] {16, 38});
        this.dc[10] = new DisplayContext(10, new int[] {16, 19});
        this.dc[11] = new DisplayContext(11, new int[] {16, 20, 21, 19});
        this.dc[12] = new DisplayContext(12, new int[] {16, 20, 22, 19});
        this.dc[13] = new DisplayContext(13, new int[] {16, 20, 23, 19});
        this.dc[14] = new DisplayContext(14, new int[] {16, 20, 19});
        this.dc[15] = new DisplayContext(15, new int[] {16, 24, 19});
        this.dc[16] = new DisplayContext(16, new int[] {16, 39});
        this.dc[17] = new DisplayContext(17, new int[] {16, 20, 21, 39});
        this.dc[18] = new DisplayContext(18, new int[] {16, 20, 22, 39});
        this.dc[19] = new DisplayContext(19, new int[] {16, 20, 23, 39});
        this.dc[20] = new DisplayContext(20, new int[] {16, 20, 39});
        this.dc[21] = new DisplayContext(21, new int[] {16, 24, 39});
        this.dc[22] = new DisplayContext(22, new int[] {16, 23, 20, 19});
        this.dc[23] = new DisplayContext(23, new int[] {16, 31});
        this.dc[24] = new DisplayContext(24, new int[] {16, 41});
        this.dc[25] = new DisplayContext(25, new int[] {16, 43});
        this.dc[26] = new DisplayContext(26, new int[] {16, 44});
        this.dc[27] = new DisplayContext(27, new int[] {16, 19, 38});
        this.dc[28] = new DisplayContext(28, new int[] {16, 39, 38});
        this.dc[29] = new DisplayContext(29, new int[] {16, 50, 19});
        this.dc[30] = new DisplayContext(30, new int[] {16, 50, 39});
        this.dc[31] = new DisplayContext(31, new int[] {16, 51});
        this.dc[32] = new DisplayContext(32, new int[] {16, 21});
        this.dc[35] = new DisplayContext(35, new int[] {36});
        this.dc[36] = new DisplayContext(36, new int[] {36, 26});
        this.dc[37] = new DisplayContext(37, new int[] {36, 25});
        this.dc[42] = new DisplayContext(42, new int[] {36, 34});
        this.dc[38] = new DisplayContext(38, new int[] {36, 17});
        this.dc[39] = new DisplayContext(39, new int[] {36, 18});
        this.dc[40] = new DisplayContext(40, new int[] {36, 0});
        this.dc[41] = new DisplayContext(41, new int[] {36, 27});
        this.dc[43] = new DisplayContext(43, new int[] {36, 37});
        this.dc[44] = new DisplayContext(44, new int[] {36, 35});
        this.dc[45] = new DisplayContext(45, new int[] {36, 19});
        this.dc[46] = new DisplayContext(46, new int[] {36, 20, 21, 19});
        this.dc[47] = new DisplayContext(47, new int[] {36, 20, 22, 19});
        this.dc[48] = new DisplayContext(48, new int[] {36, 20, 23, 19});
        this.dc[49] = new DisplayContext(49, new int[] {36, 20, 19});
        this.dc[50] = new DisplayContext(50, new int[] {36, 24, 19});
        this.dc[51] = new DisplayContext(51, new int[] {36, 39});
        this.dc[52] = new DisplayContext(52, new int[] {36, 20, 21, 39});
        this.dc[53] = new DisplayContext(53, new int[] {36, 20, 22, 39});
        this.dc[54] = new DisplayContext(54, new int[] {36, 20, 23, 39});
        this.dc[55] = new DisplayContext(55, new int[] {36, 20, 39});
        this.dc[56] = new DisplayContext(56, new int[] {36, 24, 39});
        this.dc[57] = new DisplayContext(57, new int[] {36, 31});
        this.dc[58] = new DisplayContext(58, new int[] {36, 43});
        this.dc[59] = new DisplayContext(59, new int[] {36, 44});
        this.dc[60] = new DisplayContext(60, new int[] {36, 19, 38});
        this.dc[61] = new DisplayContext(61, new int[] {36, 39, 38});
        this.dc[62] = new DisplayContext(62, new int[] {36, 50, 19});
        this.dc[63] = new DisplayContext(63, new int[] {36, 50, 39});
        this.dc[64] = new DisplayContext(64, new int[] {36, 51});
        this.dc[66] = new DisplayContext(66, new int[] {36, 21});
        this.dc[67] = new DisplayContext(67, new int[] {26});
        this.dc[68] = new DisplayContext(68, new int[] {25});
        this.dc[69] = new DisplayContext(69, new int[] {34});
        this.dc[71] = new DisplayContext(71, new int[] {27});
        this.dc[72] = new DisplayContext(72, new int[] {33});
        this.dc[76] = new DisplayContext(76, new int[] {58});
        this.dc[77] = new DisplayContext(77, new int[] {20, 102, 101, 58});
        this.dc[73] = new DisplayContext(73, new int[] {20, 102, 101});
        this.dc[74] = new DisplayContext(74, new int[] {20, 102, 101, 33});
        this.dc[75] = new DisplayContext(75, new int[0]);
        this.dc[78] = new DisplayContext(78, new int[] {16, 59});

        if (this.framework.getKombiType() == 4) {
            this.defineContextsForG24();
        }

        /* cluster map: the CarPlay twins of the map contexts, after the stock ones */
        if (this.clusterMap != null) {
            try {
                this.defineClusterMapContexts();
            } catch (Throwable var1) {
                this.clusterMap = null;
                this.clusterMapLog("cluster map: off, contexts not defined: " + var1);
            }
        }
    }

    /* cluster map */
    private void defineClusterMapContexts() {
        int[][] var1 = new int[this.dc.length][];

        for (int var2 = 0; var2 < this.dc.length; var2++) {
            var1[var2] = this.dc[var2] == null ? null : this.dc[var2].getDisplayableList();
        }

        int[][] var3 = this.clusterMap.define(var1);
        DisplayContext[] var4 = new DisplayContext[var3.length];

        System.arraycopy(this.dc, 0, var4, 0, this.dc.length);

        for (int var5 = this.dc.length; var5 < var3.length; var5++) {
            var4[var5] = new DisplayContext(var5, var3[var5]);
        }

        this.dc = var4;
    }

    private void defineContextsForG24() {
        for (int var1 = 0; var1 < 79; var1++) {
            if (this.dc[var1] != null) {
                byte var2 = 20;
                int[] var3 = this.createG24ContextWithKDK(var1, var2);

                this.dc[var1 + 79] = new DisplayContext(var1 + 79, var3);
            }
        }
    }

    private int[] createG24ContextWithKDK(int var1, int var2) {
        int var4 = -1;
        int[] var3 = this.dc[var1].getDisplayableList();

        for (int var6 = 0; var6 < var3.length; var6++) {
            int var5 = var3[var6];

            if (var5 == var2) {
                var4 = var6;
                break;
            }
        }

        int[] var9;

        if (var4 == -1) {
            var9 = new int[var3.length + 1];
        }
        else {
            var9 = new int[var3.length];
        }

        var9[0] = var2;
        int var7 = 1;

        for (int var8 = 0; var8 < var3.length; var8++) {
            if (var3[var8] != var2) {
                var9[var7] = var3[var8];
                var7++;
            }
        }

        return var9;
    }

    protected void configureDM() {
        if (this.framework.getSysConst(541) == 2) {
            this.createImageDisplayable(
                new ResourceLocator(102, "/mnt/app/eso/hmi/lsd/images/HMISystemEvoHigh/987.png"),
                102);
            this.createImageDisplayable(
                new ResourceLocator(101, "/mnt/app/eso/hmi/lsd/images/HMISystemEvoHigh/987.png"),
                101);
        }
    }

    /* cluster map: its links start once the display manager runs */
    public void start(BundleContext var1) {
        super.start(var1);
        this.clusterMapContext = var1;

        if (this.clusterMap != null) {
            try {
                this.clusterMap.startLinks();
            } catch (Throwable var2) {
                this.clusterMapFailed(var2);
            }
        }
    }

    public void setupKDKBackground(int var1) {
    }

    public void activeContext(int var1, int var2) {
    }

    public void setKDKVisible(int var1, int var2) {
        this.log.log(1000000, "DisplayManager#setKDKVisible visibleKDK %1 terminal %2 ", var1,
                     var2);

        if (this.visibleKDKs[var2] != var1) {
            this.visibleKDKs[var2] = var1;
            int var3 = this.getCurrentContextID(var2);

            if (var1 == -1) {
                this.removeKDKFromContext(var2, var3);
            }
            else {
                this.switchContext(var3, var2, null);
            }
        }
    }

    private void removeKDKFromContext(int var1, int var2) {
        if (var1 == 0) {
            if (var2 >= 79) {
                this.switchContext(var2 % 79, 0, null);
            }
        }
        else if (var1 == 1 && this.framework.getSysConst(541) == 2) {
            if (var2 == 74) {
                this.switchContext(72, var1, null);
            }
            else if (var2 == 77) {
                this.switchContext(76, var1, null);
            }
            else if (var2 == 73) {
                this.switchContext(75, var1, null);
            }
            else {
                this.switchContext(var2, var1, null);
            }
        }
    }

    public boolean isKDKVisible(int var1) {
        return this.visibleKDKs[var1] != -1;
    }

    public int getVisibleKDK(int var1) {
        return this.visibleKDKs[var1];
    }

    public synchronized void switchContext(int var1, int var2, IDisplayListener var3) {
        this.log.log(
            1000000,
            "DisplayManager#switchContext visibleKDK %1 terminal %2 ",
            this.visibleKDKs[var2],
            var2);

        if (this.visibleKDKs[var2] == 20) {
            var1 = this.addKDKToContext(var1);
        }

        /* cluster map: the mapping knows the terminal */
        this.clusterMapTerminal = var2;

        try {
            super.switchContext(var1, var2, var3);
        } finally {
            this.clusterMapTerminal = -1;
        }

        if (SHOW_DM_INFO && this.getCurrentContextID(var2) > -1) {
            this.postStatisticInfoContextGeneral(var1, var2);
            this.postStatisticInfoContextOpacity(var1, var2);
        }

        /* cluster map: the layer takes the place of the new context's map */
        ClusterMap var4 = this.clusterMap;

        if (var4 != null) {
            try {
                var4.switched(var1, var2);
            } catch (Throwable var5) {
                this.clusterMapFailed(var5);
            }
        }
    }

    private void postStatisticInfoContextGeneral(int var1, int var2) {
        HMIService var3 = this.framework.getHMIService();
        String[] var4 = this.createContextInfo(var1);
        ScreenDebugInfoEvent var5 = new ScreenDebugInfoEvent(var3.getRootWindow(0), var4, 19);

        var3.getEventDispatcher().postEvent(var5);
    }

    private String[] createContextInfo(int var1) {
        int[] var2 = this.getDisplayables(var1);
        String[] var3 = new String[var2.length + 1];

        var3[0] = new Buffer("DM: context = ").append(var1).toString();

        for (int var4 = 0; var4 < var2.length; var4++) {
            var3[var4 + 1] =
                new Buffer("displayable: ").append(var4).append(" = ").append(
                    var2[var4]).toString();
        }

        return var3;
    }

    private void postStatisticInfoContextOpacity(int var1, int var2) {
        HMIService var3 = this.framework.getHMIService();
        String[] var4 = this.createOpacityInfo(var1, var2);
        ScreenDebugInfoEvent var5 = new ScreenDebugInfoEvent(var3.getRootWindow(0), var4, 20);

        var3.getEventDispatcher().postEvent(var5);
    }

    private String[] createOpacityInfo(int var1, int var2) {
        int[] var3 = this.getDisplayables(var1);
        String[] var4 = new String[var3.length + 1];

        var4[0] = "DM: displayable opacity";

        for (int var5 = 0; var5 < var3.length; var5++) {
            var4[var5 + 1] =
                new Buffer()
                .append(var3[var5])
                .append(" = ")
                .append(this.getOpacity(var3[var5], var2))
                .toString();
        }

        return var4;
    }

    private int addKDKToContext(int var1) {
        if (this.framework.getKombiType() == 4) {
            var1 += 79;
        }
        else if (this.framework.getSysConst(541) == 2) {
            switch (var1) {
            case 72:
                var1 = 74;
                break;
            case 73:
            default:
                var1 = 73;
                break;
            case 74:
                var1 = 74;
                break;
            case 75:
                var1 = 73;
                break;
            case 76:
                var1 = 77;
                break;
            case 77:
                var1 = 77;
            }

            this.log.log(1000000, "DisplayManager#addKDKToContext new context %1 ", var1);
        }

        return var1;
    }

    public void setKDKOpacity(int var1, int var2) {
        if (this.visibleKDKs[var1] != -1) {
            super.setOpacity(this.visibleKDKs[var1], var1, var2);
        }
    }

    public void setOpacity(int var1, int var2, int var3) {
        /* cluster map: the layer gets what the display manager gets for the map (the stock cache drops repeats) */
        ClusterMap var4 = this.clusterMap;
        boolean var5 = false;

        if (var4 != null && var2 == 0 && var1 >= 0 && var1 < 110) {
            try {
                var5 = !this.framework.isSimulator() && this.getOpacity(var1, var2) != var3;
            } catch (Throwable var7) {
                this.clusterMapFailed(var7);
            }
        }

        super.setOpacity(var1, var2, var3);

        if (SHOW_DM_INFO && this.getCurrentContextID(var2) > -1) {
            this.postStatisticInfoContextOpacity(this.getCurrentContextID(var2), var2);
        }

        if (var5) {
            try {
                var4.mapFaded(var1, var2, var3);
            } catch (Throwable var6) {
                this.clusterMapFailed(var6);
            }
        }
    }

    /* cluster map: the layer goes where the map goes */
    public void setPosition(int var1, int var2, int var3, int var4) {
        super.setPosition(var1, var2, var3, var4);
        ClusterMap var5 = this.clusterMap;

        if (var5 != null) {
            try {
                var5.mapPlaced(var1, var2, var3, var4);
            } catch (Throwable var6) {
                this.clusterMapFailed(var6);
            }
        }
    }

    /* cluster map: a fade of the map is the layer's too */
    public void fadeToOpacity(int var1, int var2, int var3, int var4) {
        super.fadeToOpacity(var1, var2, var3, var4);
        ClusterMap var5 = this.clusterMap;

        if (var5 != null) {
            try {
                var5.mapFading(var1, var2, var3, var4);
            } catch (Throwable var6) {
                this.clusterMapFailed(var6);
            }
        }
    }

    /* cluster map: any failure ends it until the next start; the HMI's own context goes out again as itself, and twins
     * already confirmed still map back */
    private void clusterMapFailed(Throwable var1) {
        try {
            ClusterMap var2 = this.clusterMap;

            if (var2 != null) {
                var2.fail(var1);
            }
        } catch (Throwable var3) {
            this.clusterMapLog("cluster map: failure not handled: " + var3);
        }
    }

    /* cluster map: the HMI's error channel and a small file of its own (/tmp is RAM) */
    void clusterMapLog(String var1) {
        try {
            this.log.log(10000, var1);
        } catch (Throwable var7) {
            // logging must never matter
        }

        FileOutputStream var2 = null;

        try {
            File var3 = new File(CLUSTER_MAP_LOG);

            var2 = new FileOutputStream(CLUSTER_MAP_LOG, var3.length() < 262144L);
            var2.write((System.currentTimeMillis() + " " + var1 + "\n").getBytes());
        } catch (Throwable var6) {
            // logging must never matter
        } finally {
            if (var2 != null) {
                try {
                    var2.close();
                } catch (Throwable var5) {
                    // closing a log
                }
            }
        }
    }

    /* cluster map: what ClusterMap needs from the display manager */
    private final class MapHost implements ClusterMap.Host {
        private MapHost() {
        }

        public int currentContext(int var1) {
            return DisplayManagerMIB2High.this.getCurrentContextID(var1);
        }

        private DSIDisplayManagement dsi() {
            if (DisplayManagerMIB2High.this.clusterMapDsi == null
                && DisplayManagerMIB2High.this.clusterMapContext != null) {
                BundleContext var1 = DisplayManagerMIB2High.this.clusterMapContext;
                ServiceReference var2 =
                    var1.getServiceReference(DSIDisplayManagement.class.getName());

                if (var2 != null) {
                    DisplayManagerMIB2High.this.clusterMapDsi =
                        (DSIDisplayManagement) var1.getService(var2);
                }
            }

            return DisplayManagerMIB2High.this.clusterMapDsi;
        }

        public void switchInternal(int var1, int var2) {
            DSIDisplayManagement var3 = this.dsi();

            if (var3 != null && var2 == 0) {
                var3.switchContext(var1, 0, 0);
            }
        }

        public void position(int var1, int var2, int var3, int var4) {
            DSIDisplayManagement var5 = this.dsi();

            if (var5 != null && var2 == 0) {
                var5.setPosition(var1, 0, var3, var4);
            }
        }

        public void opacity(int var1, int var2, int var3) {
            DSIDisplayManagement var4 = this.dsi();

            if (var4 != null && var2 == 0) {
                var4.setOpacity(var1, 0, var3);
            }
        }

        public void fade(int var1, int var2, int var3, int var4) {
            DSIDisplayManagement var5 = this.dsi();

            if (var5 != null && var2 == 0) {
                var5.fadeToOpacity(var1, 0, var3, var4);
            }
        }

        /* as MapControllerEvoHigh: the small stage of the Sport skin moves the map; full screen until the HMI is up */
        public int stage() {
            try {
                HMITerminal var1 =
                    DisplayManagerMIB2High.this.framework.getHMIService().getHMITerminal(0);
                boolean var2 = false;

                if (var1 instanceof HMITerminalImpl) {
                    IViewSizeManager var3 = ((HMITerminalImpl) var1).getViewSizeManager();

                    var2 = var3 != null && var3.getCurrentViewSize() == 1;
                }

                if (!var2) {
                    return ClusterMap.STAGE_FULL;
                }

                return var1 instanceof HMITerminalEvo && ((HMITerminalEvo) var1).getSkin() == 1
            ? ClusterMap.STAGE_SPORT
            : ClusterMap.STAGE_CLASSIC;
            } catch (Throwable var4) {
                return ClusterMap.STAGE_FULL;
            }
        }

        /* the R8 layouts' map y (constant 83) */
        public int largeStageMapY() {
            try {
                HMITerminal var1 =
                    DisplayManagerMIB2High.this.framework.getHMIService().getHMITerminal(0);

                if (var1 instanceof HMITerminalImpl) {
                    Layout var2 = ((HMITerminalImpl) var1).getLayout();

                    if (var2 != null) {
                        return var2.getIntegerConstant(83);
                    }
                }
            } catch (Throwable var3) {
                // the R8 layouts' value
            }

            return -16;
        }

        public Object lock() {
            return DisplayManagerMIB2High.this;
        }

        public void log(String var1) {
            DisplayManagerMIB2High.this.clusterMapLog(var1);
        }

    }

    private class DisplayManagerProvider implements DumpInfoProvider {
        private DisplayManagerProvider() {
        }

        public String getName() {
            return "DisplayManager-Info";
        }

        public void dump(PrintStream var1, String var2) {
            this.dumpTerminalInfo(var1, 0);
            this.dumpTerminalInfo(var1, 1);
        }

        private void dumpTerminalInfo(PrintStream var1, int var2) {
            var1.println("DM info for terminal: " + var2);

            if (DisplayManagerMIB2High.this.getCurrentContextID(var2) != -1) {
                String[] var3 =
                    DisplayManagerMIB2High.this.createContextInfo(
                        DisplayManagerMIB2High.this.getCurrentContextID(var2));
                String[] var4 =
                    DisplayManagerMIB2High.this.createOpacityInfo(
                        DisplayManagerMIB2High.this.getCurrentContextID(var2), var2);

                for (int var5 = 0; var5 < var3.length; var5++) {
                    var1.println(var3[var5]);
                }

                for (int var6 = 0; var6 < var4.length; var6++) {
                    var1.println(var4[var6]);
                }
            }
            else {
                var1.println("no context activated ");
            }
        }

    }
}
