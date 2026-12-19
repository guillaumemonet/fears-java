package fears.game;

import fears.audio.Mixer;
import fears.audio.ModModule;
import fears.audio.ModPlayer;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * La musique : un module rendu une fois en entier, hors du fil du jeu, puis rejoué en boucle
 * par le mélangeur.
 */
final class MusicPlayer {

    private static final int MAX_SECONDS = 600;

    private final Mixer mixer;
    private volatile Mixer.Voice voice;
    private volatile boolean wanted;
    private volatile float volume = 1f;

    MusicPlayer(Mixer mixer) {
        this.mixer = mixer;
    }

    /** Lance le rendu du module en arrière-plan ; il jouera dès qu'il sera prêt. */
    void load(Path module) {
        Thread worker = new Thread(() -> {
            try {
                long started = System.nanoTime();
                ModModule mod = ModModule.read(Files.readAllBytes(module));
                short[] pcm = ModPlayer.render(mod, Mixer.RATE, MAX_SECONDS);
                System.out.printf("Musique \"%s\" : %.0f s, rendue en %.1f s%n", mod.title(),
                        pcm.length / 2.0 / Mixer.RATE, (System.nanoTime() - started) / 1e9);
                voice = mixer.music(pcm).loop(true).volume(volume);
                refresh();
            } catch (Exception e) {
                System.err.println("AVERTISSEMENT : musique illisible (" + module + ") : " + e.getMessage());
            }
        }, "rendu-musique");
        worker.setDaemon(true);
        worker.start();
    }

    void play() {
        wanted = true;
        refresh();
    }

    void stop() {
        wanted = false;
        mixer.stop(voice);
    }

    void setVolume(float value) {
        volume = value;
        Mixer.Voice v = voice;
        if (v != null) {
            v.volume(value);
        }
    }

    private synchronized void refresh() {
        if (wanted) {
            mixer.resume(voice);
        }
    }
}
