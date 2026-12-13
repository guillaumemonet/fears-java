package fears.io;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Lire et écrire un fichier texte en UTF-8. {@code Files.readString} et {@code writeString}
 * manquent à Android : ceci les remplace, sur PC comme sur le téléphone.
 */
public final class TextFiles {

    private TextFiles() {
    }

    public static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    public static void write(Path file, CharSequence text) throws IOException {
        Files.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
    }
}
