package fears.audio;

/** La sortie son de la plateforme : Java Sound sur PC, AudioTrack sur Android. */
public interface SoundOut {

    /** 16 bits stéréo petit-boutiste ; faux si aucune sortie n'est disponible. */
    boolean open(int sampleRate, int bufferBytes);

    /** Écrit les octets ; bloque tant que la sortie est pleine (c'est ce qui cadence le mélange). */
    void write(byte[] data, int length);

    void close();

    /** Pas de son. */
    SoundOut NONE = new SoundOut() {
        @Override
        public boolean open(int sampleRate, int bufferBytes) {
            return false;
        }

        @Override
        public void write(byte[] data, int length) {
        }

        @Override
        public void close() {
        }
    };
}
