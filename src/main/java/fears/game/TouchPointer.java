package fears.game;

import com.jme3.input.event.TouchEvent;
import com.jme3.renderer.Camera;
import fears.menu.Scene;

/**
 * Le pointeur des écrans du menu sur un écran tactile : le doigt pose le pointeur là où il
 * touche (au lieu de le pousser comme la souris) et tient lieu de bouton. Un toucher plus
 * bref qu'une VBL compte quand même pour un appui.
 */
final class TouchPointer {

    private boolean held;
    private boolean latched;

    void onTouch(TouchEvent event, ScreenView view, Camera cam, Scene scene) {
        if (view == null || scene == null || event.getPointerId() != 0) {
            return;
        }
        switch (event.getType()) {
            case DOWN -> {
                place(event, view, cam, scene);
                held = true;
                latched = true;
            }
            case MOVE -> {
                if (held) {
                    place(event, view, cam, scene);
                }
            }
            case UP -> held = false;
            default -> {
                return;
            }
        }
        event.setConsumed();
    }

    /** Appelé à chaque VBL : le doigt est-il posé (ou l'a-t-il été depuis la VBL précédente) ? */
    boolean fire() {
        boolean fire = latched || held;
        latched = held;
        return fire;
    }

    void release() {
        held = false;
        latched = false;
    }

    /** Fenêtre (y vers le haut) → pixels de l'écran Amiga affiché (y vers le bas). */
    private static void place(TouchEvent event, ScreenView view, Camera cam, Scene scene) {
        float[] r = view.rectangle(cam.getWidth(), cam.getHeight());
        double x = (event.getX() - r[0]) * scene.width() / r[2];
        double y = (r[1] + r[3] - event.getY()) * scene.height() / r[3];
        scene.placePointer(x, y);
    }
}
