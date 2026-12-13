package fears.extract;

import fears.image.Picture;
import fears.image.Png;

import java.io.IOException;
import java.nio.file.Path;

/** Outils d'image : palettes Amiga et écriture PNG indexée. */
final class Images {
    private Images() {
    }

    /** Palette 12 bits (mots $0RGB big-endian). */
    static int[] rgb4Palette(byte[] d, int off, int count) {
        int[] p = new int[256];
        for (int i = 0; i < count; i++) {
            int c = Be.w(d, off + 2 * i);
            int r = ((c >> 8) & 15) * 17, g = ((c >> 4) & 15) * 17, b = (c & 15) * 17;
            p[i] = (r << 16) | (g << 8) | b;
        }
        return p;
    }

    static int[] grayPalette(int levels) {
        int[] p = new int[256];
        for (int i = 0; i < 256; i++) {
            int v = Math.min(255, i * 255 / Math.max(1, levels - 1));
            p[i] = (v << 16) | (v << 8) | v;
        }
        return p;
    }

    /** Image indexée 8 bits, palette de 256 couleurs opaques ; l'index 0 transparent si demandé. */
    static Picture indexed(int w, int h, int[] pal, boolean transparent0) {
        return Picture.indexed(w, h, pal, transparent0);
    }

    /** Copie {@code w*h} pixels 8 bits (ligne par ligne) depuis {@code src[off]} vers l'image en (x, y). */
    static void blit(Picture img, byte[] src, int off, int w, int h, int x, int y) {
        int[] row = new int[w];
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int k = off + j * w + i;
                row[i] = k < src.length ? src[k] & 0xff : 0;
            }
            img.setIndices(x, y + j, w, 1, row);
        }
    }

    /**
     * Copie une image rangée <em>par colonnes</em> ({@code src[off + x·h + y]}), comme le
     * moteur range les objets 32×32 (MOTEUR.md, rendu §6.4 : texel(u,v) = img[u·32 + v]).
     */
    static void blitColumns(Picture img, byte[] src, int off, int w, int h, int x, int y) {
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < h; j++) {
                int k = off + i * h + j;
                img.setIndex(x + i, y + j, k < src.length ? src[k] & 0xff : 0);
            }
        }
    }

    static void write(Picture img, Path p) throws IOException {
        Png.write(img, p);
    }

    /** Planche de tuiles carrées {@code tile×tile} prises à la suite dans {@code src}. */
    static Picture tileSheet(byte[] src, int off, int count, int tile, int cols, int[] pal, boolean transparent0) {
        int rows = (count + cols - 1) / cols;
        Picture img = indexed(cols * tile, rows * tile, pal, transparent0);
        for (int t = 0; t < count; t++) {
            blit(img, src, off + t * tile * tile, tile, tile, (t % cols) * tile, (t / cols) * tile);
        }
        return img;
    }
}
