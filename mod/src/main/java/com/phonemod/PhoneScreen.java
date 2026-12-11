package com.phonemod;

import java.time.LocalTime;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;          // 1.21.9+ input event classes; adjust if your snapshot differs
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;

/** The iPhone-style UI. Immediate mode: every frame draws the page and re-registers its tap targets in `hits`. */
public class PhoneScreen extends Screen {
    private enum P { HOME, PHONE, FACETIME, MESSAGES, CHAT, MAPS, PINS, PICK, CONTACTS, SETTINGS, CALL }
    private record Hit(int x, int y, int w, int h, Runnable r) {}

    private static final int WHITE = 0xFFFFFFFF, GRAY = 0xFF8E8E93, GREEN = 0xFF30D158, RED = 0xFFFF453A, BLUE = 0xFF0A84FF, CARD = 0xFF1C1C1E;
    private static final int[] ZOOM = {1, 2, 4, 8};

    private P page = P.HOME;
    private UUID chatWith; private Phone.Wp pickWp;
    private int pw, ph, px, py, top, bottom, scroll, zoom = 1;
    private EditBox input; private Runnable inputAction = () -> {}; private String inputLabel = "";
    private final List<Hit> hits = new ArrayList<>();
    private final MapView map = new MapView();

    public PhoneScreen() { super(Component.literal("Phone")); if (Phone.call != null) page = P.CALL; }

    @Override protected void init() {
        ph = Math.min(300, height - 8); pw = ph / 2; px = (width - pw) / 2; py = (height - ph) / 2;
        top = py + 28; bottom = py + ph - 18;
        input = new EditBox(font, px + 8, bottom - 18, pw - 54, 16, CommonComponents.EMPTY);
        input.setMaxLength(200);
        addWidget(input);
        go(page);
    }

    private void go(P p) {
        page = p; scroll = 0; input.setValue("");
        boolean need = false;
        switch (p) {
            case CHAT -> { need = true; inputLabel = "Send"; inputAction = () -> { Phone.sendMsg(chatWith, input.getValue()); input.setValue(""); }; }
            case PINS -> { need = true; inputLabel = "Pin"; inputAction = () -> { Phone.addWaypoint(input.getValue().trim()); input.setValue(""); }; }
            case CONTACTS -> { need = true; inputLabel = "Add"; inputAction = () -> { String n = input.getValue().trim(); if (!n.isEmpty()) Phone.lookup(n); input.setValue(""); }; }
            case SETTINGS -> { need = true; inputLabel = "Save"; input.setValue(Phone.st.relay); inputAction = () -> { Phone.st.relay = input.getValue().trim(); Phone.save(); Phone.relay.reconnect(); }; }
            default -> {}
        }
        input.setVisible(need); input.setFocused(need);
    }

