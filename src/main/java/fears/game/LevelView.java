package fears.game;

import fr.eloane.kit.display.DisplaySettings;
import fr.eloane.kit.display.Gl;
import fr.eloane.kit.display.RenderTarget;

import fears.engine.Hud;
import fears.engine.LevelMesh;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le dessin d'un niveau avec OpenGL (le même sur PC et sur Android, par le {@link Gl} du kit) :
 * les surfaces du niveau, les panneaux (objets, aliens, projectiles) tournés vers le joueur, le
 * rendu « chunky » de l'Amiga, puis le HUD par-dessus.
 *
 * <p>L'écran d'origine fait 320×256 (640×256 en hires pour le HUD) : la vue 3D et le HUD occupent
 * toute l'image que le kit fait dessiner, à la résolution choisie ({@link DisplaySettings.Render3D}).
 * En {@code AMIGA}, ou avec le tramage (F1), la vue est ramenée à des pixels de 3 pixels basse
 * résolution sur 2 lignes, la seconde ligne de chaque rangée décalée d'un pixel avec le tramage —
 * ce que le moteur obtient en passant les modulos des plans de −40 à $F0 ({@code L014c6c},
 * {@code L013798}).
 */
final class LevelView {

    /** Largeur d'une unité W, en cases : la focale des murs (172 colonnes) appliquée à {@code w = W / (32·Z)}. */
    static final float WIDTH_PER_W = 2048f / 172f / 64f;
    /** Œil des murs (3,662) moins œil des sprites (0,9155) : 2,7465 unités. */
    static final float CENTER_OFFSET = (0x3A980 - 0xEA60) / 65536f;
    static final int STALACTITE = 12;
    /** Proportions de l'écran d'origine (320×256 en pixels carrés). */
    private static final float ASPECT = 5f / 4f;
    private static final float NEAR = 0.02f;
    private static final float FAR = 12f;

    private static final String VERTEX = """
            uniform mat4 uMvp;
            attribute vec3 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            varying vec3 vWorld;
            void main() {
                vUv = aUv;
                vWorld = aPos;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
            """;

    /** Surfaces : texels nets, ombrage par paliers selon la distance (MOTEUR.md §4.1), rien au-delà des rayons. */
    private static final String LEVEL = """
            uniform sampler2D uTex;
            uniform vec3 uCam;
            uniform float uShadeStart;
            uniform float uShadeStep;
            uniform float uShadeAmount;
            uniform vec2 uScroll;
            varying vec2 vUv;
            varying vec3 vWorld;
            void main() {
                // distance horizontale, comme celle des rayons (pas de correction fish-eye)
                float distance = length(vWorld.xz - uCam.xz) * 1590.0;
                if (distance > 14300.0) {
                    discard;
                }
                // palier n = (d - début) >> 11 ; chaque palier retire 2 crans de 1/15 par composante
                float level = max(0.0, floor((distance - uShadeStart) / uShadeStep));
                vec4 color = texture2D(uTex, vUv + uScroll);
                gl_FragColor = vec4(max(color.rgb - level * uShadeAmount, 0.0), 1.0);
            }
            """;

    /** Panneaux : noir transparent, ombrés de 3 crans au-delà de 9500 (rendu §6.2) ; fantômes teintés de bleu. */
    private static final String SPRITE = """
            uniform sampler2D uTex;
            uniform vec3 uCam;
            uniform float uTranslucent;
            varying vec2 vUv;
            varying vec3 vWorld;
            void main() {
                vec4 color = texture2D(uTex, vUv);
                if (color.a < 0.5) {
                    discard;
                }
                float distance = length(vWorld.xz - uCam.xz) * 1590.0;
                if (distance > 14300.0) {
                    discard;
                }
                if (uTranslucent > 0.5) {
                    // L0120DA : fond |= (fond + 4) & $F sur le quartet bleu, approché par un ajout de bleu
                    gl_FragColor = vec4(0.0, 0.0, 4.0 / 15.0, 1.0);
                } else {
                    float shade = distance >= 9500.0 ? 3.0 / 15.0 : 0.0;
                    gl_FragColor = vec4(max(color.rgb - shade, 0.0), 1.0);
                }
            }
            """;

