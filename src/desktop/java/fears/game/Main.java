package fears.game;

import com.jme3.system.AppSettings;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Point d'entrée du jeu.
 *
 * <p>Les ressources viennent des disquettes d'origine, extraites au premier lancement (voir
 * {@link Resources}) : {@code gradle run -Dfears.adf=<répertoire des ADF>}.
 */
public final class Main {

    /** Taille de fenêtre par défaut : l'écran 640×512 (lignes doublées) agrandi d'une moitié. */
    private static final int WIDTH = 960;
    private static final int HEIGHT = 768;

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
        System.out.println("Menu : souris ou fleches pour viser, clic gauche / Entree / Espace pour choisir,"
                + " Echap pour quitter");

        AppSettings settings = new AppSettings(true);
        settings.setTitle("Fears");
        settings.setResolution(WIDTH, HEIGHT);
        settings.setResizable(true);
        settings.setVSync(true);
        settings.setGammaCorrection(false);

        FearsApp app = new FearsApp(resources);
        app.setSettings(settings);
        app.setShowSettings(false);
        app.start();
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
