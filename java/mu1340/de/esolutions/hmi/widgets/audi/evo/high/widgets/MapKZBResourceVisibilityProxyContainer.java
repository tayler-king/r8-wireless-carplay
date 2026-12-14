package de.esolutions.hmi.widgets.audi.evo.high.widgets;

import de.audi.atip.hmi.event.EventDispatcher;
import de.audi.atip.hmi.event.RunnableEvent;
import de.esolutions.hmi.widgets.audi.base.AbstractWidget;
import de.esolutions.hmi.widgets.audi.base.InitializationContext;
import de.esolutions.hmi.widgets.audi.base.eal.IMixedListCallback;
import de.esolutions.hmi.widgets.audi.base.eal.MixedListKZBMerger;
import de.esolutions.hmi.widgets.audi.evo.widgets.LayoutContainerController;
import de.esolutions.hmi.widgets.audi.evo.widgets.MapOverlayPlateController;
import de.esolutions.hmi.widgets.audi.evo.widgets.MapStatuslineLabelContainer;
import de.virtualcockpit.clustermap.MapStatusBar;
import java.util.List;

/**
 * The unit's own MapKZBResourceVisibilityProxyContainer (MHI2_ER_AU62x_P5099_MU1340), unchanged
 * except where marked "cluster map": the instance that holds the navigation map screen's status bar
 * (altitude, street, map scale, map orientation) is off screen while the phone's CarPlay map stands
 * in for the stock map (de.virtualcockpit.clustermap MapStatusBar), and so is the smaller plate
 * (map scale and orientation) the screen shows in its place while the stock map is scrolled. The
 * route briefing's instance, which holds no status bar, keeps the stock behaviour. What the unit
 * asks for (off screen until the map's KZB resource is merged) applies again once the phone's map
 * is gone.
 */
public class MapKZBResourceVisibilityProxyContainer extends LayoutContainerController
implements IMixedListCallback, MapStatusBar.Listener {
    /* cluster map */
    private boolean statusBar;
    private volatile boolean requestedOnScreen = true;
    private AbstractWidget hiddenPlate;

    public void connected(InitializationContext var1) {
        super.connected(var1);
        MixedListKZBMerger.addCallbackListener(this);

        if (!MixedListKZBMerger.kzbMerged) {
            mapOverlayLogCh.log(
                10000,
                "MapKZBResourceVisibilityProxyContainer#connected KZB Resource not loaded. Set on screen"
                + " to false.");
            this.setOnScreen(false);
        }

        /* cluster map */
        try {
            this.statusBar = holds(this, MapStatuslineLabelContainer.class);

            if (this.statusBar) {
                MapStatusBar.add(this);
                this.applyStatusBar();
            }
        } catch (Throwable var2) {
            this.statusBar = false;
        }
    }

    public void disconnecting() {
        super.disconnecting();
        MixedListKZBMerger.removeCallbackListener(this);
        /* cluster map */
        MapStatusBar.remove(this);
    }

    public void kZBMergedCallback(boolean var1) {
        if (var1) {
            mapOverlayLogCh.log(
                10000,
                "MapKZBResourceVisibilityProxyContainer#kZBMergedCallback KZB Resource now loaded. Set on"
                + " screen to true.");
            this.setOnScreen(true);
            this.setCompositesDirty(true);
        }
    }

    /* cluster map: what the unit asks for, kept off screen while the phone's map stands in */
    public void setOnScreen(boolean var1) {
        this.requestedOnScreen = var1;
        super.setOnScreen(var1 && !(this.statusBar && MapStatusBar.hidden()));
    }

    /* cluster map: applied on the HMI's own thread */
    public void mapStatusBarChanged() {
        Runnable var1 =
            new Runnable() {
            public void run() {
                MapKZBResourceVisibilityProxyContainer.this.applyStatusBar();
            }

        };
        EventDispatcher var2 = hmiService != null ? hmiService.getEventDispatcher() : null;

        if (var2 != null && !var2.isDispatchThread()) {
            var2.postEvent(new RunnableEvent(var1));
        }
        else {
            var1.run();
        }
    }

    /* cluster map */
    void applyStatusBar() {
        if (!this.statusBar) {
            return;
        }

        boolean var1 = MapStatusBar.hidden();

        super.setOnScreen(this.requestedOnScreen && !var1);

        if (var1) {
            if (this.hiddenPlate == null) {
                AbstractWidget var2 = this.scrollPlate();

                if (var2 != null && var2.isOnScreen()) {
                    var2.setOnScreen(false);
                    this.hiddenPlate = var2;
                }
            }
        }
        else if (this.hiddenPlate != null) {
            this.hiddenPlate.setOnScreen(true);
            this.hiddenPlate = null;
        }
    }

    /* cluster map: the screen's plate for a scrolled map, the other container beside this one holding a status plate
     * and the orientation widget */
    private AbstractWidget scrollPlate() {
        AbstractWidget var1 = this.getParent();

        if (var1 == null) {
            return null;
        }

        List var2 = var1.getChildren();

        for (int var3 = 0; var3 < var2.size(); var3++) {
            Object var4 = var2.get(var3);

            if (var4 != this && var4 instanceof LayoutContainerController) {
                AbstractWidget var5 = (AbstractWidget) var4;

                if (holds(var5, MapOverlayPlateController.class)
                    && holds(var5, SideBarOrientationWidget.class)) {
                    return var5;
                }
            }
        }

        return null;
    }

    /* cluster map */
    private static boolean holds(AbstractWidget var0, Class var1) {
        List var2 = var0.getChildren();

        for (int var3 = 0; var3 < var2.size(); var3++) {
            if (var1.isInstance(var2.get(var3))) {
                return true;
            }
        }

        return false;
    }

}
