package com.phonemod;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;

/** All phone logic: saved settings, relay packet handling, calls, messages, location sharing. */
public final class Phone {
    private Phone() {}

    // ---------- saved data ----------
    public static class Wp { public String name, dim, from; public double x, y, z; }
    public static class State {
        public String relay = "127.0.0.1:25599";
        public boolean dnd;
        public Map<String, String> contacts = new LinkedHashMap<>();       // uuid -> name
        public Set<String> mapServers = new HashSet<>();                    // server keys where the map is ON
        public Map<String, List<Wp>> waypoints = new HashMap<>();           // per server key
        public Map<String, Set<String>> sharing = new HashMap<>();          // server key -> uuids I share my position with
    }
    public static State st = new State();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("phonemod.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static void load() {
        try { if (Files.exists(FILE)) { State s = GSON.fromJson(Files.readString(FILE), State.class); if (s != null) st = s; } }
        catch (Exception e) { System.err.println("[phonemod] could not read config: " + e); }
    }
    public static void save() { try { Files.writeString(FILE, GSON.toJson(st)); } catch (IOException ignored) {} }

    // ---------- runtime data ----------
    public static final RelayClient relay = new RelayClient();
    public static final CallAudio audio = new CallAudio();
    public record Line(boolean mine, String text, long t) {}
    public record Presence(String server, boolean svc) {}
    public record Pos(double x, double y, double z, String dim, long t) {}
    public static final Map<UUID, List<Line>> chats = new ConcurrentHashMap<>();
    public static final Map<UUID, Presence> presence = new ConcurrentHashMap<>();
    public static final Map<UUID, Pos> friendPos = new ConcurrentHashMap<>();
    public static volatile Call call;
    public static class Call {
        public final UUID peer; public final boolean incoming; public volatile boolean active; public volatile String mode = "";
        public final long created = System.currentTimeMillis(); public volatile long startMs;
        Call(UUID p, boolean in) { peer = p; incoming = in; }
    }
    private static String lastKey = ""; private static boolean lastSvc; private static int ticks;

    // ---------- helpers ----------
    public static String serverKey(Minecraft mc) {
        ServerData sd = mc.getCurrentServer();
        if (sd != null) return sd.ip.toLowerCase(Locale.ROOT);
        return mc.level != null ? "singleplayer" : "";
    }
    public static String serverKey() { return serverKey(Minecraft.getInstance()); }
    public static String dimId(Minecraft mc) { return mc.level.dimension().location().toString(); } // may be .identifier() in 26.x
    public static boolean svcInstalled() { return FabricLoader.getInstance().isModLoaded("voicechat"); }
    public static boolean svcReady() {
        try { return svcInstalled() && ClientPlayNetworking.canSend(SvcCallPayload.TYPE); } catch (Throwable t) { return false; }
    }
    public static String nameOf(UUID u) { String n = st.contacts.get(u.toString()); return n == null ? "Unknown" : n; }
    public static boolean online(UUID u) { Presence p = presence.get(u); return p != null && !p.server.equals("~offline"); }
    public static boolean sameServer(UUID u) {
        Presence p = presence.get(u); String k = serverKey();
        return p != null && !k.isEmpty() && p.server.equals(k);
    }
    public static void toast(String s) { Minecraft mc = Minecraft.getInstance(); mc.execute(() -> mc.gui.setOverlayMessage(Component.literal(s), false)); }

