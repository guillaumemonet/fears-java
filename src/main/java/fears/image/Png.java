package fears.image;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Lecture et écriture PNG en Java pur (zlib par {@link Inflater}/{@link Deflater}), à la place
 * d'ImageIO qu'Android n'a pas.
 *
 * <p>Lecture : tous les types de couleur (gris, RGB, palette, gris + alpha, RGBA), profondeurs
 * 1 à 16 bits, entrelacement Adam7, les 5 filtres. Une image à palette donne une {@link Picture}
 * indexée (palette PLTE, alpha tRNS), comme l'{@code IndexColorModel} d'ImageIO : palette
 * complétée à 2^profondeur entrées par sa dernière couleur, alpha manquant à 255. Les autres
 * donnent une image en couleurs vraies (16 bits ramenés à 8, clé de transparence tRNS appliquée).
 *
 * <p>Écriture : une image indexée sort en palette 8 bits (PLTE complet, tRNS jusqu'au dernier
 * alpha non opaque) ; une image en couleurs vraies sort en RGB 8 bits, ou RGBA si elle a de l'alpha.
 */
public final class Png {

    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final int GRAY = 0, RGB = 2, PALETTE = 3, GRAY_ALPHA = 4, RGBA = 6;

    private Png() {
    }

    // ------------------------------------------------------------------ lecture

