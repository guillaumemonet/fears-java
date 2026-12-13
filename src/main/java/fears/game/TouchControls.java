package fears.game;

import com.jme3.asset.AssetManager;
import com.jme3.font.BitmapFont;
import com.jme3.font.BitmapText;
import com.jme3.input.event.TouchEvent;
import com.jme3.material.Material;
import com.jme3.material.RenderState;
import com.jme3.math.ColorRGBA;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.shape.Quad;
import com.jme3.system.JmeSystem;
import com.jme3.system.Platform;
import com.jme3.texture.Image;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Les commandes du jeu sur écran tactile (Android) : rien de tel sur Amiga, c'est un ajout du
 * portage.
 *
 * <ul>
 *   <li>moitié gauche : un stick virtuel qui naît sous le doigt — avant et arrière pour
 *       marcher (poussé à fond, on court), gauche et droite pour tourner, d'autant plus vite
 *       qu'il est poussé ;</li>
 *   <li>moitié droite : glisser tourne et, avec la vue libre, lève ou baisse le regard ;</li>
 *   <li>boutons : TIR (glisser dessus vise aussi), ACTION (la barre d'espace), ARME (l'arme
 *       suivante), CARTE et MENU (Échap).</li>
 * </ul>
 *
 * <p>Un appui plus bref qu'une VBL compte quand même : chaque bouton garde son appui jusqu'à
 * la VBL suivante.
 */
final class TouchControls {

    /** Les commandes tactiles ne servent que sur Android. */
    static boolean wanted() {
        Platform.Os os = JmeSystem.getPlatform().getOs();
        return os == Platform.Os.Android || "on".equals(System.getProperty("fears.tactile"));
    }

    private enum Button { FIRE, ACTION, WEAPON, MAP, MENU }

    /** Ce que fait chaque doigt posé. */
    private enum Role { STICK, LOOK, BUTTON }

    private static final class Finger {
        Role role;
        Button button;
        float x0;
        float y0;
        float x;
        float y;
    }

    private static final String[] LABELS = {"TIR", "ACTION", "ARME", "CARTE", "MENU"};

    private final Map<Integer, Finger> fingers = new HashMap<>();
    private final boolean[] held = new boolean[Button.values().length];
    private final boolean[] latched = new boolean[Button.values().length];
    private final boolean[] edge = new boolean[Button.values().length];
    /** Centres et rayons des boutons, en pixels de la fenêtre (y vers le haut). */
    private final float[][] buttons = new float[Button.values().length][3];
    private float width;
    private float height;
    private float unit;
    private float lookDx;
    private float lookDy;
    private float stickX;
    private float stickY;

    private final Node node = new Node("commandes tactiles");

    {
        // Devant le HUD et la carte.
        node.setLocalTranslation(0, 0, 10);
    }
    private final Geometry[] buttonShapes = new Geometry[Button.values().length];
    private final BitmapText[] labels = new BitmapText[Button.values().length];
    private Geometry stickBase;
    private Geometry stickKnob;
    private Texture2D disc;

    // ------------------------------------------------------------------ affichage

    void attach(Node gui, AssetManager assets, int windowWidth, int windowHeight) {
        if (disc == null) {
            build(assets);
        }
        layout(windowWidth, windowHeight);
        gui.attachChild(node);
    }

    void detach() {
        node.removeFromParent();
        fingers.clear();
        java.util.Arrays.fill(held, false);
        stickX = 0;
        stickY = 0;
    }

    private void build(AssetManager assets) {
        disc = discTexture(128);
        BitmapFont font = assets.loadFont("Interface/Fonts/Default.fnt");
        for (Button b : Button.values()) {
            buttonShapes[b.ordinal()] = disc("bouton " + LABELS[b.ordinal()], assets,
                    b == Button.FIRE ? new ColorRGBA(1f, 0.25f, 0.15f, 0.35f) : new ColorRGBA(1f, 1f, 1f, 0.22f));
            node.attachChild(buttonShapes[b.ordinal()]);
            BitmapText text = new BitmapText(font);
            text.setText(LABELS[b.ordinal()]);
            text.setColor(new ColorRGBA(1f, 1f, 1f, 0.7f));
            labels[b.ordinal()] = text;
            node.attachChild(text);
        }
        stickBase = disc("stick", assets, new ColorRGBA(1f, 1f, 1f, 0.15f));
        stickKnob = disc("manette", assets, new ColorRGBA(1f, 1f, 1f, 0.35f));
        node.attachChild(stickBase);
        node.attachChild(stickKnob);
    }

