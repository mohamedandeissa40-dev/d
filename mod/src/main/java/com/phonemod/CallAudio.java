package com.phonemod;

import java.util.function.Consumer;
import javax.sound.sampled.*;

/** Mic capture + speaker playback for relay calls. 16 kHz mono 16-bit PCM, 20 ms frames (no codec yet). */
public class CallAudio {
    static final AudioFormat FMT = new AudioFormat(16000, 16, 1, true, false);
    static final int FRAME = 640;
    private TargetDataLine mic;
    private SourceDataLine spk;
    private volatile boolean run;
    public volatile boolean muted;
    private volatile long peerLoudAt;

    public synchronized void start(Consumer<byte[]> onFrame) {
        stop();
        try {
            mic = AudioSystem.getTargetDataLine(FMT); mic.open(FMT, FRAME * 8); mic.start();
            spk = AudioSystem.getSourceDataLine(FMT); spk.open(FMT, FRAME * 16); spk.start();
        } catch (Exception e) { System.err.println("[phonemod] audio device error: " + e); stop(); return; }
        run = true;
        Thread t = new Thread(() -> {
            byte[] buf = new byte[FRAME];
            while (run) {
                int n = mic.read(buf, 0, FRAME);
                if (n == FRAME && !muted) onFrame.accept(buf.clone());
            }
        }, "phonemod-mic");
        t.setDaemon(true); t.start();
    }

    public void play(byte[] pcm) {
        SourceDataLine s = spk;
        if (s == null || pcm.length == 0) return;
        if (rms(pcm) > 600) peerLoudAt = System.currentTimeMillis();
        if (s.available() >= pcm.length) s.write(pcm, 0, pcm.length); // drop frames rather than build up latency
    }

    public boolean peerTalking() { return System.currentTimeMillis() - peerLoudAt < 250; }

    public synchronized void stop() {
        run = false;
        if (mic != null) { mic.stop(); mic.close(); mic = null; }
        if (spk != null) { spk.stop(); spk.close(); spk = null; }
    }

    static double rms(byte[] b) {
        double sum = 0; int n = b.length / 2;
        for (int i = 0; i < n; i++) { short v = (short) ((b[2 * i + 1] << 8) | (b[2 * i] & 0xFF)); sum += v * (double) v; }
        return n == 0 ? 0 : Math.sqrt(sum / n);
    }
}
