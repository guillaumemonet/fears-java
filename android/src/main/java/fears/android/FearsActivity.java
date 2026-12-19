package fears.android;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import fears.audio.Mixer;
import fears.game.FearsGame;
import fears.game.Resources;
import fr.eloane.kit.display.Button;
import fr.eloane.kit.display.Geometry;
import fr.eloane.kit.display.TouchKey;
import fr.eloane.kit.display.android.GameScreen;

import java.io.IOException;
import java.util.List;

/**
 * Le jeu : l'écran de jeu du kit ({@link GameScreen}) — image et rendus, 3D à la résolution
 * choisie, pad tactile habillé, manettes, écran « Options » en jeu —, plein écran, en paysage.
 *
 * <p>Pad tactile : la croix (ou le stick) avance, recule et tourne ; FIRE tire et valide les
 * menus ; OPEN ouvre portes et interrupteurs ; WEAPON passe à l'arme suivante ; RUN fait courir ;
 * MAP en haut à gauche ; MENU en haut à droite ramène au menu. Retour : pareil.
 */
public final class FearsActivity extends Activity {

    private static final List<TouchKey> TOUCH = List.of(
            TouchKey.action(Button.FIRE, "FIRE"),
            TouchKey.action(Button.FIRE2, "OPEN"),
            TouchKey.action(Button.X, "WEAPON"),
            TouchKey.action(Button.SELECT, "RUN"),
            TouchKey.top(Button.Y, "MAP", TouchKey.Place.TOP_LEFT),
            TouchKey.top(Button.START, "MENU", TouchKey.Place.TOP_RIGHT));

    private GameScreen screen;
    private FearsGame game;
    private final TrackOut sound = new TrackOut();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        // essais : les options -D du jeu PC passent en extras (fears.niveau, fears.intro…)
        Bundle extras = getIntent().getExtras();
        if (extras != null) {
            for (String key : extras.keySet()) {
                if (key.startsWith("fears.") && extras.get(key) != null) {
                    System.setProperty(key, String.valueOf(extras.get(key)));
                }
            }
        }
        Mixer mixer = new Mixer();
        mixer.start(sound);
        Geometry geometry = new Geometry(FearsGame.WIDTH, FearsGame.HEIGHT, 2);
        try {
            game = new FearsGame(Resources.cacheDirectory(), mixer, () -> runOnUiThread(this::finishAndRemoveTask));
        } catch (IOException e) {
            Log.e("fears", "ressources du menu illisibles", e);
            mixer.close();
            finish();
            return;
        }
        screen = new GameScreen(this, game, geometry, TOUCH);
        // les réglages de l'écran de jeu : le jeu propose aussi la résolution de la 3D (page OPTIONS)
        game.settings(screen.settings());
        // toucher l'image : choisir dans les menus ; la glisser en jeu : un quart de tour par
        // demi-largeur d'écran, comme les commandes tactiles d'avant
        game.touch(screen.mouse(), 540.0 / (getResources().getDisplayMetrics().widthPixels / 2.0));
        // clavier physique : Espace ouvre, Entrée tire, W/S avancent et reculent, A/D pas de côté
        screen.input().bind(KeyEvent.KEYCODE_SPACE, Button.FIRE2).bind(KeyEvent.KEYCODE_ENTER, Button.FIRE)
                .bind(KeyEvent.KEYCODE_W, Button.UP).bind(KeyEvent.KEYCODE_S, Button.DOWN)
                .bind(KeyEvent.KEYCODE_A, Button.L).bind(KeyEvent.KEYCODE_D, Button.R)
                .bind(KeyEvent.KEYCODE_TAB, Button.Y).bind(KeyEvent.KEYCODE_E, Button.X)
                .bind(KeyEvent.KEYCODE_ESCAPE, Button.START);
        setContentView(screen.view());
        hideSystemBars();
    }

    @Override
    protected void onPause() {
        if (screen != null) {
            screen.onPause();
        }
        sound.pause(true);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        sound.pause(false);
        if (screen != null) {
            screen.onResume();
        }
        hideSystemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemBars();
        }
    }

    /** Retour : referme les options s'il y en a, sinon comme MENU (le jeu → le menu → quitter). */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (screen != null && screen.onBack()) {
            return;
        }
        if (game != null) {
            game.back();
        } else {
            finishAndRemoveTask();
        }
    }

    /** Options ouvertes : tout va à leur écran ; sinon directions, tir et boutons vont au pad du kit. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (screen == null) {
            return super.dispatchKeyEvent(e);
        }
        if (screen.optionsOpen()) {
            return screen.onKey(e);
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            return super.dispatchKeyEvent(e);
        }
        return screen.onKey(e) || super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return screen != null && screen.onMotion(e) || super.dispatchGenericMotionEvent(e);
    }

    /** Barres d'état et de navigation cachées ; un glissé depuis le bord les rappelle un instant. */
    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
