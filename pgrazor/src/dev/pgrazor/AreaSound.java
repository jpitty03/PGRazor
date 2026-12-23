package dev.pgrazor;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Area catch sound, made here rather than shipped as a file: a short suction, a little longer the more
 * Pokémon are scooped. Follows the game's Sound effects setting (silent when it is muted) and the media volume.
 */
final class AreaSound {
    private AreaSound() {}

    private static final int RATE = 44100, MAX_POPS = 8;
    private static final short[][] cache = new short[MAX_POPS + 1][];
    private static final ExecutorService player = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pgrazor-area-sound"); t.setDaemon(true); return t;
    });
    private static volatile long lastAt;

    /** pokemon: how many were scooped, the tapped one included; volume: the game's Sound effects level, 1..100. */
    static void play(int pokemon, int volume) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastAt < 120) return;  // two scoops in one breath sound like one
        lastAt = now;
        final int pops = Math.max(1, Math.min(MAX_POPS, pokemon));
        player.execute(() -> {
            try {
                short[] pcm;
                synchronized (cache) { pcm = cache[pops]; if (pcm == null) cache[pops] = pcm = render(pops); }
                AudioTrack track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
                track.write(pcm, 0, pcm.length);
                track.setVolume(volume / 100f);
                track.play();
                Thread.sleep(pcm.length * 1000L / RATE + 100);
                track.release();
            } catch (Throwable ignored) {}  // no sound is better than a crash
        });
    }

    static short[] render(int pops) {
        // More Pokémon, a slightly longer pull: 0.36 s for two, up to 0.57 s for eight or more.
        double length = 0.33 + 0.03 * Math.min(MAX_POPS, pops);
        float[] out = new float[(int) ((length + 0.03) * RATE)];
        suck(out, length);
        float peak = 0;
        for (float v : out) peak = Math.max(peak, Math.abs(v));
        short[] pcm = new short[out.length];
        // Peak at 20% of full scale: a quiet touch under the game's own sounds.
        float gain = peak > 0 ? 0.2f / peak : 0;
        for (int i = 0; i < out.length; i++) pcm[i] = (short) Math.round(out[i] * gain * 32767);
        return pcm;
    }

    /**
     * An inhale: air noise that swells and brightens while a faint tone is drawn upward, then is cut off in a few
     * milliseconds, as if the last Pokémon has gone in.
     */
    private static void suck(float[] out, double length) {
        java.util.Random noise = new java.util.Random(7);
        int n = (int) (length * RATE), cut = (int) (0.012 * RATE);
        double low = 0, band = 0, phase = 0;
        for (int i = 0; i < out.length; i++) {
            double t = Math.min(1, i / (double) n);
            double env = Math.pow(t, 1.6);                                   // builds toward the end
            if (i > n) env *= Math.max(0, 1 - (i - n) / (double) cut);       // the sudden stop
            double cutoff = 0.02 + 0.30 * t * t;                             // the air gets brighter
            low += cutoff * (noise.nextGaussian() - low);
            band += 0.5 * cutoff * (low - band);                             // a little body under the hiss
            phase += 2 * Math.PI * (180 + 1100 * t * t * t) / RATE;          // a faint tone drawn upward
            out[i] = (float) (env * (0.55 * low + 0.35 * band + 0.07 * Math.sin(phase)));
        }
    }
}
