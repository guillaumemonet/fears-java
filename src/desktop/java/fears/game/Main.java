package fears.game;

import static org.lwjgl.glfw.GLFW.*;

import fears.audio.JavaSoundOut;
import fears.audio.Mixer;
import fr.eloane.kit.display.Button;
import fr.eloane.kit.display.Geometry;
import fr.eloane.kit.display.Mouse;
import fr.eloane.kit.display.desktop.KitWindow;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Point d'entrée du jeu sur PC : la fenêtre du kit (plein écran F11, rendus F12, résolution de
 * la 3D F10, manettes), le son par Java Sound.
 *
 * <p>Les ressources viennent des disquettes d'origine, extraites au premier lancement (voir
 * {@link Resources}) : {@code gradle run -Dfears.adf=<répertoire des ADF>}.
 *
 * <p>Clavier : flèches ou Z/S (W/S) avancer et reculer, flèches gauche/droite tourner, Q/D (A/D)
 * pas de côté, Maj courir, Ctrl tirer, Espace ouvrir, 1 à 6 l'arme, E l'arme suivante, TAB la
 * carte, F1 à F7 l'affichage, Échap le menu. Souris (capturée au premier clic) : tourner et
 * regarder, bouton gauche tirer, droit avancer, milieu recentrer le regard.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        Path resources;
        try {
            resources = Resources.obtain(Main::askForDisks);
        } catch (IOException e) {
            System.err.println("ERREUR : " + e.getMessage());
            if (!java.awt.GraphicsEnvironment.isHeadless()) {
                javax.swing.JOptionPane.showMessageDialog(null, e.getMessage(), "Fears",
                        javax.swing.JOptionPane.ERROR_MESSAGE);
            }
            System.exit(1);
            return;
        }
        System.out.println("Ressources : " + resources);

        KitWindow window = KitWindow.open("Fears", "fears", new Geometry(FearsGame.WIDTH, FearsGame.HEIGHT, 2));
        window.bind(GLFW_KEY_W, Button.UP).bind(GLFW_KEY_Z, Button.UP)
                .bind(GLFW_KEY_S, Button.DOWN)
                .bind(GLFW_KEY_A, Button.L).bind(GLFW_KEY_Q, Button.L)
                .bind(GLFW_KEY_D, Button.R)
                .bind(GLFW_KEY_LEFT_SHIFT, Button.SELECT).bind(GLFW_KEY_RIGHT_SHIFT, Button.SELECT)
                .bind(GLFW_KEY_SPACE, Button.FIRE2)
                .bind(GLFW_KEY_ENTER, Button.FIRE).bind(GLFW_KEY_KP_ENTER, Button.FIRE)
                .bind(GLFW_KEY_E, Button.X)
                .bind(GLFW_KEY_TAB, Button.Y)
                .bind(GLFW_KEY_ESCAPE, Button.START)
                .bindMouse(Mouse.LEFT, Button.FIRE)
                .bindMouse(Mouse.RIGHT, Button.UP);
        Mixer mixer = new Mixer();
        mixer.start(new JavaSoundOut());
        FearsGame game;
        try {
            game = new FearsGame(resources, mixer, window::close);
        } catch (IOException e) {
            System.err.println("ERREUR : ressources du menu illisibles : " + e.getMessage());
            System.err.println("Supprimez " + resources + " pour forcer une nouvelle extraction.");
            mixer.close();
            window.close();
            System.exit(1);
            return;
        }
        game.settings(window.settings());
        game.mouse(window.mouse(), window::grabMouse);
        window.onKey((key, scancode, pressed, mods) -> {
            if (key >= GLFW_KEY_F1 && key <= GLFW_KEY_F7) {
                game.key(FearsGame.KEY_F1 + key - GLFW_KEY_F1, pressed);
            } else if (key >= GLFW_KEY_1 && key <= GLFW_KEY_6) {
                game.key(FearsGame.KEY_WEAPON_1 + key - GLFW_KEY_1, pressed);
            }
        });
        window.run(game);
    }

    /**
     * Le paquet autonome n'a pas de console : s'il ne trouve pas les disquettes, il demande où
     * elles sont, puis range leur dossier dans ~/.fears/adf.txt pour ne plus le redemander.
     */
    private static List<Path> askForDisks() {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            return List.of();
        }
        Object[] choices = {"Télécharger depuis Amiga Museum", "Choisir mes disquettes", "Quitter"};
        int choice = javax.swing.JOptionPane.showOptionDialog(null,
                "Fears a besoin des deux disquettes du jeu d'origine (Amiga, 1995).\n"
                        + "Elles peuvent être téléchargées depuis Amiga Museum (1,7 Mo),\n"
                        + "ou lues dans un dossier qui contient vos ADF ou leurs zip.",
                "Fears", javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.QUESTION_MESSAGE,
                null, choices, choices[0]);
        if (choice == 0) {
            Path adf = Resources.cacheDirectory().getParent().resolve("adf");
            try {
                System.out.println("Telechargement des disquettes depuis Amiga Museum dans " + adf);
                return Resources.download(adf, percent -> { });
            } catch (IOException e) {
                javax.swing.JOptionPane.showMessageDialog(null, "Téléchargement impossible : " + e.getMessage(),
                        "Fears", javax.swing.JOptionPane.ERROR_MESSAGE);
                return List.of();
            }
        }
        if (choice != 1) {
            return List.of();
        }
        javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
        chooser.setDialogTitle("Fears : dossier des deux disquettes (ADF ou zip)");
        chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(null) != javax.swing.JFileChooser.APPROVE_OPTION) {
            return List.of();
        }
        Path chosen = chooser.getSelectedFile().toPath();
        try {
            List<Path> disks = Resources.disksIn(chosen);
            if (!disks.isEmpty()) {
                Resources.rememberDiskDirectory(chosen);
            }
            return disks;
        } catch (IOException e) {
            System.err.println("ERREUR : " + e.getMessage());
            return List.of();
        }
    }
}