    public static Picture read(Path file) throws IOException {
        try {
            return decode(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new IOException(file + " : " + e.getMessage(), e);
        }
    }

    public static Picture read(InputStream in) throws IOException {
        // pas d'InputStream.readAllBytes : absent des anciennes versions d'Android
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) != -1; ) {
            all.write(buf, 0, n);
        }
        return decode(all.toByteArray());
    }

    /** Décode un fichier PNG complet. */
    public static Picture decode(byte[] png) throws IOException {
        if (png.length < SIGNATURE.length || !Arrays.equals(Arrays.copyOf(png, SIGNATURE.length), SIGNATURE)) {
            throw new IOException("pas un PNG");
        }
        int width = 0, height = 0, depth = 0, type = -1, interlace = 0;
        byte[] plte = null, trns = null;
        ByteArrayOutputStream idat = new ByteArrayOutputStream();
        int at = SIGNATURE.length;
        boolean end = false;
        while (!end) {
            if (at + 8 > png.length) {
                throw new IOException("PNG tronqué");
            }
            int length = u32(png, at);
            String name = new String(png, at + 4, 4, StandardCharsets.ISO_8859_1);
            int data = at + 8;
            if (length < 0 || data + length + 4 > png.length) {
                throw new IOException("bloc " + name + " tronqué");
            }
            CRC32 crc = new CRC32();
            crc.update(png, at + 4, length + 4);
            if ((int) crc.getValue() != u32(png, data + length)) {
                throw new IOException("CRC faux dans le bloc " + name);
            }
            switch (name) {
                case "IHDR" -> {
                    width = u32(png, data);
                    height = u32(png, data + 4);
                    depth = png[data + 8] & 0xFF;
                    type = png[data + 9] & 0xFF;
                    interlace = png[data + 12] & 0xFF;
                }
                case "PLTE" -> plte = Arrays.copyOfRange(png, data, data + length);
                case "tRNS" -> trns = Arrays.copyOfRange(png, data, data + length);
                case "IDAT" -> idat.write(png, data, length);
                case "IEND" -> end = true;
                default -> {
                    // bloc auxiliaire ignoré ; un bloc critique inconnu (majuscule) est une erreur
                    if (Character.isUpperCase(name.charAt(0))) {
                        throw new IOException("bloc critique inconnu : " + name);
                    }
                }
            }
            at = data + length + 4;
        }
        int channels = switch (type) {
            case GRAY, PALETTE -> 1;
            case RGB -> 3;
            case GRAY_ALPHA -> 2;
            case RGBA -> 4;
            default -> throw new IOException("type de couleur PNG inconnu : " + type);
        };
        boolean depthOk = switch (type) {
            case GRAY -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16;
            case PALETTE -> depth == 1 || depth == 2 || depth == 4 || depth == 8;
            default -> depth == 8 || depth == 16;
        };
        if (!depthOk || width <= 0 || height <= 0 || interlace > 1) {
            throw new IOException("en-tête PNG non géré : " + width + "×" + height + ", type " + type
                    + ", " + depth + " bits, entrelacement " + interlace);
        }
        if (type == PALETTE && plte == null) {
            throw new IOException("PNG à palette sans PLTE");
        }
        byte[] raw = inflate(idat.toByteArray());

        // Échantillons bruts (index, gris ou composantes), un int par échantillon.
        int[] samples = new int[width * height * channels];
        int bitsPerPixel = depth * channels;
        int bpp = Math.max(1, bitsPerPixel / 8);
        int pos = 0;
        if (interlace == 0) {
            pos = unfilter(raw, pos, width, height, bitsPerPixel, bpp, samples, channels, depth, width, 0, 0, 1, 1);
        } else {
            int[][] passes = {{0, 0, 8, 8}, {4, 0, 8, 8}, {0, 4, 4, 8}, {2, 0, 4, 4}, {0, 2, 2, 4}, {1, 0, 2, 2},
                {0, 1, 1, 2}};
            for (int[] p : passes) {
                int pw = (width - p[0] + p[2] - 1) / p[2];
                int ph = (height - p[1] + p[3] - 1) / p[3];
                if (pw > 0 && ph > 0) {
                    pos = unfilter(raw, pos, pw, ph, bitsPerPixel, bpp, samples, channels, depth, width,
                            p[0], p[1], p[2], p[3]);
                }
            }
        }

        if (type == PALETTE) {
            int entries = plte.length / 3;
            if (entries == 0 || entries > 256) {
                throw new IOException("PLTE de " + entries + " entrées");
            }
            int size = Math.max(entries, 1 << depth);
            int[] palette = new int[size];
            for (int i = 0; i < size; i++) {
                int e = Math.min(i, entries - 1);
                int a = trns != null && i < trns.length ? trns[i] & 0xFF : 0xFF;
                palette[i] = a << 24 | (plte[3 * e] & 0xFF) << 16 | (plte[3 * e + 1] & 0xFF) << 8 | (plte[3 * e + 2] & 0xFF);
            }
            Picture p = Picture.indexed(width, height, palette);
            p.setIndices(0, 0, width, height, samples);
            return p;
        }

        boolean alpha = type == GRAY_ALPHA || type == RGBA || trns != null;
        Picture p = alpha ? Picture.rgba(width, height) : Picture.rgb(width, height);
        int keyR = -1, keyG = -1, keyB = -1;
        if (trns != null && type == GRAY && trns.length >= 2) {
            keyR = keyG = keyB = u16(trns, 0);
        } else if (trns != null && type == RGB && trns.length >= 6) {
            keyR = u16(trns, 0);
            keyG = u16(trns, 2);
            keyB = u16(trns, 4);
        }
        int max = (1 << depth) - 1;
        for (int y = 0, k = 0; y < height; y++) {
            for (int x = 0; x < width; x++, k += channels) {
                int r, g, b, a = 0xFF;
                boolean transparent;
                if (type == GRAY || type == GRAY_ALPHA) {
                    r = g = b = samples[k];
                    transparent = samples[k] == keyR;
                    if (type == GRAY_ALPHA) {
                        a = to8(samples[k + 1], depth, max);
                    }
                } else {
                    r = samples[k];
                    g = samples[k + 1];
                    b = samples[k + 2];
                    transparent = r == keyR && g == keyG && b == keyB;
                    if (type == RGBA) {
                        a = to8(samples[k + 3], depth, max);
                    }
                }
                if (transparent) {
                    a = 0;
                }
                p.setArgb(x, y, a << 24 | to8(r, depth, max) << 16 | to8(g, depth, max) << 8 | to8(b, depth, max));
            }
        }
        return p;
    }

    /** Ramène un échantillon de {@code depth} bits à 8 bits. */
    private static int to8(int v, int depth, int max) {
        return depth == 8 ? v : depth == 16 ? v >> 8 : v * 255 / max;
    }

    /**
     * Défiltre une sous-image ({@code w}×{@code h}) lue depuis {@code raw[pos]} et range ses
     * échantillons dans {@code out} aux positions (x0 + i·dx, y0 + j·dy) de l'image complète.
     *
     * @return la position qui suit la sous-image dans {@code raw}
     */
    private static int unfilter(byte[] raw, int pos, int w, int h, int bitsPerPixel, int bpp, int[] out,
                                int channels, int depth, int fullWidth, int x0, int y0, int dx, int dy)
            throws IOException {
        int stride = (w * bitsPerPixel + 7) / 8;
        byte[] prev = new byte[stride];
        byte[] line = new byte[stride];
        for (int j = 0; j < h; j++) {
            if (pos + 1 + stride > raw.length) {
                throw new IOException("données d'image tronquées");
            }
            int filter = raw[pos++] & 0xFF;
            System.arraycopy(raw, pos, line, 0, stride);
            pos += stride;
            for (int i = 0; i < stride; i++) {
                int a = i >= bpp ? line[i - bpp] & 0xFF : 0;
                int b = prev[i] & 0xFF;
                int c = i >= bpp ? prev[i - bpp] & 0xFF : 0;
                int v = line[i] & 0xFF;
                v += switch (filter) {
                    case 0 -> 0;
                    case 1 -> a;
                    case 2 -> b;
                    case 3 -> (a + b) >> 1;
                    case 4 -> paeth(a, b, c);
                    default -> throw new IOException("filtre PNG inconnu : " + filter);
                };
                line[i] = (byte) v;
            }
            int y = y0 + j * dy;
            for (int i = 0; i < w; i++) {
                int to = ((y * fullWidth) + x0 + i * dx) * channels;
                for (int ch = 0; ch < channels; ch++) {
                    int s = i * channels + ch;
                    int v;
                    if (depth == 8) {
                        v = line[s] & 0xFF;
                    } else if (depth == 16) {
                        v = (line[2 * s] & 0xFF) << 8 | (line[2 * s + 1] & 0xFF);
                    } else {
                        int bit = s * depth;
                        v = ((line[bit >> 3] & 0xFF) >> (8 - depth - (bit & 7))) & ((1 << depth) - 1);
                    }
                    out[to + ch] = v;
                }
            }
            byte[] t = prev;
            prev = line;
            line = t;
        }
        return pos;
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    private static byte[] inflate(byte[] z) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(z);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, z.length * 4));
            byte[] buf = new byte[65536];
            while (!inflater.finished()) {
                int n = inflater.inflate(buf);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break; // flux zlib incomplet : on garde ce qui a été décodé
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("données zlib invalides : " + e.getMessage(), e);
        } finally {
            inflater.end();
        }
    }

    // ------------------------------------------------------------------ écriture

    public static void write(Picture picture, Path file) throws IOException {
        Files.write(file, encode(picture));
    }

    public static void write(Picture picture, OutputStream out) throws IOException {
        out.write(encode(picture));
    }

    /** Encode une image en PNG (voir l'en-tête de classe pour le format choisi). */
    public static byte[] encode(Picture picture) {
        int w = picture.width(), h = picture.height();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(SIGNATURE, 0, SIGNATURE.length);
        int type;
        int channels;
        if (picture.isIndexed()) {
            type = PALETTE;
            channels = 1;
        } else if (picture.hasAlpha()) {
            type = RGBA;
            channels = 4;
        } else {
            type = RGB;
            channels = 3;
        }
        byte[] ihdr = new byte[13];
        put32(ihdr, 0, w);
        put32(ihdr, 4, h);
        ihdr[8] = 8;
        ihdr[9] = (byte) type;
        chunk(out, "IHDR", ihdr);

        if (type == PALETTE) {
            int n = picture.paletteSize();
            byte[] plte = new byte[3 * n];
            int lastTranslucent = -1;
            for (int i = 0; i < n; i++) {
                int c = picture.paletteArgb(i);
                plte[3 * i] = (byte) (c >> 16);
                plte[3 * i + 1] = (byte) (c >> 8);
                plte[3 * i + 2] = (byte) c;
                if ((c >>> 24) != 0xFF) {
                    lastTranslucent = i;
                }
            }
            chunk(out, "PLTE", plte);
            if (lastTranslucent >= 0) {
                byte[] trns = new byte[lastTranslucent + 1];
                for (int i = 0; i < trns.length; i++) {
                    trns[i] = (byte) (picture.paletteArgb(i) >>> 24);
                }
                chunk(out, "tRNS", trns);
            }
        }

        // Lignes brutes, puis filtrage : aucun pour une palette (recommandation PNG), sinon le
        // filtre qui minimise la somme des écarts absolus, ligne par ligne.
        int stride = w * channels;
        byte[] filtered = new byte[h * (stride + 1)];
        byte[] prev = new byte[stride];
        byte[] line = new byte[stride];
        byte[] best = new byte[stride];
        byte[] trial = new byte[stride];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (type == PALETTE) {
                    line[x] = (byte) picture.index(x, y);
                } else {
                    int c = picture.argb(x, y);
                    int o = x * channels;
                    line[o] = (byte) (c >> 16);
                    line[o + 1] = (byte) (c >> 8);
                    line[o + 2] = (byte) c;
                    if (channels == 4) {
                        line[o + 3] = (byte) (c >>> 24);
                    }
                }
            }
            int filter = 0;
            System.arraycopy(line, 0, best, 0, stride);
            if (type != PALETTE) {
                long bestScore = score(best);
                for (int f = 1; f <= 4; f++) {
                    for (int i = 0; i < stride; i++) {
                        int a = i >= channels ? line[i - channels] & 0xFF : 0;
                        int b = prev[i] & 0xFF;
                        int c = i >= channels ? prev[i - channels] & 0xFF : 0;
                        int pred = switch (f) {
                            case 1 -> a;
                            case 2 -> b;
                            case 3 -> (a + b) >> 1;
                            default -> paeth(a, b, c);
                        };
                        trial[i] = (byte) ((line[i] & 0xFF) - pred);
                    }
                    long s = score(trial);
                    if (s < bestScore) {
                        bestScore = s;
                        filter = f;
                        System.arraycopy(trial, 0, best, 0, stride);
                    }
                }
            }
            int o = y * (stride + 1);
            filtered[o] = (byte) filter;
            System.arraycopy(best, 0, filtered, o + 1, stride);
            byte[] t = prev;
            prev = line;
            line = t;
        }
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try {
            deflater.setInput(filtered);
            deflater.finish();
            byte[] buf = new byte[65536];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                z.write(buf, 0, n);
            }
        } finally {
            deflater.end();
        }
        chunk(out, "IDAT", z.toByteArray());
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    /** Somme des octets filtrés vus comme signés : l'heuristique habituelle des encodeurs PNG. */
    private static long score(byte[] row) {
        long s = 0;
        for (byte b : row) {
            s += Math.abs(b);
        }
        return s;
    }

    private static void chunk(ByteArrayOutputStream out, String name, byte[] data) {
        byte[] head = new byte[8];
        put32(head, 0, data.length);
        byte[] id = name.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(id, 0, head, 4, 4);
        CRC32 crc = new CRC32();
        crc.update(id);
        crc.update(data);
        byte[] tail = new byte[4];
        put32(tail, 0, (int) crc.getValue());
        out.write(head, 0, head.length);
        out.write(data, 0, data.length);
        out.write(tail, 0, tail.length);
    }

    // ------------------------------------------------------------------ octets big-endian

    private static int u32(byte[] d, int o) {
        return (d[o] & 0xFF) << 24 | (d[o + 1] & 0xFF) << 16 | (d[o + 2] & 0xFF) << 8 | (d[o + 3] & 0xFF);
    }

    private static int u16(byte[] d, int o) {
        return (d[o] & 0xFF) << 8 | (d[o + 1] & 0xFF);
    }

    private static void put32(byte[] d, int o, int v) {
        d[o] = (byte) (v >>> 24);
        d[o + 1] = (byte) (v >>> 16);
        d[o + 2] = (byte) (v >>> 8);
        d[o + 3] = (byte) v;
    }
}