    // ---------- lifecycle ----------
    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        relay.ensureStarted();
        String key = serverKey(mc); boolean svc = svcReady();
        if (!key.equals(lastKey) || svc != lastSvc) { lastKey = key; lastSvc = svc; onContextChanged(); }
        if (++ticks % 20 == 0 && relay.authed && st.mapServers.contains(key) && !shareSet(key).isEmpty()) {
            double x = mc.player.getX(), y = mc.player.getY(), z = mc.player.getZ(); String dim = dimId(mc);
            relay.send(RelayClient.POS, d -> { d.writeDouble(x); d.writeDouble(y); d.writeDouble(z); d.writeUTF(dim); });
        }
        Call c = call;
        if (c != null && !c.active && System.currentTimeMillis() - c.created > 30000) { // ring timeout
            relay.send(RelayClient.CALL_END, d -> RelayClient.putUuid(d, c.peer)); teardown();
        }
    }
    private static Set<String> shareSet(String key) { return st.sharing.computeIfAbsent(key, k -> new HashSet<>()); }

    private static void sendPresence() {
        String k = lastKey; boolean s = lastSvc;
        relay.send(RelayClient.PRESENCE, d -> { d.writeUTF(k); d.writeBoolean(s); });
    }
    private static void resendShares() {
        for (Set<String> set : st.sharing.values()) for (String u : set) relay.send(RelayClient.SHARE_SET, d -> { RelayClient.putUuid(d, UUID.fromString(u)); d.writeUTF(""); d.writeBoolean(false); });
        if (!st.mapServers.contains(lastKey)) return;
        for (String u : shareSet(lastKey)) relay.send(RelayClient.SHARE_SET, d -> { RelayClient.putUuid(d, UUID.fromString(u)); d.writeUTF(lastKey); d.writeBoolean(true); });
    }
    private static void onContextChanged() { friendPos.clear(); if (relay.authed) { sendPresence(); resendShares(); } }
    public static void sendContacts() {
        relay.send(RelayClient.CONTACTS, d -> { d.writeInt(st.contacts.size()); for (String u : st.contacts.keySet()) RelayClient.putUuid(d, UUID.fromString(u)); });
    }
    public static void onRelayReady() { sendContacts(); sendPresence(); resendShares(); }
    public static void onRelayLost() { presence.clear(); friendPos.clear(); if (call != null) teardown(); }

    // ---------- incoming packets (relay thread) ----------
    public static void onPacket(int type, DataInputStream in) throws IOException {
        switch (type) {
            case RelayClient.PRESENCE -> { UUID u = RelayClient.getUuid(in); String s = in.readUTF(); boolean v = in.readBoolean(); presence.put(u, new Presence(s, v)); if (s.equals("~offline")) friendPos.remove(u); }
            case RelayClient.LOOKUP -> {
                String q = in.readUTF();
                if (in.readBoolean()) { UUID u = RelayClient.getUuid(in); String n = in.readUTF(); addContact(u, n); toast("Added " + n + ". They must add you back to call or message."); }
                else toast(q + " is not online on the relay right now");
            }
            case RelayClient.MSG -> { UUID f = RelayClient.getUuid(in); String t = in.readUTF(); chats.computeIfAbsent(f, k -> new CopyOnWriteArrayList<>()).add(new Line(false, t, System.currentTimeMillis())); toast("✉ " + nameOf(f) + ": " + t); }
            case RelayClient.CALL_INVITE -> onInvite(RelayClient.getUuid(in));
            case RelayClient.CALL_ACCEPT -> { UUID f = RelayClient.getUuid(in); String m = in.readUTF(); Call c = call; if (c != null && c.peer.equals(f) && !c.active) begin(c, m); }
            case RelayClient.CALL_END -> { UUID f = RelayClient.getUuid(in); Call c = call; if (c != null && c.peer.equals(f)) { teardown(); toast("Call ended"); } }
            case RelayClient.AUDIO -> { UUID f = RelayClient.getUuid(in); Call c = call; if (c != null && c.active && c.peer.equals(f) && c.mode.equals("RELAY")) audio.play(in.readAllBytes()); }
            case RelayClient.POS -> { UUID f = RelayClient.getUuid(in); friendPos.put(f, new Pos(in.readDouble(), in.readDouble(), in.readDouble(), in.readUTF(), System.currentTimeMillis())); }
            case RelayClient.WAYPOINT -> {
                UUID f = RelayClient.getUuid(in); Wp w = new Wp(); w.name = in.readUTF(); w.x = in.readDouble(); w.y = in.readDouble(); w.z = in.readDouble(); w.dim = in.readUTF();
                String key = in.readUTF(); w.from = nameOf(f);
                st.waypoints.computeIfAbsent(key, k -> new ArrayList<>()).add(w); save(); toast("📍 " + w.from + " shared a pin: " + w.name);
            }
            default -> {}
        }
    }

    // ---------- contacts, messages, pins ----------
    public static void addContact(UUID u, String name) { st.contacts.put(u.toString(), name); save(); sendContacts(); }
    public static void removeContact(UUID u) { st.contacts.remove(u.toString()); st.sharing.values().forEach(s -> s.remove(u.toString())); save(); sendContacts(); relay.send(RelayClient.SHARE_SET, d -> { RelayClient.putUuid(d, u); d.writeUTF(""); d.writeBoolean(false); }); }
    public static void lookup(String name) { relay.send(RelayClient.LOOKUP, d -> d.writeUTF(name)); }
    public static void sendMsg(UUID to, String text) {
        if (text.isBlank()) return;
        chats.computeIfAbsent(to, k -> new CopyOnWriteArrayList<>()).add(new Line(true, text, System.currentTimeMillis()));
        relay.send(RelayClient.MSG, d -> { RelayClient.putUuid(d, to); d.writeUTF(text); });
    }
    public static void addWaypoint(String name) {
        Minecraft mc = Minecraft.getInstance(); if (mc.player == null || name.isBlank()) return;
        Wp w = new Wp(); w.name = name; w.x = mc.player.getX(); w.y = mc.player.getY(); w.z = mc.player.getZ(); w.dim = dimId(mc);
        st.waypoints.computeIfAbsent(serverKey(mc), k -> new ArrayList<>()).add(w); save();
    }
    public static List<Wp> waypoints() { return st.waypoints.computeIfAbsent(serverKey(), k -> new ArrayList<>()); }
    public static void shareWaypoint(Wp w, UUID to) {
        String key = serverKey();
        relay.send(RelayClient.WAYPOINT, d -> { RelayClient.putUuid(d, to); d.writeUTF(w.name); d.writeDouble(w.x); d.writeDouble(w.y); d.writeDouble(w.z); d.writeUTF(w.dim); d.writeUTF(key); });
    }

    // ---------- map & location sharing ----------
    public static boolean mapOn() { return st.mapServers.contains(serverKey()); }
    public static void setMap(boolean on) {
        String k = serverKey();
        if (on) st.mapServers.add(k); else { stopAllSharing(); st.mapServers.remove(k); }
        save(); resendShares();
    }
    public static boolean isSharing(UUID u) { return shareSet(serverKey()).contains(u.toString()); }
    public static boolean anySharing() { return st.sharing.values().stream().anyMatch(s -> !s.isEmpty()); }
    public static void toggleShare(UUID u) {
        String k = serverKey(); if (!st.mapServers.contains(k)) return;
        boolean on = shareSet(k).add(u.toString());
        if (!on) shareSet(k).remove(u.toString());
        final boolean fon = on;
        relay.send(RelayClient.SHARE_SET, d -> { RelayClient.putUuid(d, u); d.writeUTF(k); d.writeBoolean(fon); });
        if (!on) friendPos.remove(u);
        save();
    }
    /** The big red button: stops sharing with everyone, on every server. */
    public static void stopAllSharing() {
        for (Set<String> set : st.sharing.values()) for (String u : set) relay.send(RelayClient.SHARE_SET, d -> { RelayClient.putUuid(d, UUID.fromString(u)); d.writeUTF(""); d.writeBoolean(false); });
        st.sharing.clear(); friendPos.clear(); save();
    }

    // ---------- calls ----------
    public static void startCall(UUID peer) {
        if (call != null || !relay.authed) return;
        call = new Call(peer, false);
        relay.send(RelayClient.CALL_INVITE, d -> RelayClient.putUuid(d, peer));
    }
    private static void onInvite(UUID from) {
        if (st.dnd || call != null) { relay.send(RelayClient.CALL_END, d -> RelayClient.putUuid(d, from)); return; }
        call = new Call(from, true);
        toast("📞 " + nameOf(from) + " is calling - press P");
    }
    public static void accept() {
        Call c = call; if (c == null || !c.incoming || c.active) return;
        Presence p = presence.get(c.peer);
        // Same server + both have the mod and Simple Voice Chat on the server -> private SVC call. Otherwise relay audio.
        String mode = (sameServer(c.peer) && svcReady() && p != null && p.svc) ? "SVC" : "RELAY";
        relay.send(RelayClient.CALL_ACCEPT, d -> { RelayClient.putUuid(d, c.peer); d.writeUTF(mode); });
        begin(c, mode);
    }
    private static void begin(Call c, String mode) {
        c.mode = mode; c.startMs = System.currentTimeMillis(); c.active = true;
        if (mode.equals("SVC")) ClientPlayNetworking.send(new SvcCallPayload(c.peer, true));
        else audio.start(frame -> relay.send(RelayClient.AUDIO, d -> { RelayClient.putUuid(d, c.peer); d.write(frame); }));
    }
    public static void hangUp() { Call c = call; if (c == null) return; relay.send(RelayClient.CALL_END, d -> RelayClient.putUuid(d, c.peer)); teardown(); }
    private static void teardown() {
        Call c = call; call = null;
        if (c != null && c.active && c.mode.equals("SVC")) { try { ClientPlayNetworking.send(new SvcCallPayload(c.peer, false)); } catch (Throwable ignored) {} }
        audio.stop();
    }
}
