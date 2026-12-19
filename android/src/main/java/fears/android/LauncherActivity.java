package fears.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import fears.game.Resources;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Premier lancement : l'APK ne contient aucune donnée du jeu. Les deux disquettes d'origine se
 * téléchargent depuis Amiga Museum, ou se choisissent (ADF, ou les zip qui les contiennent)
 * avec le sélecteur de fichiers d'Android ; elles sont copiées dans l'appli, extraites comme
 * sur PC, puis le jeu démarre. Les lancements suivants vont droit au jeu.
 */
public final class LauncherActivity extends Activity {

    private static final int PICK_DISKS = 1;

    private TextView message;
    private Button choose;
    private Button download;
    private ProgressBar progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Resources.ready(Resources.cacheDirectory())) {
            startGame();
            return;
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setBackgroundColor(Color.BLACK);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        // Android 15 affiche l'appli bord à bord : on garde le texte hors des barres du système.
        layout.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            }
            return insets;
        });

        message = new TextView(this);
        message.setTextColor(Color.rgb(230, 200, 160));
        message.setTextSize(18);
        message.setGravity(Gravity.CENTER);
        message.setText(WELCOME);
        layout.addView(message, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = pad;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        download = new Button(this);
        download.setText("Télécharger depuis Amiga Museum");
        download.setOnClickListener(v -> downloadDisks());
        row.addView(download);
        choose = new Button(this);
        choose.setText("Choisir mes disquettes");
        choose.setOnClickListener(v -> pickDisks());
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.leftMargin = pad;
        row.addView(choose, gap);
        layout.addView(row, params);

        progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        progress.setVisibility(ProgressBar.GONE);
        layout.addView(progress, params);

        setContentView(layout);
    }

    private static final String WELCOME = "Fears a besoin des deux disquettes du jeu d'origine"
            + " (Amiga, 1995).\n\nTéléchargez-les depuis Amiga Museum (1,7 Mo), ou choisissez vos"
            + " fichiers ADF ou zip (appui long sur le premier, puis le second).";

    private void downloadDisks() {
        busy("Téléchargement des disquettes depuis Amiga Museum…");
        new Thread(() -> {
            try {
                Path adf = new File(getFilesDir(), "adf").toPath();
                List<Path> disks = Resources.download(adf, percent -> runOnUiThread(() ->
                        message.setText("Téléchargement des disquettes depuis Amiga Museum… " + percent + " %")));
                extractThenPlay(disks, disks);
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> idle("Téléchargement impossible : " + e.getMessage()
                        + "\n\nVérifiez la connexion, ou choisissez vos propres disquettes."));
            }
        }, "telechargement").start();
    }

    private void pickDisks() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, PICK_DISKS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_DISKS || resultCode != RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                uris.add(clip.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        busy("Copie des disquettes…");
        new Thread(() -> install(uris), "extraction").start();
    }

    /** Copie les fichiers choisis (cumulés avec ceux d'un choix précédent), puis extrait. */
    private void install(List<Uri> uris) {
        try {
            Path adf = new File(getFilesDir(), "adf").toPath();
            Files.createDirectories(adf);
            for (Uri uri : uris) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in != null) {
                        Files.copy(in, adf.resolve(displayName(uri)), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            List<Path> files = new ArrayList<>();
            try (var list = Files.list(adf)) {
                list.forEach(files::add);
            }
            List<Path> disks = Resources.disksAmong(files);
            if (disks.isEmpty()) {
                runOnUiThread(() -> idle("Il faut les deux disquettes : " + files.size()
                        + " fichier(s) reconnu(s) pour l'instant. Choisissez celle qui manque."));
                return;
            }
            extractThenPlay(disks, files);
        } catch (IOException | RuntimeException e) {
            runOnUiThread(() -> idle("Ces fichiers ne conviennent pas : " + e.getMessage()
                    + "\n\nChoisissez les deux disquettes de Fears."));
        }
    }

    /** Extrait les disquettes, efface les copies, puis lance le jeu. */
    private void extractThenPlay(List<Path> disks, List<Path> copies) throws IOException {
        runOnUiThread(() -> message.setText("Extraction des ressources du jeu…\n(une minute au plus)"));
        Resources.extract(disks, Resources.cacheDirectory());
        for (Path file : copies) {
            Files.deleteIfExists(file);
        }
        runOnUiThread(this::startGame);
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null) {
                    return name.replace('/', '_');
                }
            }
        }
        return "disquette-" + Math.abs(uri.hashCode());
    }

    private void busy(String text) {
        message.setText(text);
        choose.setEnabled(false);
        download.setEnabled(false);
        progress.setVisibility(ProgressBar.VISIBLE);
    }

    private void idle(String text) {
        message.setText(text);
        choose.setEnabled(true);
        download.setEnabled(true);
        progress.setVisibility(ProgressBar.GONE);
    }

    private void startGame() {
        // les extras suivent (essais : adb shell am start … --es fears.niveau 3)
        Intent game = new Intent(this, FearsActivity.class);
        if (getIntent().getExtras() != null) {
            game.putExtras(getIntent().getExtras());
        }
        startActivity(game);
        finish();
    }
}
