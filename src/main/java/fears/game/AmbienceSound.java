package fears.game;

import fears.audio.Mixer;
import fears.engine.Ambience;

/**
 * Les ambiances des murs sur les voies 2 et 3 : chaque échantillon tourne en boucle, préparé à
 * la période de sa première entrée ; à chaque VBL, la hauteur suit le rapport des périodes et
 * le volume suit l'enveloppe.
 */
final class AmbienceSound {

    private final Ambience ambience;
    private final Mixer mixer;
    private final Mixer.Voice[] voices = new Mixer.Voice[2];

    AmbienceSound(Ambience ambience, Mixer mixer) {
        this.ambience = ambience;
        this.mixer = mixer;
        for (int i = 0; i < 2; i++) {
            Ambience.Channel channel = ambience.channel(i);
            if (channel.pcm().length == 0) {
                continue;
            }
            voices[i] = mixer.sample(channel.pcm(), EngineSounds.PAULA_CLOCK / channel.basePeriod()).loop(true);
        }
    }

    void start() {
        update();
        for (Mixer.Voice voice : voices) {
            mixer.resume(voice);
        }
    }

    void stop() {
        for (Mixer.Voice voice : voices) {
            mixer.stop(voice);
        }
    }

    /** Une VBL : enveloppes, puis volume et hauteur des deux voies. */
    void tick() {
        ambience.tick();
        update();
    }

    private void update() {
        for (int i = 0; i < 2; i++) {
            Mixer.Voice voice = voices[i];
            if (voice == null) {
                continue;
            }
            Ambience.Channel channel = ambience.channel(i);
            double period = Math.max(1, channel.period());
            voice.pitch(Math.max(0.5, Math.min(2.0, channel.basePeriod() / period)));
            voice.volume((float) (Math.max(0, Math.min(64, channel.volume())) / 64.0));
        }
    }
}
