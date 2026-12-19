package fears.game;

import fears.audio.Mixer;
import fears.engine.Doors;
import fears.engine.EngineData;

import java.util.HashMap;
import java.util.Map;

/**
 * Les bruitages du moteur, lus dans sa table ({@code L01f8a0}) : échantillon 8 bits signé,
 * joué à la fréquence que donne sa période Paula, au volume indiqué (0 à 64).
 *
 * <p>Les portes (MOTEUR.md « monde » §4.4) : entrée {@code $54} pour un n° pair ou la sortie,
 * {@code $60} pour un n° impair, coupée quand la porte s'arrête.
 */
final class EngineSounds implements Doors.Listener, fears.engine.Aliens.Listener {

    static final double PAULA_CLOCK = 3_546_895.0;
    static final int DOOR_EVEN = 0x54;
    static final int DOOR_ODD = 0x60;

    private final EngineData data;
    private final Mixer mixer;
    private final Map<Integer, Mixer.Voice> voices = new HashMap<>();
    private Mixer.Voice door;
    /** Voie 1 (aliens) : un seul son à la fois, coupé au bout de sa durée. */
    private final Map<String, Mixer.Voice> alienVoices = new HashMap<>();
    private Mixer.Voice alienVoice;
    private int alienRemaining;

    EngineSounds(EngineData data, Mixer mixer) {
        this.data = data;
        this.mixer = mixer;
    }

    /** Joue le son désigné par son décalage dans la table ; renvoie sa voix, ou null. */
    Mixer.Voice play(int offset) {
        Mixer.Voice voice = voices.computeIfAbsent(offset, this::create);
        mixer.play(voice);
        return voice;
    }

    private Mixer.Voice create(int offset) {
        EngineData.Sound sound = data.sound(offset);
        if (sound == null || sound.pcm().length == 0 || sound.period() == 0) {
            return null;
        }
        return mixer.sample(sound.pcm(), PAULA_CLOCK / sound.period()).volume(Math.min(64, sound.volume()) / 64f);
    }

    @Override
    public void doorStarted(int number) {
        doorStopped();
        door = play(number % 2 == 0 ? DOOR_EVEN : DOOR_ODD);
    }

    @Override
    public void doorStopped() {
        if (door != null) {
            mixer.stop(door);
            door = null;
        }
    }

    @Override
    public void alienSound(int offset, int period, int duration, int volume) {
        if (period <= 0) {
            return;
        }
        String key = offset + "/" + period;
        Mixer.Voice voice = alienVoices.computeIfAbsent(key, k -> {
            byte[] sample = data.alienSample(offset);
            return sample.length == 0 ? null : mixer.sample(sample, PAULA_CLOCK / period);
        });
        if (alienVoice != null) {
            mixer.stop(alienVoice);
        }
        alienVoice = voice;
        if (voice != null) {
            // Un son plus court que sa durée boucle : Paula relit l'échantillon.
            voice.loop(voice.seconds() * 50 < duration).volume(Math.min(64, volume) / 64f);
            mixer.play(voice);
            alienRemaining = duration;
        }
    }

    @Override
    public void sound(int offset) {
        play(offset);
    }

    /** Une VBL : la voie 1 se tait au bout de la durée demandée. */
    void tick() {
        if (alienVoice != null && --alienRemaining <= 0) {
            mixer.stop(alienVoice);
            alienVoice = null;
        }
    }

    void stopAll() {
        if (alienVoice != null) {
            mixer.stop(alienVoice);
            alienVoice = null;
        }
        voices.values().forEach(mixer::stop);
        door = null;
    }
}
