package fears.android;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import fears.audio.SoundOut;

/** Le son du téléphone : un {@link AudioTrack} où écrit le mélangeur, et qui cadence son mélange. */
final class TrackOut implements SoundOut {

    private AudioTrack track;
    private volatile boolean paused;

    @Override
    public synchronized boolean open(int sampleRate, int bufferBytes) {
        int min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            return false;
        }
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Math.max(min, bufferBytes))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        if (!paused) {
            track.play();
        }
        return true;
    }

    @Override
    public void write(byte[] data, int length) {
        AudioTrack t = track;
        if (t != null) {
            // bloque tant que le tampon est plein, et tant que la piste est en pause
            t.write(data, 0, length, AudioTrack.WRITE_BLOCKING);
        }
    }

    /** Coupe le son quand le jeu n'est plus à l'écran ; le mélangeur attend pendant ce temps. */
    synchronized void pause(boolean pause) {
        paused = pause;
        if (track != null) {
            if (pause) {
                track.pause();
            } else {
                track.play();
            }
        }
    }

    @Override
    public synchronized void close() {
        if (track != null) {
            track.pause();
            track.flush();
            track.release();
            track = null;
        }
    }
}
