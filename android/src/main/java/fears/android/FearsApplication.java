package fears.android;

import android.app.Application;

import java.io.File;

/**
 * Range le cache des ressources et les sauvegardes dans le stockage privé de l'appli, avant
 * toute activité : le code commun les cherche dans {@code fears.ressources} et
 * {@code fears.sauvegardes}, comme les options {@code -D} du jeu PC.
 */
public final class FearsApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        File root = getFilesDir();
        System.setProperty("fears.ressources", new File(root, "ressources").getAbsolutePath());
        System.setProperty("fears.sauvegardes", new File(root, "sauvegardes").getAbsolutePath());
    }
}