    private static final String FLAT_VERTEX = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
            """;

    private static final String OVERLAY = """
            uniform sampler2D uTex;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uTex, vUv);
            }
            """;

    /** La vue en pixels « chunky » de 3 pixels basse résolution sur 2 lignes (rendu §7). */
    private static final String CHUNKY = """
            uniform sampler2D uTex;
            uniform vec2 uView;
            uniform float uLores;
            uniform float uLine;
            uniform float uDither;
            varying vec2 vUv;
            void main() {
                // position en pixels basse résolution (x) et en lignes depuis le haut (y)
                vec2 pixel = vUv * uView;
                float lx = pixel.x / uLores;
                float ly = (uView.y - pixel.y) / uLine;
                float row = floor(ly / 2.0);
                float shift = 0.0;
                // tramage : seconde ligne de la rangée, le motif des plans est décalé d'un pixel
                if (uDither > 0.5 && mod(floor(ly), 2.0) >= 1.0) {
                    shift = 1.0;
                }
                float column = max(0.0, floor((lx - shift) / 3.0));
                vec2 center = vec2((column * 3.0 + 1.5) * uLores, uView.y - (row * 2.0 + 1.0) * uLine);
                gl_FragColor = texture2D(uTex, center / uView);
            }
            """;

    private GameState state;
    private boolean stateChanged;

    private int level;
    private int sprite;
    private int overlay;
    private int chunky;
    private int quad;
    private int spriteBuffer;
    private int hud;
    private int hudRevision = -1;
    private ByteBuffer hudPixels;
    private final Map<String, Integer> textures = new HashMap<>();
    /** Les surfaces du niveau : un buffer de triangles par lot. */
    private final List<int[]> meshes = new ArrayList<>();
    private final List<LevelMesh.Batch> meshBatches = new ArrayList<>();
    private int meshRevision = -1;
    private final RenderTarget view = new RenderTarget();
    private FloatBuffer spriteVertices = FloatBuffer.allocate(0);

    private int uLevelMvp;
    private int uLevelCam;
    private int uLevelShadeStart;
    private int uLevelShadeStep;
    private int uLevelShadeAmount;
    private int uLevelScroll;
    private int uSpriteMvp;
    private int uSpriteCam;
    private int uSpriteTranslucent;
    private int uChunkyView;
    private int uChunkyLores;
    private int uChunkyLine;
    private int uChunkyDither;

    /** Le niveau à dessiner ; l'ancien rend ses textures et ses buffers au prochain dessin. */
    void show(GameState s) {
        if (s != state) {
            state = s;
            stateChanged = true;
        }
    }

    /** Contexte neuf : tout ce qu'il contenait est perdu. */
    void glInit(Gl gl) {
        level = gl.program(VERTEX, LEVEL, "aPos", "aUv");
        sprite = gl.program(VERTEX, SPRITE, "aPos", "aUv");
        overlay = gl.program(FLAT_VERTEX, OVERLAY, "aPos", "aUv");
        chunky = gl.program(FLAT_VERTEX, CHUNKY, "aPos", "aUv");
        uLevelMvp = gl.glGetUniformLocation(level, "uMvp");
        uLevelCam = gl.glGetUniformLocation(level, "uCam");
        uLevelShadeStart = gl.glGetUniformLocation(level, "uShadeStart");
        uLevelShadeStep = gl.glGetUniformLocation(level, "uShadeStep");
        uLevelShadeAmount = gl.glGetUniformLocation(level, "uShadeAmount");
        uLevelScroll = gl.glGetUniformLocation(level, "uScroll");
        uSpriteMvp = gl.glGetUniformLocation(sprite, "uMvp");
        uSpriteCam = gl.glGetUniformLocation(sprite, "uCam");
        uSpriteTranslucent = gl.glGetUniformLocation(sprite, "uTranslucent");
        uChunkyView = gl.glGetUniformLocation(chunky, "uView");
        uChunkyLores = gl.glGetUniformLocation(chunky, "uLores");
        uChunkyLine = gl.glGetUniformLocation(chunky, "uLine");
        uChunkyDither = gl.glGetUniformLocation(chunky, "uDither");
        for (int p : new int[] {level, sprite, overlay, chunky}) {
            gl.glUseProgram(p);
            gl.glUniform1i(gl.glGetUniformLocation(p, "uTex"), 0);
        }
        quad = gl.glGenBuffer();
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, quad);
        gl.glBufferData(Gl.GL_ARRAY_BUFFER, floats(new float[] {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1}),
                Gl.GL_STATIC_DRAW);
        spriteBuffer = gl.glGenBuffer();
        hud = 0;
        hudRevision = -1;
        textures.clear();
        meshes.clear();
        meshBatches.clear();
        meshRevision = -1;
        view.forget();
    }

    /** Dessine la vue et le HUD dans l'image liée, de {@code width × height} pixels. */
    void render(Gl gl, int width, int height, DisplaySettings.Render3D mode, double t) {
        if (stateChanged) {
            release(gl);
            stateChanged = false;
        }
        GameState s = state;
        if (s == null) {
            return;
        }
        int target = gl.glGetInteger(Gl.GL_FRAMEBUFFER_BINDING);
        // Taille de vue (table 0x10948) : 92, 76, 60 ou 40 colonnes ; fenêtre verticale en rangées
        // relatives à l'horizon (ligne 64) : −64..63, −54..63, −50..55, −45..50.
        int[] columns = {92, 76, 60, 40};
        int[][] rows = {{-64, 63}, {-54, 63}, {-50, 55}, {-45, 50}};
        int size = Math.max(0, Math.min(3, s.screenSize()));
        float widthFraction = columns[size] / 92f;
        float top = (64 + rows[size][0]) / 128f;
        float bottom = (64 + rows[size][1] + 1) / 128f;
        int vx = Math.round(width * (1 - widthFraction) / 2);
        int vw = Math.round(width * widthFraction);
        int vyTop = Math.round(height * (1 - top));
        int vyBottom = Math.round(height * (1 - bottom));
        int vh = vyTop - vyBottom;
        // Même échelle qu'en plein écran : la vue réduite coupe l'image, elle ne la rétrécit pas.
        float halfHeight = (float) Math.tan(Math.toRadians(GameState.FOV / 2));
        float sy = NEAR * halfHeight / (height / 2f);
        float sx = NEAR * halfHeight * ASPECT / (width / 2f);
        float[] projection = frustum((vx - width / 2f) * sx, (vx + vw - width / 2f) * sx,
                (vyBottom - height / 2f) * sy, (vyTop - height / 2f) * sy, NEAR, FAR);
        float[] cam = s.camera(t);
        float[] mvp = multiply(projection, lookAt(cam));

        boolean amiga = mode == DisplaySettings.Render3D.AMIGA || s.dithering();
        if (vw > 0 && vh > 0) {
            if (amiga) {
                view.bind(gl, vw, vh);
                scene(gl, s, mvp, cam, t);
                view.unbind(gl);
                gl.glBindFramebuffer(Gl.GL_FRAMEBUFFER, target);
                gl.glViewport(vx, vyBottom, vw, vh);
                gl.glUseProgram(chunky);
                gl.glUniform2f(uChunkyView, vw, vh);
                gl.glUniform1f(uChunkyLores, width / 320f);
                gl.glUniform1f(uChunkyLine, height / 256f);
                gl.glUniform1f(uChunkyDither, s.dithering() ? 1 : 0);
                gl.glActiveTexture(Gl.GL_TEXTURE0);
                gl.glBindTexture(Gl.GL_TEXTURE_2D, view.texture());
                gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_NEAREST);
                gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_NEAREST);
                flat(gl);
            } else {
                gl.glViewport(vx, vyBottom, vw, vh);
                gl.glEnable(Gl.GL_SCISSOR_TEST);
                gl.glScissor(vx, vyBottom, vw, vh);
                scene(gl, s, mvp, cam, t);
                gl.glDisable(Gl.GL_SCISSOR_TEST);
            }
        }
        // le HUD par-dessus toute l'image
        gl.glViewport(0, 0, width, height);
        gl.glDisable(Gl.GL_DEPTH_TEST);
        if (hud == 0) {
            hud = Textures.upload(gl, new Textures.Image(Hud.WIDTH, Hud.HEIGHT, s.hudImage()), false);
            hudRevision = s.hudRevision();
        } else if (hudRevision != s.hudRevision()) {
            hudPixels = Textures.update(gl, hud, s.hudImage(), Hud.WIDTH, Hud.HEIGHT, hudPixels);
            hudRevision = s.hudRevision();
        }
        gl.glEnable(Gl.GL_BLEND);
        gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE_MINUS_SRC_ALPHA);
        gl.glUseProgram(overlay);
        gl.glActiveTexture(Gl.GL_TEXTURE0);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, hud);
        flat(gl);
        gl.glDisable(Gl.GL_BLEND);
    }

    /** Surfaces, puis panneaux opaques, puis panneaux fantômes. */
    private void scene(Gl gl, GameState s, float[] mvp, float[] cam, double t) {
        if (meshRevision != s.meshRevision()) {
            uploadMeshes(gl, s);
        }
        gl.glEnable(Gl.GL_DEPTH_TEST);
        gl.glDepthFunc(Gl.GL_LEQUAL);
        gl.glDisable(Gl.GL_CULL_FACE);
        gl.glUseProgram(level);
        gl.glUniformMatrix4fv(uLevelMvp, mvp);
        gl.glUniform3f(uLevelCam, cam[0], cam[1], cam[2]);
        float seconds = (float) s.seconds(t);
        gl.glActiveTexture(Gl.GL_TEXTURE0);
        gl.glEnableVertexAttribArray(0);
        gl.glEnableVertexAttribArray(1);
        for (int i = 0; i < meshes.size(); i++) {
            GameState.Material m = s.material(meshBatches.get(i));
            int tex = texture(gl, s, m.texture(), true);
            if (tex == 0) {
                continue;
            }
            gl.glBindTexture(Gl.GL_TEXTURE_2D, tex);
            gl.glUniform1f(uLevelShadeStart, m.shadeStart());
            gl.glUniform1f(uLevelShadeStep, m.shadeStep());
            gl.glUniform1f(uLevelShadeAmount, m.shadeAmount());
            // défilement en coordonnées de texture, ramené dans [0, 1[ pour garder la précision
            float scroll = m.scrollV() * seconds;
            gl.glUniform2f(uLevelScroll, 0, scroll - (float) Math.floor(scroll));
            int[] mesh = meshes.get(i);
            gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, mesh[0]);
            gl.glVertexAttribPointer(0, 3, Gl.GL_FLOAT, false, 20, 0);
            gl.glVertexAttribPointer(1, 2, Gl.GL_FLOAT, false, 20, 12);
            gl.glDrawArrays(Gl.GL_TRIANGLES, 0, mesh[1]);
        }
        sprites(gl, s, mvp, cam, t);
        gl.glDisableVertexAttribArray(0);
        gl.glDisableVertexAttribArray(1);
        gl.glDisable(Gl.GL_DEPTH_TEST);
    }

    /** Panneaux tournés vers le joueur autour de l'axe vertical, groupés par image. */
    private void sprites(Gl gl, GameState s, float[] mvp, float[] cam, double t) {
        Map<String, List<GameState.Sprite>> solid = new LinkedHashMap<>();
        Map<String, List<GameState.Sprite>> ghosts = new LinkedHashMap<>();
        int count = 0;
        for (GameState.Sprite sp : s.sprites(t)) {
            (sp.translucent() ? ghosts : solid).computeIfAbsent(sp.texture(), k -> new ArrayList<>()).add(sp);
            count++;
        }
        if (count == 0) {
            return;
        }
        if (spriteVertices.capacity() < count * 30) {
            spriteVertices = ByteBuffer.allocateDirect(count * 30 * 4 * 2).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        spriteVertices.clear();
        List<Object[]> draws = new ArrayList<>();
        for (Map<String, List<GameState.Sprite>> group : List.of(solid, ghosts)) {
            for (Map.Entry<String, List<GameState.Sprite>> e : group.entrySet()) {
                int first = spriteVertices.position() / 5;
                for (GameState.Sprite sp : e.getValue()) {
                    corners(sp, cam);
                }
                draws.add(new Object[] {e.getKey(), first, spriteVertices.position() / 5 - first, group == ghosts});
            }
        }
        spriteVertices.flip();
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, spriteBuffer);
        gl.glBufferData(Gl.GL_ARRAY_BUFFER, spriteVertices, Gl.GL_STREAM_DRAW);
        gl.glVertexAttribPointer(0, 3, Gl.GL_FLOAT, false, 20, 0);
        gl.glVertexAttribPointer(1, 2, Gl.GL_FLOAT, false, 20, 12);
        gl.glUseProgram(sprite);
        gl.glUniformMatrix4fv(uSpriteMvp, mvp);
        gl.glUniform3f(uSpriteCam, cam[0], cam[1], cam[2]);
        boolean blending = false;
        for (Object[] d : draws) {
            boolean ghost = (Boolean) d[3];
            if (ghost && !blending) {
                // mélange additif, sans écrire la profondeur
                gl.glEnable(Gl.GL_BLEND);
                gl.glBlendFunc(Gl.GL_ONE, Gl.GL_ONE);
                gl.glDepthMask(false);
                gl.glUniform1f(uSpriteTranslucent, 1);
                blending = true;
            } else if (!ghost) {
                gl.glUniform1f(uSpriteTranslucent, 0);
            }
            int tex = texture(gl, s, (String) d[0], false);
            if (tex == 0) {
                continue;
            }
            gl.glBindTexture(Gl.GL_TEXTURE_2D, tex);
            gl.glDrawArrays(Gl.GL_TRIANGLES, (Integer) d[1], (Integer) d[2]);
        }
        if (blending) {
            gl.glDisable(Gl.GL_BLEND);
            gl.glDepthMask(true);
        }
    }

    /** Deux triangles face au joueur : la droite du panneau est {@code (fz, 0, −fx)}, f vers la caméra. */
    private void corners(GameState.Sprite sp, float[] cam) {
        float fx = cam[0] - sp.x();
        float fz = cam[2] - sp.z();
        float len = (float) Math.hypot(fx, fz);
        if (len < 1e-5f) {
            fx = 0;
            fz = 1;
        } else {
            fx /= len;
            fz /= len;
        }
        float rx = fz * sp.width() / 2;
        float rz = -fx * sp.width() / 2;
        float h = sp.height() / 2;
        float[][] v = {
                {sp.x() - rx, sp.y() - h, sp.z() - rz, 0, 0},
                {sp.x() + rx, sp.y() - h, sp.z() + rz, 1, 0},
                {sp.x() + rx, sp.y() + h, sp.z() + rz, 1, 1},
                {sp.x() - rx, sp.y() + h, sp.z() - rz, 0, 1}};
        for (int i : new int[] {0, 1, 2, 0, 2, 3}) {
            spriteVertices.put(v[i]);
        }
    }

    /** Les lots du niveau en triangles (x, y, z, u, v), un buffer chacun. */
    private void uploadMeshes(Gl gl, GameState s) {
        for (int[] m : meshes) {
            gl.glDeleteBuffer(m[0]);
        }
        meshes.clear();
        meshBatches.clear();
        for (LevelMesh.Batch batch : s.batches()) {
            float[] p = batch.positions();
            float[] uv = batch.texCoords();
            int[] index = batch.indices();
            FloatBuffer data = ByteBuffer.allocateDirect(index.length * 20).order(ByteOrder.nativeOrder()).asFloatBuffer();
            for (int i : index) {
                data.put(p[3 * i]).put(p[3 * i + 1]).put(p[3 * i + 2]).put(uv[2 * i]).put(uv[2 * i + 1]);
            }
            data.flip();
            int buffer = gl.glGenBuffer();
            gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, buffer);
            gl.glBufferData(Gl.GL_ARRAY_BUFFER, data, Gl.GL_STATIC_DRAW);
            meshes.add(new int[] {buffer, index.length});
            meshBatches.add(batch);
        }
        meshRevision = s.meshRevision();
    }

    private int texture(Gl gl, GameState s, String key, boolean repeat) {
        Integer tex = textures.get(key);
        if (tex == null) {
            Textures.Image image = s.image(key);
            tex = image == null ? 0 : Textures.upload(gl, image, repeat);
            textures.put(key, tex);
        }
        return tex;
    }

    /** Le quadrilatère plein cadre, avec le programme en cours. */
    private void flat(Gl gl) {
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, quad);
        gl.glEnableVertexAttribArray(0);
        gl.glEnableVertexAttribArray(1);
        gl.glVertexAttribPointer(0, 2, Gl.GL_FLOAT, false, 16, 0);
        gl.glVertexAttribPointer(1, 2, Gl.GL_FLOAT, false, 16, 8);
        gl.glDrawArrays(Gl.GL_TRIANGLE_STRIP, 0, 4);
        gl.glDisableVertexAttribArray(0);
        gl.glDisableVertexAttribArray(1);
    }

    /** Rend les textures et les buffers du niveau précédent. */
    private void release(Gl gl) {
        for (int tex : textures.values()) {
            if (tex != 0) {
                gl.glDeleteTexture(tex);
            }
        }
        textures.clear();
        for (int[] m : meshes) {
            gl.glDeleteBuffer(m[0]);
        }
        meshes.clear();
        meshBatches.clear();
        meshRevision = -1;
        if (hud != 0) {
            gl.glDeleteTexture(hud);
            hud = 0;
        }
        hudRevision = -1;
    }

    // ------------------------------------------------------------------ matrices (colonne par colonne)

    private static float[] frustum(float l, float r, float b, float t, float n, float f) {
        return new float[] {
                2 * n / (r - l), 0, 0, 0,
                0, 2 * n / (t - b), 0, 0,
                (r + l) / (r - l), (t + b) / (t - b), -(f + n) / (f - n), -1,
                0, 0, -2 * f * n / (f - n), 0};
    }

    /** Le regard du cap a : {@code (−sin a · cos p, sin p, cos a · cos p)}, le haut est +y. */
    private static float[] lookAt(float[] cam) {
        float a = cam[3];
        float p = cam[4];
        float dx = (float) (-Math.sin(a) * Math.cos(p));
        float dy = (float) Math.sin(p);
        float dz = (float) (Math.cos(a) * Math.cos(p));
        // droite = regard × haut, puis haut vrai = droite × regard
        float sx = -dz;
        float sz = dx;
        float sl = (float) Math.hypot(sx, sz);
        sx /= sl;
        sz /= sl;
        float sy = 0;
        float ux = sy * dz - sz * dy;
        float uy = sz * dx - sx * dz;
        float uz = sx * dy - sy * dx;
        float ex = cam[0];
        float ey = cam[1];
        float ez = cam[2];
        return new float[] {
                sx, ux, -dx, 0,
                sy, uy, -dy, 0,
                sz, uz, -dz, 0,
                -(sx * ex + sy * ey + sz * ez), -(ux * ex + uy * ey + uz * ez), dx * ex + dy * ey + dz * ez, 1};
    }

    private static float[] multiply(float[] a, float[] b) {
        float[] r = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += a[k * 4 + row] * b[c * 4 + k];
                }
                r[c * 4 + row] = sum;
            }
        }
        return r;
    }

    private static FloatBuffer floats(float[] v) {
        FloatBuffer b = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(v).flip();
        return b;
    }
}
