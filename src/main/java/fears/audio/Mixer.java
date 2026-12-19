package fears.audio;

import java.util.ArrayList;
import java.util.List;

/**
 * Le mélangeur du jeu, sans dépendance : des voix (échantillons 8 bits signés de Paula, ou
 * musique déjà rendue en 16 bits stéréo) additionnées en 16 bits stéréo à {@link #RATE} Hz.
 * Un fil à part ({@link #start}) les envoie à la sortie de la plateforme ({@link SoundOut}),
 * dont l'écriture bloquante cadence le mélange.
 */
public final class Mixer {

    public static final int RATE = 44_100;
    /** Échantillons stéréo par écriture : 10 ms. */
    private static final int CHUNK = RATE / 100;

    /** Une voix : un son qui joue, avec sa hauteur, son volume et sa boucle. */
    public static final class Voice {
        private final byte[] mono;
        private final short[] stereo;
        private final double baseStep;
        private double position;
        private volatile double pitch = 1;
        private volatile float volume = 1;
        private volatile boolean loop;
        private volatile boolean playing;

        private Voice(byte[] mono, short[] stereo, double rate) {
            this.mono = mono;
            this.stereo = stereo;
            this.baseStep = rate / RATE;
        }

        /** Longueur du son, en secondes. */
        public double seconds() {
            int frames = mono != null ? mono.length : stereo.length / 2;
            return frames / (baseStep * RATE);
        }

        public Voice volume(float v) {
            volume = Math.max(0, v);
            return this;
        }

        public Voice pitch(double p) {
            pitch = p;
            return this;
        }

        public Voice loop(boolean on) {
            loop = on;
            return this;
        }

        public boolean playing() {
            return playing;
        }

        private int frames() {
            return mono != null ? mono.length : stereo.length / 2;
        }

        /** Ajoute {@code n} échantillons stéréo dans {@code acc} ; faux quand le son est fini. */
        private boolean mix(int[] acc, int n) {
            double step = baseStep * pitch;
            float v = volume;
            int frames = frames();
            for (int i = 0; i < n; i++) {
                int at = (int) position;
                if (at >= frames) {
                    if (!loop || frames == 0) {
                        return false;
                    }
                    position -= frames;
                    at = (int) position;
                }
                if (mono != null) {
                    int s = (int) (mono[at] * 256 * v);
                    acc[2 * i] += s;
                    acc[2 * i + 1] += s;
                } else {
                    acc[2 * i] += (int) (stereo[2 * at] * v);
                    acc[2 * i + 1] += (int) (stereo[2 * at + 1] * v);
                }
                position += step;
            }
            return true;
        }
    }

    private final List<Voice> voices = new ArrayList<>();
    private volatile boolean running;
    private Thread thread;

    /** Une voix pour un échantillon 8 bits signé, lu à {@code rate} Hz ; elle ne joue pas encore. */
    public Voice sample(byte[] signed, double rate) {
        return new Voice(signed, null, rate);
    }

    /** Une voix pour de la musique 16 bits stéréo entrelacée, à {@link #RATE} Hz. */
    public Voice music(short[] stereo) {
        return new Voice(null, stereo, RATE);
    }

    /** Joue la voix depuis son début. */
    public synchronized void play(Voice v) {
        if (v == null) {
            return;
        }
        v.position = 0;
        v.playing = true;
        if (!voices.contains(v)) {
            voices.add(v);
        }
    }

    /** Joue la voix si elle ne joue pas déjà (sans revenir au début). */
    public synchronized void resume(Voice v) {
        if (v != null && !v.playing) {
            play(v);
        }
    }

    public synchronized void stop(Voice v) {
        if (v != null) {
            v.playing = false;
            voices.remove(v);
        }
    }

    public synchronized void stopAll() {
        for (Voice v : voices) {
            v.playing = false;
        }
        voices.clear();
    }

    /** Mélange {@code n} échantillons stéréo dans {@code out} (16 bits, petit-boutiste). */
    public synchronized void mix(byte[] out, int n) {
        int[] acc = new int[n * 2];
        for (int i = voices.size() - 1; i >= 0; i--) {
            Voice v = voices.get(i);
            if (!v.mix(acc, n)) {
                v.playing = false;
                voices.remove(i);
            }
        }
        for (int i = 0; i < n * 2; i++) {
            int s = Math.max(-32768, Math.min(32767, acc[i]));
            out[2 * i] = (byte) s;
            out[2 * i + 1] = (byte) (s >> 8);
        }
    }

    /** Ouvre la sortie et lance le fil du son ; sans sortie, le jeu reste muet. */
    public void start(SoundOut out) {
        if (!out.open(RATE, CHUNK * 4 * 6)) {
            return;
        }
        running = true;
        thread = new Thread(() -> {
            byte[] buf = new byte[CHUNK * 4];
            try {
                while (running) {
                    mix(buf, CHUNK);
                    out.write(buf, buf.length);
                }
            } finally {
                out.close();
            }
        }, "fears-son");
        thread.setDaemon(true);
        thread.start();
    }

    public void close() {
        running = false;
        Thread t = thread;
        if (t != null) {
            try {
                t.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
