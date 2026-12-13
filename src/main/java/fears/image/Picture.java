package fears.image;

import java.util.Arrays;

/**
 * Image en mémoire, sans AWT (Android n'a ni AWT ni ImageIO).
 *
 * <p>Deux sortes d'images :
 * <ul>
 * <li>indexée : un octet d'index par pixel et une palette de couleurs 0xAARRGGBB (256 entrées au
 * plus) ; l'alpha de la palette porte la transparence (l'index 0 transparent des sprites) ;</li>
 * <li>en couleurs vraies : un entier 0xAARRGGBB par pixel, opaque ou avec alpha.</li>
 * </ul>
 * Les pixels sont rangés ligne par ligne depuis le haut, comme dans les PNG.
 */
public final class Picture {

    private final int width;
    private final int height;
    /** Index de palette (images indexées), sinon null. */
    private final byte[] indices;
    /** Palette 0xAARRGGBB (images indexées), sinon null. */
    private final int[] palette;
    /** Pixels 0xAARRGGBB (couleurs vraies), sinon null. */
    private final int[] pixels;
    /** Couleurs vraies avec alpha (sinon tout pixel se lit opaque). */
    private final boolean alpha;

    private Picture(int width, int height, byte[] indices, int[] palette, int[] pixels, boolean alpha) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("dimensions invalides : " + width + "×" + height);
        }
        this.width = width;
        this.height = height;
        this.indices = indices;
        this.palette = palette;
        this.pixels = pixels;
        this.alpha = alpha;
    }

    /**
     * Image indexée (tous les index à 0).
     *
     * @param argb palette 0xAARRGGBB, de 1 à 256 entrées (recopiée)
     */
    public static Picture indexed(int width, int height, int[] argb) {
        if (argb.length == 0 || argb.length > 256) {
            throw new IllegalArgumentException("palette de " + argb.length + " entrées");
        }
        return new Picture(width, height, new byte[width * height], argb.clone(), null, false);
    }

    /**
     * Image indexée à palette de 256 couleurs 0xRRGGBB opaques, l'index 0 transparent si demandé
     * (les 256 premières entrées de {@code rgb} sont prises).
     */
    public static Picture indexed(int width, int height, int[] rgb, boolean transparent0) {
        int[] argb = new int[256];
        for (int i = 0; i < 256; i++) {
            argb[i] = (transparent0 && i == 0 ? 0 : 0xFF000000) | (rgb[i] & 0xFFFFFF);
        }
        return new Picture(width, height, new byte[width * height], argb, null, false);
    }

    /** Image en couleurs vraies opaque, noire. */
    public static Picture rgb(int width, int height) {
        return new Picture(width, height, null, null, new int[width * height], false);
    }

    /** Image en couleurs vraies avec alpha, entièrement transparente. */
    public static Picture rgba(int width, int height) {
        return new Picture(width, height, null, null, new int[width * height], true);
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public boolean isIndexed() {
        return indices != null;
    }

    /** Couleurs vraies avec canal alpha (faux pour une image indexée). */
    public boolean hasAlpha() {
        return alpha;
    }

    // ------------------------------------------------------------------ palette

    /** Nombre d'entrées de la palette (0 pour une image en couleurs vraies). */
    public int paletteSize() {
        return palette == null ? 0 : palette.length;
    }

    /** L'entrée {@code i} de la palette en 0xAARRGGBB. */
    public int paletteArgb(int i) {
        return indexedPalette()[i];
    }

    /** Copie de la palette en 0xAARRGGBB. */
    public int[] palette() {
        return indexedPalette().clone();
    }

    private int[] indexedPalette() {
        if (palette == null) {
            throw new IllegalStateException("image non indexée");
        }
        return palette;
    }

    // ------------------------------------------------------------------ index

    public int index(int x, int y) {
        return indexedData()[offset(x, y)] & 0xFF;
    }

    /** Range l'index {@code v} (seuls ses 8 bits bas comptent). */
    public void setIndex(int x, int y, int v) {
        indexedData()[offset(x, y)] = (byte) v;
    }

    /**
     * Les index du rectangle ({@code x}, {@code y}, {@code w}, {@code h}), ligne par ligne, dans
     * {@code dst} (alloué si null).
     */
    public int[] indices(int x, int y, int w, int h, int[] dst) {
        byte[] data = indexedData();
        checkRect(x, y, w, h);
        if (dst == null) {
            dst = new int[w * h];
        }
        for (int j = 0; j < h; j++) {
            int from = (y + j) * width + x;
            for (int i = 0; i < w; i++) {
                dst[j * w + i] = data[from + i] & 0xFF;
            }
        }
        return dst;
    }

    /** Tous les index, ligne par ligne. */
    public int[] indices() {
        return indices(0, 0, width, height, null);
    }

    /** Range les index de {@code src} (ligne par ligne) dans le rectangle donné. */
    public void setIndices(int x, int y, int w, int h, int[] src) {
        byte[] data = indexedData();
        checkRect(x, y, w, h);
        for (int j = 0; j < h; j++) {
            int to = (y + j) * width + x;
            for (int i = 0; i < w; i++) {
                data[to + i] = (byte) src[j * w + i];
            }
        }
    }

    /** Recopie tous les index de {@code src} en ({@code x}, {@code y}) ; les palettes ne changent pas. */
    public void copyIndices(Picture src, int x, int y) {
        byte[] from = src.indexedData();
        byte[] to = indexedData();
        checkRect(x, y, src.width, src.height);
        for (int j = 0; j < src.height; j++) {
            System.arraycopy(from, j * src.width, to, (y + j) * width + x, src.width);
        }
    }

    /** La même image indexée avec une autre palette (0xAARRGGBB, recopiée). */
    public Picture withPalette(int[] argb) {
        Picture p = indexed(width, height, argb);
        System.arraycopy(indexedData(), 0, p.indices, 0, indices.length);
        return p;
    }

    private byte[] indexedData() {
        if (indices == null) {
            throw new IllegalStateException("image non indexée");
        }
        return indices;
    }

    // ------------------------------------------------------------------ couleurs

    /** Couleur 0xAARRGGBB du pixel, à travers la palette pour une image indexée. */
    public int argb(int x, int y) {
        int k = offset(x, y);
        if (indices != null) {
            int i = indices[k] & 0xFF;
            // un index hors palette se lit noir transparent
            return i < palette.length ? palette[i] : 0;
        }
        return alpha ? pixels[k] : pixels[k] | 0xFF000000;
    }

    /** Couleurs 0xAARRGGBB du rectangle donné, ligne par ligne, dans {@code dst} (alloué si null). */
    public int[] argb(int x, int y, int w, int h, int[] dst) {
        checkRect(x, y, w, h);
        if (dst == null) {
            dst = new int[w * h];
        }
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                dst[j * w + i] = argb(x + i, y + j);
            }
        }
        return dst;
    }

    /** Toutes les couleurs 0xAARRGGBB, ligne par ligne. */
    public int[] argb() {
        return argb(0, 0, width, height, null);
    }

    /** Pose une couleur 0xAARRGGBB (image en couleurs vraies ; l'alpha est ignoré si elle est opaque). */
    public void setArgb(int x, int y, int argb) {
        if (pixels == null) {
            throw new IllegalStateException("image indexée : passer par setIndex");
        }
        pixels[offset(x, y)] = alpha ? argb : argb | 0xFF000000;
    }

    // ------------------------------------------------------------------ utilitaires

    private int offset(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            throw new IndexOutOfBoundsException("(" + x + ", " + y + ") hors de " + width + "×" + height);
        }
        return y * width + x;
    }

    private void checkRect(int x, int y, int w, int h) {
        if (x < 0 || y < 0 || w < 0 || h < 0 || x + w > width || y + h > height) {
            throw new IndexOutOfBoundsException("rectangle (" + x + ", " + y + ", " + w + ", " + h + ") hors de "
                    + width + "×" + height);
        }
    }

    @Override
    public String toString() {
        return "Picture[" + width + "×" + height + (indices != null ? ", indexée " + palette.length
                : alpha ? ", ARGB" : ", RGB") + "]";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Picture p && p.width == width && p.height == height && p.alpha == alpha
                && Arrays.equals(p.indices, indices) && Arrays.equals(p.palette, palette)
                && Arrays.equals(p.pixels, pixels);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * width + height) + Arrays.hashCode(indices != null ? indices : new byte[0]);
    }
}
