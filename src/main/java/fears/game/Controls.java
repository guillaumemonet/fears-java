package fears.game;

import fr.eloane.kit.display.Button;
import fr.eloane.kit.display.Pad;

/**
 * Les commandes d'une VBL, quelle que soit leur source : clavier, souris, manette ou pad tactile
 * (tous passent par le {@link Pad} du kit), plus les touches propres au PC.
 *
 * <p>Pad : haut/bas avancer et reculer, gauche/droite tourner, L/R pas de côté, FIRE tirer,
 * FIRE2 ouvrir (Espace), X arme suivante, Y carte (TAB), SELECT courir (Maj), START menu (Échap).
 */
final class Controls {

    boolean forward;
    boolean back;
    boolean left;
    boolean right;
    boolean strafeLeft;
    boolean strafeRight;
    boolean run;
    boolean fire;
    boolean activate;
    boolean map;
    /** Pressés pendant cette VBL. */
    boolean menuPressed;
    boolean nextWeaponPressed;
    /** Touche F tenue (1 à 7), ou −1. */
    int functionKey = -1;
    /** Arme choisie au clavier (0 à 5) pendant cette VBL, ou −1. */
    int weapon = -1;
    /** Souris : déplacement depuis la VBL précédente, en pixels de l'écran (y vers le bas). */
    double mouseDx;
    double mouseDy;
    boolean centerLook;

    void fromPad(Pad pad) {
        forward = pad.up();
        back = pad.down();
        left = pad.left();
        right = pad.right();
        strafeLeft = pad.held(Button.L);
        strafeRight = pad.held(Button.R);
        run = pad.held(Button.SELECT);
        fire = pad.fire();
        activate = pad.held(Button.FIRE2);
        map = pad.held(Button.Y);
        menuPressed = pad.pressed(Button.START);
        nextWeaponPressed = pad.pressed(Button.X);
    }
}
