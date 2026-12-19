package fears.game;

import fr.eloane.kit.display.Gl;

import fears.image.Picture;
import fears.image.Png;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

/** Images lues dans les PNG extraits, et leurs textures OpenGL aux texels nets comme sur Amiga. */
final class Textures {

    /** Une image 0xAARRGGBB, ligne par ligne depuis le haut. */
    record Image(int width, int height, int[] argb) {
    }

    private Textures() {
    }

    /** Les pixels d'un PNG en 0xAARRGGBB, ligne par ligne depuis le haut. */
    static int[] argb(Path file) throws IOException {
        return Png.read(file).argb();
    }

    static Image image(Path file) throws IOException {
        Picture p = Png.read(file);
        return new Image(p.width(), p.height(), p.argb());
    }

    /** La couleur la plus fréquente d'une image (0xRRGGBB), comme le moteur la calcule (0x14DC8). */
    static int dominantColor(Path file) throws IOException {
        int[] pixels = argb(file);
        java.util.Map<Integer, Integer> counts = new java.util.HashMap<>();
        int best = 0;
        int bestCount = -1;
        for (int c : pixels) {
            int rgb = c & 0xFFFFFF;
            int n = counts.merge(rgb, 1, Integer::sum);
            if (n > bestCount) {
                bestCount = n;
                best = rgb;
            }
        }
        return best;
    }

    /** Une image 1×1 d'une couleur unie. */
    static Image solid(int rgb) {
        return new Image(1, 1, new int[] {0xFF000000 | rgb});
    }

    /** Les index de couleur d'un PNG indexé, ligne par ligne depuis le haut. */
    static int[] indices(Path file) throws IOException {
        Picture source = Png.read(file);
        if (!source.isIndexed()) {
            throw new IOException("image indexée attendue : " + file);
        }
        return source.indices();
    }

    /**
     * Crée la texture d'une image. OpenGL compte les lignes de bas en haut : la ligne 0 de
     * l'image se retrouve en v = 1 (les coordonnées de {@link fears.engine.LevelMesh} le supposent).
     */
    static int upload(Gl gl, Image image, boolean repeat) {
        int texture = gl.glGenTexture();
        gl.glBindTexture(Gl.GL_TEXTURE_2D, texture);
        gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_NEAREST);
        gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_NEAREST);
        int wrap = repeat ? Gl.GL_REPEAT : Gl.GL_CLAMP_TO_EDGE;
        gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_S, wrap);
        gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_T, wrap);
        gl.glTexImage2D(Gl.GL_TEXTURE_2D, 0, Gl.GL_RGBA, image.width(), image.height(), 0, Gl.GL_RGBA,
                Gl.GL_UNSIGNED_BYTE, rgba(image.argb(), image.width(), image.height(), null));
        return texture;
    }

    /** Remplace les pixels d'une texture de même taille. */
    static ByteBuffer update(Gl gl, int texture, int[] argb, int width, int height, ByteBuffer reuse) {
        ByteBuffer pixels = rgba(argb, width, height, reuse);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, texture);
        gl.glTexSubImage2D(Gl.GL_TEXTURE_2D, 0, 0, 0, width, height, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE, pixels);
        return pixels;
    }

    /** 0xAARRGGBB depuis le haut → octets R, G, B, A depuis le bas. */
    private static ByteBuffer rgba(int[] argb, int width, int height, ByteBuffer reuse) {
        ByteBuffer pixels = reuse != null && reuse.capacity() >= width * height * 4 ? reuse
                : ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder());
        pixels.clear();
        for (int y = height - 1; y >= 0; y--) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                int c = argb[row + x];
                pixels.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
            }
        }
        pixels.flip();
        return pixels;
    }
}
