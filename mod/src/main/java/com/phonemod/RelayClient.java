package com.phonemod;

import java.io.*;
import java.net.Socket;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

/** TCP connection to the relay. Same wire format as Relay.java. */
public class RelayClient {
    public static final int AUTH = 1, CONTACTS = 2, LOOKUP = 3, MSG = 4, CALL_INVITE = 5, CALL_ACCEPT = 6,
            CALL_END = 7, AUDIO = 8, PRESENCE = 9, SHARE_SET = 10, POS = 11, WAYPOINT = 12;
    public static final int CHALLENGE = 0, AUTH_OK = 100, AUTH_FAIL = 101;
    public interface W { void write(DataOutputStream o) throws IOException; }

    public volatile boolean authed;
    public volatile String status = "Not connected";
    private volatile Socket socket;
    private DataOutputStream out;
    private volatile boolean started;
    private volatile String host;

    public void ensureStarted() {
        if (started) return;
        started = true;
        Thread t = new Thread(this::loop, "phonemod-relay");
        t.setDaemon(true);
        t.start();
    }

    /** Called when the relay address changes. */
    public void reconnect() {
        Socket s = socket;
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    public void send(int type, W w) {
        DataOutputStream o = out;
        if (o == null || !authed && type != AUTH) return;
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            w.write(new DataOutputStream(b));
            synchronized (this) {
                o.writeInt(b.size() + 1);
                o.writeByte(type);
                o.write(b.toByteArray());
                o.flush();
            }
        } catch (IOException e) { reconnect(); }
    }

    static void putUuid(DataOutputStream d, UUID u) throws IOException { d.writeLong(u.getMostSignificantBits()); d.writeLong(u.getLeastSignificantBits()); }
    static UUID getUuid(DataInputStream d) throws IOException { return new UUID(d.readLong(), d.readLong()); }

    /** Proves to the relay (via Mojang) that we own this account, without ever sending our token. */
    private static void mojangJoin(String challenge) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        User u = mc.getUser();
        // NOTE: session service accessor changes between versions (mc.getMinecraftSessionService() in 1.21, mc.services().sessionService() in newer). Fix here if needed.
        mc.services().sessionService().joinServer(u.getProfileId(), u.getAccessToken(), challenge);
    }

    private void loop() {
        int backoff = 2000;
        while (true) {
            authed = false;
            try {
                String addr = Phone.st.relay.trim();
                String h = addr; int port = 25599;
                int i = addr.lastIndexOf(':');
                if (i > 0) { h = addr.substring(0, i); port = Integer.parseInt(addr.substring(i + 1)); }
                host = addr;
                status = "Connecting…";
                try (Socket s = new Socket(h, port)) {
                    s.setTcpNoDelay(true);
                    socket = s;
                    DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                    out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
                    in.readInt(); in.readByte();
                    String challenge = in.readUTF();
                    mojangJoin(challenge);
                    String name = Minecraft.getInstance().getUser().getName();
                    send(AUTH, d -> d.writeUTF(name));
                    in.readInt();
                    int t = in.readByte();
                    if (t != AUTH_OK) { status = "Login refused by relay"; throw new IOException("auth"); }
                    getUuid(in); in.readUTF();
                    authed = true; status = "Connected"; backoff = 2000;
                    Phone.onRelayReady();
                    while (true) {
                        int len = in.readInt();
                        int type = in.readByte();
                        byte[] body = new byte[len - 1];
                        in.readFully(body);
                        Phone.onPacket(type, new DataInputStream(new ByteArrayInputStream(body)));
                    }
                }
            } catch (Exception e) {
                if (!"Login refused by relay".equals(status)) status = "Relay offline - retrying";
            }
            authed = false; out = null;
            Phone.onRelayLost();
            try { Thread.sleep(backoff); } catch (InterruptedException ignored) {}
            backoff = Math.min(backoff * 2, 30000);
        }
    }
}
