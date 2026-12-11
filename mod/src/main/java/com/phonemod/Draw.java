package com.phonemod;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;

/** Every low-level drawing call lives here, so if Mojang renames rendering classes in a snapshot there is ONE file to fix. */
final class Draw {
    private Draw() {}

    static void fill(GuiGraphicsExtractor g, int x, int y, int w, int h, int c) { g.fill(x, y, x + w, y + h, c); }

    /** Rounded rectangle. top/bottom choose which pair of corners is rounded. */
    static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c, boolean top, boolean bottom) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < r; i++) {
            double d = r - i - 0.5;
            int inset = r - (int) Math.round(Math.sqrt(Math.max(0, r * r - d * d)));
            if (top) g.fill(x + inset, y + i, x + w - inset, y + i + 1, c); else g.fill(x, y + i, x + w, y + i + 1, c);
            if (bottom) g.fill(x + inset, y + h - i - 1, x + w - inset, y + h - i, c); else g.fill(x, y + h - i - 1, x + w, y + h - i, c);
        }
        g.fill(x, y + r, x + w, y + h - r, c);
    }
    static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) { round(g, x, y, w, h, r, c, true, true); }

    static void text(GuiGraphicsExtractor g, Font f, String s, int x, int y, int c) { g.text(f, s, x, y, c, false); }
    static void center(GuiGraphicsExtractor g, Font f, String s, int cx, int y, int c) { g.text(f, s, cx - f.width(s) / 2, y, c, false); }

    static int lerp(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t), gg = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t), bb = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | r << 16 | gg << 8 | bb;
    }

    /** Player head from their skin, or a coloured circle with their initial when we have no skin (e.g. they are on another server). */
    static void head(GuiGraphicsExtractor g, Font f, UUID id, String name, int x, int y, int size) {
        var conn = Minecraft.getInstance().getConnection();
        PlayerInfo info = conn == null ? null : conn.getPlayerInfo(id);
        if (info != null) { PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size); return; }
        round(g, x, y, size, size, size / 2, lerp(0xFF5E5CE6, 0xFFFF375F, (name.hashCode() & 255) / 255f));
        center(g, f, name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), x + size / 2, y + size / 2 - 4, 0xFFFFFFFF);
    }
    static void head(GuiGraphicsExtractor g, Font f, int x, int y, int size) { // yourself
        var p = Minecraft.getInstance().player;
        if (p == null) return;
        var conn = Minecraft.getInstance().getConnection();
        PlayerInfo info = conn == null ? null : conn.getPlayerInfo(p.getUUID());
        if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size); else PlayerFaceExtractor.extractRenderState(g, DefaultPlayerSkin.get(p.getUUID()), x, y, size);
    }
}