    private Geometry disc(String name, AssetManager assets, ColorRGBA color) {
        Geometry g = new Geometry(name, new Quad(1, 1));
        Material m = new Material(assets, "Common/MatDefs/Misc/Unshaded.j3md");
        m.setTexture("ColorMap", disc);
        m.setColor("Color", color);
        m.getAdditionalRenderState().setBlendMode(RenderState.BlendMode.Alpha);
        g.setMaterial(m);
        g.setQueueBucket(RenderQueue.Bucket.Gui);
        return g;
    }

    /** Un disque blanc à bord doux, alpha seul. */
    private static Texture2D discTexture(int size) {
        ByteBuffer data = BufferUtils.createByteBuffer(size * size * 4);
        float r = size / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float d = (float) Math.hypot(x + 0.5f - r, y + 0.5f - r) / r;
                // Un anneau marqué et un fond léger.
                float a = d > 1 ? 0 : d > 0.88f ? 1 : 0.45f;
                data.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) (a * 255));
            }
        }
        data.flip();
        Texture2D texture = new Texture2D(new Image(Image.Format.RGBA8, size, size, data, ColorSpace.Linear));
        texture.setMagFilter(com.jme3.texture.Texture.MagFilter.Bilinear);
        return texture;
    }

    /** Place les boutons pour une fenêtre de cette taille. */
    void layout(int windowWidth, int windowHeight) {
        if (windowWidth == width && windowHeight == height) {
            return;
        }
        width = windowWidth;
        height = windowHeight;
        unit = Math.min(width, height) / 8f;
        set(Button.FIRE, width - 1.7f * unit, 1.8f * unit, 1.15f * unit);
        set(Button.ACTION, width - 4.1f * unit, 1.1f * unit, 0.8f * unit);
        set(Button.WEAPON, width - 1.4f * unit, 4.3f * unit, 0.7f * unit);
        set(Button.MAP, width - 0.9f * unit, height - 0.9f * unit, 0.6f * unit);
        set(Button.MENU, 0.9f * unit, height - 0.9f * unit, 0.6f * unit);
        showStick(2.2f * unit, 2.2f * unit, 0, 0, false);
    }

    private void set(Button b, float x, float y, float r) {
        buttons[b.ordinal()][0] = x;
        buttons[b.ordinal()][1] = y;
        buttons[b.ordinal()][2] = r;
        Geometry g = buttonShapes[b.ordinal()];
        if (g != null) {
            g.setLocalScale(2 * r, 2 * r, 1);
            g.setLocalTranslation(x - r, y - r, 0);
            BitmapText text = labels[b.ordinal()];
            text.setSize(Math.max(12, r * 0.45f));
            text.setLocalTranslation(x - text.getLineWidth() / 2, y + text.getLineHeight() / 2, 1);
        }
    }

    private void showStick(float x, float y, float dx, float dy, boolean active) {
        if (stickBase == null) {
            return;
        }
        float r = 1.3f * unit;
        stickBase.setLocalScale(2 * r, 2 * r, 1);
        stickBase.setLocalTranslation(x - r, y - r, 0);
        float k = 0.55f * unit;
        stickKnob.setLocalScale(2 * k, 2 * k, 1);
        stickKnob.setLocalTranslation(x + dx * r - k, y + dy * r - k, 0.5f);
        stickKnob.getMaterial().setColor("Color", new ColorRGBA(1f, 1f, 1f, active ? 0.45f : 0.2f));
    }

    // ------------------------------------------------------------------ doigts

    void onTouch(TouchEvent event) {
        int id = event.getPointerId();
        float x = event.getX();
        float y = event.getY();
        switch (event.getType()) {
            case DOWN -> {
                Finger f = new Finger();
                f.x0 = f.x = x;
                f.y0 = f.y = y;
                Button b = buttonAt(x, y);
                if (b != null) {
                    f.role = Role.BUTTON;
                    f.button = b;
                    held[b.ordinal()] = true;
                    latched[b.ordinal()] = true;
                    edge[b.ordinal()] = true;
                } else if (x < width * 0.45f) {
                    f.role = Role.STICK;
                } else {
                    f.role = Role.LOOK;
                }
                fingers.put(id, f);
            }
            case MOVE -> {
                Finger f = fingers.get(id);
                if (f != null) {
                    if (f.role == Role.LOOK || f.button == Button.FIRE) {
                        lookDx += x - f.x;
                        lookDy += y - f.y;
                    }
                    f.x = x;
                    f.y = y;
                }
            }
            case UP -> {
                Finger f = fingers.remove(id);
                if (f != null && f.role == Role.BUTTON) {
                    held[f.button.ordinal()] = fingers.values().stream()
                            .anyMatch(o -> o.role == Role.BUTTON && o.button == f.button);
                }
            }
            default -> {
                return;
            }
        }
        updateStick();
        event.setConsumed();
    }

    private Button buttonAt(float x, float y) {
        for (Button b : Button.values()) {
            float[] c = buttons[b.ordinal()];
            // Une marge de 20 % : le pouce ne vise pas au pixel près.
            if (Math.hypot(x - c[0], y - c[1]) <= c[2] * 1.2f) {
                return b;
            }
        }
        return null;
    }

    private void updateStick() {
        Finger stick = fingers.values().stream().filter(f -> f.role == Role.STICK).findFirst().orElse(null);
        if (stick == null) {
            stickX = 0;
            stickY = 0;
            showStick(2.2f * unit, 2.2f * unit, 0, 0, false);
            return;
        }
        float r = 1.3f * unit;
        float dx = (stick.x - stick.x0) / r;
        float dy = (stick.y - stick.y0) / r;
        float length = (float) Math.hypot(dx, dy);
        if (length > 1) {
            dx /= length;
            dy /= length;
        }
        stickX = dx;
        stickY = dy;
        showStick(stick.x0, stick.y0, dx, dy, true);
    }

    // ------------------------------------------------------------------ lecture, une fois par VBL

    /** À appeler au début de chaque VBL, avant les lectures ci-dessous. */
    void vbl() {
        for (int i = 0; i < held.length; i++) {
            latched[i] = latched[i] || held[i];
        }
    }

    /** À appeler à la fin de chaque VBL : les appuis brefs ont été vus. */
    void endVbl() {
        for (int i = 0; i < held.length; i++) {
            latched[i] = held[i];
            edge[i] = false;
        }
    }

    private static final float DEAD_ZONE = 0.3f;

    boolean forward() {
        return stickY > DEAD_ZONE;
    }

    boolean back() {
        return stickY < -DEAD_ZONE;
    }

    /**
     * Rotation du stick, de −1 à 1 au-delà de la zone morte : à fond, une fois et demie la
     * vitesse des flèches du clavier.
     */
    float turn() {
        float x = Math.abs(stickX);
        return x <= DEAD_ZONE ? 0 : Math.signum(stickX) * (x - DEAD_ZONE) / (1 - DEAD_ZONE);
    }

    boolean run() {
        return Math.abs(stickY) > 0.9f;
    }

    boolean fire() {
        return latched[Button.FIRE.ordinal()];
    }

    boolean action() {
        return latched[Button.ACTION.ordinal()];
    }

    boolean map() {
        return latched[Button.MAP.ordinal()];
    }

    /** Vrai une seule fois par appui. */
    boolean weaponPressed() {
        return edge[Button.WEAPON.ordinal()];
    }

    boolean menuPressed() {
        return edge[Button.MENU.ordinal()];
    }

    /** Rotation demandée depuis la dernière lecture, en pixels de la fenêtre. */
    float takeLookX() {
        float v = lookDx;
        lookDx = 0;
        return v;
    }

    float takeLookY() {
        float v = lookDy;
        lookDy = 0;
        return v;
    }

    float width() {
        return width;
    }
}
