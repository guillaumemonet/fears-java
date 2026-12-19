package fears.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/** La carte son de l'ordinateur, par Java Sound. */
public final class JavaSoundOut implements SoundOut {

    private SourceDataLine line;

    @Override
    public boolean open(int sampleRate, int bufferBytes) {
        AudioFormat format = new AudioFormat(sampleRate, 16, 2, true, false);
        try {
            line = AudioSystem.getSourceDataLine(format);
            line.open(format, bufferBytes);
            line.start();
            return true;
        } catch (LineUnavailableException | IllegalArgumentException e) {
            System.err.println("AVERTISSEMENT : pas de sortie son (" + e.getMessage() + ")");
            line = null;
            return false;
        }
    }

    @Override
    public void write(byte[] data, int length) {
        line.write(data, 0, length);
    }

    @Override
    public void close() {
        if (line != null) {
            line.stop();
            line.close();
        }
    }
}
