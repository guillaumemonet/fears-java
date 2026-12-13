package fears.game;

import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;

import fears.image.Picture;
import fears.image.Png;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/** Textures lues dans les PNG extraits, aux texels nets comme sur Amiga. */
final class Textures {

    private Textures() {
    }

    /** Les pixels d'un PNG en 0xAARRGGBB, ligne par ligne depuis le haut. */
    static int[] argb(Path file) throws IOException {
        return Png.read(file).argb();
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

    /** Une texture 1×1 d'une couleur unie. */
    static Texture2D solid(int rgb) {
        ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        pixel.put((byte) (rgb >> 16)).put((byte) (rgb >> 8)).put((byte) rgb).put((byte) 0xFF).flip();
        Texture2D texture = new Texture2D(new Image(Image.Format.RGBA8, 1, 1, pixel, ColorSpace.sRGB));
        texture.setMagFilter(Texture.MagFilter.Nearest);
        texture.setMinFilter(Texture.MinFilter.NearestNoMipMaps);
        return texture;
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
     * Charge un PNG. OpenGL compte les lignes de bas en haut : la ligne 0 de l'image se
     * retrouve en v = 1.
     */
    static Texture2D load(Path file) throws IOException {
        Picture source = Png.read(file);
        int w = source.width();
        int h = source.height();
        ByteBuffer pixels = BufferUtils.createByteBuffer(w * h * 4);
        for (int y = h - 1; y >= 0; y--) {
            for (int x = 0; x < w; x++) {
                int argb = source.argb(x, y);
                pixels.put((byte) (argb >> 16)).put((byte) (argb >> 8)).put((byte) argb)
                        .put((byte) (argb >>> 24));
            }
        }
        pixels.flip();
        Texture2D texture = new Texture2D(new Image(Image.Format.RGBA8, w, h, pixels, ColorSpace.sRGB));
        texture.setMagFilter(Texture.MagFilter.Nearest);
        texture.setMinFilter(Texture.MinFilter.NearestNoMipMaps);
        texture.setWrap(Texture.WrapMode.Repeat);
        texture.setName(file.getFileName().toString());
        return texture;
    }
}
