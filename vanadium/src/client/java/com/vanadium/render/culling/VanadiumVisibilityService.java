package com.vanadium.render.culling;

import com.vanadium.VanadiumClient;
import com.vanadium.VanadiumCommon;
import com.vanadium.api.VanadiumVisibilityProvider;

public final class VanadiumVisibilityService implements VanadiumVisibilityProvider {
    private static final VanadiumVisibilityService INSTANCE = new VanadiumVisibilityService();
    private VanadiumVisibilityService() { }
    public static void init() { VanadiumClient.setVisibilityProvider(INSTANCE); }
    @Override public boolean isSectionVisible(int x, int y, int z) {
        return !(VanadiumCommon.config().entityOcclusionCulling || VanadiumCommon.config().blockEntityOcclusionCulling)
                || EntityOcclusionManager.sectionVisible(x, y, z);
    }
    @Override public boolean isBoxOccluded(double x0, double y0, double z0, double x1, double y1, double z1) {
        return (VanadiumCommon.config().entityOcclusionCulling || VanadiumCommon.config().blockEntityOcclusionCulling)
                && EntityOcclusionManager.boxOccluded(x0, y0, z0, x1, y1, z1);
    }
    @Override public long terrainRevisionStamp() { return EntityOcclusionManager.terrainStamp(); }
    @Override public int visibleSectionCount() { return EntityOcclusionManager.visibleSections(); }
    @Override public int occludedEntityCount() { return EntityOcclusionManager.occludedEntities(); }
    @Override public int occludedBlockEntityCount() { return EntityOcclusionManager.occludedBlockEntities(); }
}