    // ---------- small widgets ----------
    private void tap(int x, int y, int w, int h, Runnable r) { hits.add(new Hit(x, y, w, h, r)); }
    private void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int color, Runnable r) {
        Draw.round(g, x, y, w, h, Math.min(8, h / 2), color);
        Draw.center(g, font, label, x + w / 2, y + (h - 8) / 2, WHITE);
        tap(x, y, w, h, r);
    }
    private int wrap(GuiGraphicsExtractor g, String s, int x, int y, int w, int c) {
        int yy = y;
        for (FormattedCharSequence l : font.split(FormattedText.of(s), w)) { g.text(font, l, x, yy, c, false); yy += 10; }
        return yy - y;
    }
    private void header(GuiGraphicsExtractor g, String title, P back) {
        Draw.text(g, font, "‹", px + 8, top - 2, BLUE); tap(px + 4, top - 6, 24, 16, () -> go(back));
        Draw.center(g, font, title, px + pw / 2, top - 2, WHITE);
    }
    private int rows() { return Math.max(1, (bottom - (top + 18)) / 28); }

    // ---------- frame ----------
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        super.extractRenderState(g, mx, my, dt);
        hits.clear();
        Draw.round(g, px - 3, py - 3, pw + 6, ph + 6, 22, 0xFF2C2C2E);
        if (page == P.HOME) {
            int bands = 8, bh = ph / bands + 1;
            for (int b = 0; b < bands; b++) {
                int c = Draw.lerp(0xFF1B2A5C, 0xFF7B2FF2, b / (float) (bands - 1));
                int y = py + b * (ph / bands), h = b == bands - 1 ? py + ph - y : bh;
                Draw.round(g, px, y, pw, h, 19, c, b == 0, b == bands - 1);
            }
        } else Draw.round(g, px, py, pw, ph, 19, 0xFF000000);
        statusBar(g);
        switch (page) {
            case HOME -> home(g);
            case PHONE -> contactsPage(g, "Phone", true, false);
            case FACETIME -> contactsPage(g, "FaceTime", true, true);
            case MESSAGES -> messages(g);
            case CHAT -> chat(g);
            case MAPS -> maps(g);
            case PINS -> pins(g);
            case PICK -> pick(g);
            case CONTACTS -> contacts(g);
            case SETTINGS -> settings(g);
            case CALL -> callPage(g);
        }
        if (input.visible) {
            input.extractRenderState(g, mx, my, dt);
            button(g, px + pw - 44, bottom - 18, 36, 16, inputLabel, BLUE, inputAction);
        }
        Draw.round(g, px + pw / 2 - 20, py + ph - 8, 40, 3, 2, WHITE); // home indicator
        tap(px + pw / 2 - 30, py + ph - 16, 60, 14, () -> go(P.HOME));
    }

    private void statusBar(GuiGraphicsExtractor g) {
        Draw.round(g, px + pw / 2 - 22, py + 5, 44, 11, 5, 0xFF000000);
        LocalTime t = LocalTime.now();
        Draw.text(g, font, String.format("%d:%02d", t.getHour(), t.getMinute()), px + 12, py + 7, WHITE);
        for (int i = 0; i < 4; i++) Draw.fill(g, px + pw - 52 + i * 3, py + 14 - i * 2, 2, 2 + i * 2, WHITE);
        Draw.fill(g, px + pw - 38, py + 8, 4, 4, Phone.relay.authed ? GREEN : RED); // relay status dot
        Draw.round(g, px + pw - 30, py + 7, 18, 8, 3, WHITE); Draw.round(g, px + pw - 29, py + 8, 14, 6, 2, GREEN);
        if (Phone.call != null && page != P.CALL) {
            Draw.round(g, px + 6, py + 19, pw - 12, 10, 5, GREEN);
            Draw.center(g, font, "Tap to return to call", px + pw / 2, py + 20, 0xFF000000);
            tap(px + 6, py + 19, pw - 12, 10, () -> go(P.CALL));
        }
    }

    // ---------- home ----------
    private void home(GuiGraphicsExtractor g) {
        record App(String name, String glyph, int color, P target) {}
        App[] apps = {
            new App("Phone", "Ph", GREEN, P.PHONE), new App("Messages", "Msg", 0xFF32D74B, P.MESSAGES), new App("FaceTime", "FT", 0xFF248A3D, P.FACETIME),
            new App("Maps", "Map", 0xFF0A84FF, P.MAPS), new App("Contacts", "Con", 0xFFFF9F0A, P.CONTACTS), new App("Settings", "Set", 0xFF636366, P.SETTINGS)};
        int cell = pw / 3, size = 30;
        for (int i = 0; i < apps.length; i++) {
            int cx = px + (i % 3) * cell + cell / 2, y = py + 50 + (i / 3) * 56;
            Draw.round(g, cx - size / 2, y, size, size, 8, apps[i].color());
            Draw.center(g, font, apps[i].glyph(), cx, y + 11, WHITE);
            Draw.center(g, font, apps[i].name(), cx, y + size + 3, WHITE);
            P target = apps[i].target();
            tap(cx - cell / 2, y, cell, size + 14, () -> go(target));
        }
        if (Phone.call != null && Phone.call.incoming && !Phone.call.active) go(P.CALL);
    }

    // ---------- Phone + FaceTime lists ----------
    private void contactsPage(GuiGraphicsExtractor g, String title, boolean call, boolean video) {
        header(g, title, P.HOME);
        int y = top + 14;
        if (!Phone.svcInstalled()) {
            Draw.round(g, px + 6, y, pw - 12, 48, 6, CARD);
            y += 4 + wrap(g, "Simple Voice Chat is not installed. Calls on your own server need it. Cross-server calls still work.", px + 10, y, pw - 20, 0xFFFFD60A);
            button(g, px + pw - 66, y, 56, 12, "Download", BLUE, () -> Util.getPlatform().openUri("https://modrinth.com/plugin/simple-voice-chat"));
            y += 20;
        }
        if (!Phone.relay.authed) { Draw.text(g, font, "Relay: " + Phone.relay.status, px + 8, y, RED); y += 12; }
        if (Phone.st.contacts.isEmpty()) { wrap(g, "No contacts yet. Open Contacts to add a friend.", px + 8, y + 6, pw - 16, GRAY); return; }
        int shown = 0, rows = Math.max(1, (bottom - y) / 28);
        List<Map.Entry<String, String>> list = new ArrayList<>(Phone.st.contacts.entrySet());
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - rows)));
        for (int i = scroll; i < list.size() && shown < rows; i++, shown++) {
            UUID u = UUID.fromString(list.get(i).getKey()); String n = list.get(i).getValue();
            int ry = y + shown * 28;
            Draw.head(g, font, u, n, px + 8, ry + 2, 20);
            Draw.text(g, font, n, px + 34, ry + 3, WHITE);
            boolean on = Phone.online(u), same = Phone.sameServer(u);
            String sub = !on ? "offline" : same ? "same server" : "other server";
            Draw.text(g, font, sub, px + 34, ry + 14, !on ? GRAY : same ? GREEN : GRAY);
            boolean can = on && Phone.relay.authed && Phone.call == null && (!video || same);
            button(g, px + pw - 44, ry + 5, 36, 14, video ? "Video" : "Call", can ? GREEN : 0xFF3A3A3C, () -> { if (can) { Phone.startCall(u); go(P.CALL); } });
        }
        if (video) Draw.text(g, font, "FaceTime needs the same server", px + 8, bottom - 10, GRAY);
    }

    // ---------- in call ----------
    private void callPage(GuiGraphicsExtractor g) {
        Phone.Call c = Phone.call;
        if (c == null) { go(P.HOME); return; }
        String name = Phone.nameOf(c.peer);
        boolean video = Phone.sameServer(c.peer);
        int cx = px + pw / 2;
        boolean talking = c.active && Phone.audio.peerTalking();
        int bob = talking ? (int) Math.round(Math.sin(System.currentTimeMillis() / 90.0) * 3) : 0;
        int size = video ? 64 : 44;
        Draw.head(g, font, c.peer, name, cx - size / 2, top + 14 + bob, size);
        Draw.center(g, font, name, cx, top + size + 24, WHITE);
        String status;
        if (c.active) { long s = (System.currentTimeMillis() - c.startMs) / 1000; status = String.format("%d:%02d  ·  %s", s / 60, s % 60, c.mode.equals("SVC") ? "Simple Voice Chat" : "Relay"); }
        else status = c.incoming ? (video ? "FaceTime incoming…" : "Incoming call…") : "Calling…";
        Draw.center(g, font, status, cx, top + size + 36, GRAY);
        if (video) { Draw.round(g, px + pw - 40, bottom - 90, 32, 32, 6, CARD); Draw.head(g, font, px + pw - 38, bottom - 88, 28); }
        int by = bottom - 36;
        if (c.incoming && !c.active) {
            button(g, px + 10, by, 52, 22, "Decline", RED, Phone::hangUp);
            button(g, px + pw - 62, by, 52, 22, "Accept", GREEN, Phone::accept);
        } else {
            button(g, px + 10, by, 52, 22, Phone.audio.muted ? "Unmute" : "Mute", 0xFF3A3A3C, () -> Phone.audio.muted = !Phone.audio.muted);
            button(g, px + pw - 62, by, 52, 22, "End", RED, Phone::hangUp);
        }
    }

    // ---------- messages ----------
    private void messages(GuiGraphicsExtractor g) {
        header(g, "Messages", P.HOME);
        int y = top + 14, shown = 0, rows = rows();
        List<Map.Entry<String, String>> list = new ArrayList<>(Phone.st.contacts.entrySet());
        if (list.isEmpty()) { wrap(g, "Add a contact first.", px + 8, y + 6, pw - 16, GRAY); return; }
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - rows)));
        for (int i = scroll; i < list.size() && shown < rows; i++, shown++) {
            UUID u = UUID.fromString(list.get(i).getKey()); String n = list.get(i).getValue(); int ry = y + shown * 28;
            Draw.head(g, font, u, n, px + 8, ry + 2, 20);
            Draw.text(g, font, n, px + 34, ry + 3, WHITE);
            List<Phone.Line> ls = Phone.chats.get(u);
            String prev = ls == null || ls.isEmpty() ? "" : ls.get(ls.size() - 1).text();
            Draw.text(g, font, font.plainSubstrByWidth(prev, pw - 44), px + 34, ry + 14, GRAY);
            tap(px + 4, ry, pw - 8, 26, () -> { chatWith = u; go(P.CHAT); });
        }
    }
    private void chat(GuiGraphicsExtractor g) {
        header(g, Phone.nameOf(chatWith), P.MESSAGES);
        List<Phone.Line> ls = Phone.chats.getOrDefault(chatWith, List.of());
        int y = bottom - 26; // draw newest at the bottom, going up
        for (int i = ls.size() - 1; i >= 0 && y > top + 12; i--) {
            Phone.Line l = ls.get(i);
            List<FormattedCharSequence> lines = font.split(FormattedText.of(l.text()), pw - 44);
            int h = lines.size() * 10 + 6; y -= h + 3;
            int w = Math.min(pw - 30, lines.stream().mapToInt(font::width).max().orElse(10) + 10);
            int x = l.mine() ? px + pw - 8 - w : px + 8;
            Draw.round(g, x, y, w, h, 7, l.mine() ? BLUE : 0xFF3A3A3C);
            int ty = y + 3; for (FormattedCharSequence s : lines) { g.text(font, s, x + 5, ty, WHITE, false); ty += 10; }
        }
    }

    // ---------- maps ----------
    private void maps(GuiGraphicsExtractor g) {
        header(g, "Maps", P.HOME);
        Minecraft mc = Minecraft.getInstance(); String key = Phone.serverKey();
        if (!Phone.mapOn()) {
            Draw.center(g, font, "Turn on Maps for", px + pw / 2, top + 30, WHITE);
            Draw.center(g, font, font.plainSubstrByWidth(key, pw - 16), px + pw / 2, top + 42, BLUE);
            wrap(g, "Maps only shows chunks you have loaded and lets friends see you if you choose.", px + 10, top + 62, pw - 20, GRAY);
            button(g, px + 10, top + 110, pw / 2 - 14, 20, "No", 0xFF3A3A3C, () -> go(P.HOME));
            button(g, px + pw / 2 + 4, top + 110, pw / 2 - 14, 20, "Yes", GREEN, () -> Phone.setMap(true));
            return;
        }
        int step = ZOOM[zoom], size = MapView.N * 2, mx0 = px + (pw - size) / 2, my0 = top + 12;
        double ppx = mc.player.getX(), ppz = mc.player.getZ(); String dim = Phone.dimId(mc);
        if (System.currentTimeMillis() - map.last > 500) map.update(mc.level, (int) Math.floor(ppx), (int) Math.floor(ppz), (int) mc.player.getY(), step);
        Draw.fill(g, mx0 - 1, my0 - 1, size + 2, size + 2, 0xFF3A3A3C);
        for (int i = 0; i < MapView.N; i++) for (int j = 0; j < MapView.N; j++) { int c = map.cells[i * MapView.N + j]; Draw.fill(g, mx0 + i * 2, my0 + j * 2, 2, 2, c == 0 ? 0xFF111111 : c); }
        Draw.text(g, font, "N", mx0 + size / 2 - 2, my0 + 1, WHITE);
        // pins
        for (Phone.Wp w : Phone.waypoints()) if (w.dim.equals(dim)) marker(g, mx0, my0, size, (w.x - ppx) / step, (w.z - ppz) / step, RED, w.name);
        // friends (only fresh positions)
        long now = System.currentTimeMillis();
        for (var e : Phone.friendPos.entrySet()) if (now - e.getValue().t() < 6000 && e.getValue().dim().equals(dim))
            marker(g, mx0, my0, size, (e.getValue().x() - ppx) / step, (e.getValue().z() - ppz) / step, GREEN, Phone.nameOf(e.getKey()));
        Draw.fill(g, mx0 + size / 2 - 2, my0 + size / 2 - 2, 5, 5, 0xFF000000); Draw.fill(g, mx0 + size / 2 - 1, my0 + size / 2 - 1, 3, 3, WHITE);
        int y = my0 + size + 4;
        Draw.text(g, font, String.format("%d  %d  %d   1px=%d", (int) ppx, (int) mc.player.getY(), (int) ppz, step / 2 == 0 ? 1 : step / 2), px + 8, y, GRAY);
        y += 12; int bw = (pw - 20) / 3;
        button(g, px + 6, y, bw, 14, "Zoom −", 0xFF3A3A3C, () -> { zoom = Math.min(ZOOM.length - 1, zoom + 1); map.last = 0; });
        button(g, px + 8 + bw, y, bw, 14, "Zoom +", 0xFF3A3A3C, () -> { zoom = Math.max(0, zoom - 1); map.last = 0; });
        button(g, px + 10 + bw * 2, y, bw, 14, "Pins", BLUE, () -> go(P.PINS));
        if (Phone.anySharing()) button(g, px + 6, y + 18, pw - 12, 14, "STOP sharing my location", RED, Phone::stopAllSharing);
    }
    private void marker(GuiGraphicsExtractor g, int mx0, int my0, int size, double dx, double dz, int color, String label) {
        int x = mx0 + size / 2 + (int) (dx * 2), y = my0 + size / 2 + (int) (dz * 2);
        x = Math.max(mx0 + 2, Math.min(mx0 + size - 6, x)); y = Math.max(my0 + 2, Math.min(my0 + size - 6, y));
        Draw.fill(g, x - 2, y - 2, 5, 5, 0xFF000000); Draw.fill(g, x - 1, y - 1, 3, 3, color);
        Draw.text(g, font, label, Math.min(x + 4, mx0 + size - font.width(label)), y - 4, WHITE);
    }

    // ---------- pins ----------
    private void pins(GuiGraphicsExtractor g) {
        header(g, "Pins", P.MAPS);
        if (!Phone.mapOn()) { go(P.MAPS); return; }
        Draw.text(g, font, "Type a name, tap Pin to save here", px + 8, top + 12, GRAY);
        List<Phone.Wp> list = Phone.waypoints(); int y = top + 24, shown = 0, rows = Math.max(1, (bottom - 22 - y) / 28);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - rows)));
        for (int i = scroll; i < list.size() && shown < rows; i++, shown++) {
            Phone.Wp w = list.get(i); int ry = y + shown * 28;
            Draw.text(g, font, font.plainSubstrByWidth(w.name, pw - 70), px + 8, ry + 2, WHITE);
            Draw.text(g, font, (int) w.x + " " + (int) w.y + " " + (int) w.z + (w.from != null ? " · " + w.from : ""), px + 8, ry + 13, GRAY);
            button(g, px + pw - 62, ry + 6, 34, 14, "Share", BLUE, () -> { pickWp = w; go(P.PICK); });
            button(g, px + pw - 24, ry + 6, 16, 14, "x", RED, () -> list.remove(w));
        }
    }
    private void pick(GuiGraphicsExtractor g) {
        header(g, "Share with…", P.PINS);
        int y = top + 14, shown = 0;
        for (var e : Phone.st.contacts.entrySet()) {
            if (shown >= rows()) break;
            UUID u = UUID.fromString(e.getKey()); int ry = y + shown++ * 28;
            Draw.head(g, font, u, e.getValue(), px + 8, ry + 2, 20); Draw.text(g, font, e.getValue(), px + 34, ry + 8, WHITE);
            tap(px + 4, ry, pw - 8, 26, () -> { Phone.shareWaypoint(pickWp, u); Phone.toast("Pin sent to " + e.getValue()); go(P.PINS); });
        }
    }

    // ---------- contacts ----------
    private void contacts(GuiGraphicsExtractor g) {
        header(g, "Contacts", P.HOME);
        Draw.text(g, font, "Add by name (both must add each other)", px + 8, top + 12, GRAY);
        int y = top + 24, shown = 0, rows = Math.max(1, (bottom - 22 - y) / 28);
        List<Map.Entry<String, String>> list = new ArrayList<>(Phone.st.contacts.entrySet());
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - rows)));
        for (int i = scroll; i < list.size() && shown < rows; i++, shown++) {
            UUID u = UUID.fromString(list.get(i).getKey()); String n = list.get(i).getValue(); int ry = y + shown * 28;
            Draw.head(g, font, u, n, px + 6, ry + 2, 20);
            Draw.text(g, font, n, px + 30, ry + 2, WHITE);
            boolean sh = Phone.isSharing(u);
            Draw.text(g, font, Phone.mapOn() ? (sh ? "sharing location" : "not sharing") : "maps off here", px + 30, ry + 13, sh ? GREEN : GRAY);
            if (Phone.mapOn()) button(g, px + pw - 58, ry + 6, 30, 14, sh ? "Stop" : "Share", sh ? RED : 0xFF3A3A3C, () -> Phone.toggleShare(u));
            button(g, px + pw - 24, ry + 6, 16, 14, "x", RED, () -> Phone.removeContact(u));
        }
    }

    // ---------- settings ----------
    private void settings(GuiGraphicsExtractor g) {
        header(g, "Settings", P.HOME);
        int y = top + 14;
        Draw.text(g, font, "Relay address", px + 8, y, GRAY); y += 12;
        Draw.text(g, font, "Status: " + Phone.relay.status, px + 8, y, Phone.relay.authed ? GREEN : RED); y += 14;
        toggle(g, y, "Do Not Disturb", Phone.st.dnd, () -> { Phone.st.dnd = !Phone.st.dnd; Phone.save(); }); y += 22;
        toggle(g, y, "Maps on this server", Phone.mapOn(), () -> Phone.setMap(!Phone.mapOn())); y += 22;
        Draw.text(g, font, font.plainSubstrByWidth("Server: " + Phone.serverKey(), pw - 16), px + 8, y, GRAY); y += 14;
        Draw.text(g, font, "Simple Voice Chat: " + (Phone.svcInstalled() ? "installed" : "missing"), px + 8, y, Phone.svcInstalled() ? GREEN : 0xFFFFD60A);
        if (!Phone.svcInstalled()) button(g, px + pw - 42, y - 2, 34, 12, "Get", BLUE, () -> Util.getPlatform().openUri("https://modrinth.com/plugin/simple-voice-chat"));
        y += 12;
        Draw.text(g, font, "Server voice calls: " + (Phone.svcReady() ? "supported" : "relay only"), px + 8, y, GRAY);
    }
    private void toggle(GuiGraphicsExtractor g, int y, String label, boolean on, Runnable r) {
        Draw.text(g, font, label, px + 8, y + 4, WHITE);
        Draw.round(g, px + pw - 36, y, 28, 14, 7, on ? GREEN : 0xFF3A3A3C);
        Draw.round(g, px + pw - (on ? 21 : 35), y + 1, 12, 12, 6, WHITE);
        tap(px + 4, y - 2, pw - 8, 18, r);
    }

    // ---------- input ----------
    @Override public boolean mouseClicked(MouseButtonEvent ev, boolean dbl) {
        for (int i = hits.size() - 1; i >= 0; i--) { Hit h = hits.get(i); if (ev.x() >= h.x() && ev.x() < h.x() + h.w() && ev.y() >= h.y() && ev.y() < h.y() + h.h()) { h.r().run(); return true; } }
        return super.mouseClicked(ev, dbl);
    }
    @Override public boolean mouseScrolled(double x, double y, double sx, double sy) { scroll = Math.max(0, scroll - (int) Math.signum(sy)); return true; }
    @Override public boolean keyPressed(KeyEvent ev) {
        if (input.visible && input.isFocused()) {
            if (ev.key() == 257 || ev.key() == 335) { inputAction.run(); return true; } // Enter
            return super.keyPressed(ev);
        }
        if (ev.key() == 80) { onClose(); return true; } // P closes the phone
        return super.keyPressed(ev);
    }
    @Override public boolean isPauseScreen() { return false; }
}
