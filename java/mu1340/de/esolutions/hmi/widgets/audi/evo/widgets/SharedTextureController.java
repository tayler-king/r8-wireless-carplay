package de.esolutions.hmi.widgets.audi.evo.widgets;

import de.esolutions.hmi.widgets.audi.base.widgets.AbstractWidgetController;
import de.esolutions.hmi.widgets.audi.base.widgets.IRenderer;
import de.virtualcockpit.clustermap.ClusterMap;

/**
 * The stock MU1340 controller, with container map snapshots hidden while the phone's map stands in.
 */
public class SharedTextureController extends AbstractWidgetController {
    public static final int UPDATE_MODE_ONCE = 0;
    public static final int UPDATE_MODE_MANUAL = 1;
    public static final int UPDATE_MODE_CONTINUOUS = 2;
    private ISharedTextureRenderer renderer;
    private int displayableID = -1;
    private int updateMode = 0;
    private int updateInterval = 0;
    private int[] captureRect;
    private boolean r8distinction = false;
    private boolean containerMap;

    public IRenderer getRenderer() {
        return this.renderer;
    }

    public void setRenderer(ISharedTextureRenderer var1) {
        this.renderer = var1;
    }

    protected void initializeWidget() {
        super.initializeWidget();
        this.checkForR8Hack();
    }

    private void checkForR8Hack() {
        if (this.r8distinction
            && this.terminal != null
            && this.terminal.getCarCodingHelper() != null
            && this.terminal.getCarCodingHelper().isR8()
            && this.hasBitmap(1)) {
            this.bitmapIndices[0] = this.bitmapIndices[1];
        }
    }

    public void setDisplayableID(int var1) {
        logWidgetSharedTexture.log(10000000, "SharedTextureController#setDisplayableID %1", var1);
        this.displayableID = var1;
        this.setCompositesDirty(true);
        this.renderer.updateSharedTexture();
        this.checkVisibility();
    }

    private void checkVisibility() {
        if (this.getParent() instanceof ContainerController) {
            ((ContainerController) this.parent).handleSharedTextureController();
        }
    }

    public int getDisplayableID() {
        return this.displayableID;
    }

    public void setUpdateMode(int var1) {
        this.updateMode = var1;
    }

    public int getUpdateMode() {
        return this.updateMode;
    }

    public void setUpdateInterval(int var1) {
        this.updateInterval = var1;
    }

    public int getUpdateInterval() {
        return this.updateInterval;
    }

    private void updateRendererVisibility() {
        if (this.renderer != null) {
            this.renderer.setVisible(this.shouldRender());
        }
    }

    public void setVisible(boolean var1) {
        if (this.isVisible() != var1) {
            super.setVisible(var1);
            this.updateRendererVisibility();
        }
    }

    public void setOnScreen(boolean var1) {
        if (this.isOnScreen() != var1) {
            super.setOnScreen(var1);
            this.updateRendererVisibility();
        }
    }

    public void setR8Distinction(boolean var1) {
        this.r8distinction = var1;
    }

    public void setVisibleOnCurrentStage(boolean var1) {
        if (this.isVisibleOnCurrentStage() != var1) {
            super.setVisibleOnCurrentStage(var1);
            this.updateRendererVisibility();
        }
    }

    public void setHMIBackgroundOpaque(boolean var1) {
        if (!this.containerMap) {
            this.containerMap = true;
            this.updateRendererVisibility();
        }

        this.renderer.setHMIBackgroundOpaque(var1 && !this.standsIn());
    }

    public boolean shouldRender() {
        return super.shouldRender() && !this.standsIn();
    }

    private boolean standsIn() {
        try {
            if (!ClusterMap.standsIn()) {
                return false;
            }

            if (this.containerMap) {
                return ClusterMap.isStockMap(this.displayableID);
            }

            return this.getParent() instanceof ContainerController
                   && ClusterMap.isStockOverlay(this.displayableID);
        } catch (Throwable error) {
            logWidgetSharedTexture.log(10000000, "CarPlay map snapshot guard failed: %1",
                                       error.toString());

            return false;
        }
    }

    public void setCaptureRect(int var1, int var2, int var3, int var4) {
        if (this.captureRect == null) {
            this.captureRect = new int[4];
        }

        this.captureRect[0] = var1;
        this.captureRect[1] = var2;
        this.captureRect[2] = var3;
        this.captureRect[3] = var4;
    }

    public int[] getCaptureRect() {
        return this.captureRect;
    }

    public boolean useCaptureRect() {
        return this.captureRect != null;
    }

}
