package com.phonemod;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Top-down map built only from chunks the client already has loaded. 0 = unknown. */
final class MapView {
    static final int N = 60;
    final int[] cells = new int[N * N];
    private final int[] heights = new int[N * N];
    long last;

    void update(ClientLevel lv, int cx, int cz, int py, int step) {
        last = System.currentTimeMillis();
        boolean ceil = lv.dimensionType().hasCeiling();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) {
            int wx = cx + (i - N / 2) * step, wz = cz + (j - N / 2) * step;
            if (!lv.getChunkSource().hasChunk(wx >> 4, wz >> 4)) { cells[i * N + j] = 0; continue; }
            int y;
            if (ceil) { y = py - 48; for (int t = py + 2; t > py - 48; t--) { p.set(wx, t, wz); if (!lv.getBlockState(p).isAir()) { y = t; break; } } }
            else y = lv.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) - 1;
            p.set(wx, y, wz);
            BlockState s = lv.getBlockState(p);
            heights[i * N + j] = y;
            cells[i * N + j] = 0xFF000000 | s.getMapColor(lv, p).col;
        }
        for (int i = 0; i < N; i++) for (int j = 1; j < N; j++) { // relief shading like vanilla maps
            int c = cells[i * N + j]; if (c == 0 || cells[i * N + j - 1] == 0) continue;
            int d = heights[i * N + j] - heights[i * N + j - 1];
            float f = d > 0 ? 1.12f : d < 0 ? 0.82f : 1f;
            cells[i * N + j] = 0xFF000000 | Math.min(255, (int) (((c >> 16) & 255) * f)) << 16 | Math.min(255, (int) (((c >> 8) & 255) * f)) << 8 | Math.min(255, (int) ((c & 255) * f));
        }
    }
}
