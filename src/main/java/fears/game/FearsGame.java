package fears.game;

import fr.eloane.kit.display.DisplaySettings;
import fr.eloane.kit.display.Frame;
import fr.eloane.kit.display.Gl;
import fr.eloane.kit.display.GlGame;
import fr.eloane.kit.display.Mouse;
import fr.eloane.kit.display.Pad;

import fears.audio.Mixer;
import fears.menu.FrontEnd;
import fears.menu.MenuAction;
import fears.menu.MenuAssets;
import fears.menu.Scene;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Le jeu dans la fenêtre du kit (PC) ou son écran de jeu (Android) : les écrans d'avant le jeu
 * (intro, présentation, menu), les écrans fixes entre deux niveaux, et les niveaux en 3D, à
 * 50 Hz. Les écrans fixes sont des images 640×512 ; les niveaux sont dessinés avec OpenGL
 * ({@link LevelView}), à la résolution de la 3D choisie.
 *
 * <p>{@code -Dfears.niveau=N} lance directement le niveau N, sans passer par le menu ;
 * {@code -Dfears.intro=off} passe l'intro de démarrage.
 */
public final class FearsGame implements GlGame {

    /** L'image des écrans fixes : 640×512, la surface du jeu pour le kit. */
    public static final int WIDTH = 640;
    public static final int HEIGHT = 512;

    /** Touches propres au PC, pour {@link #key}. */
    public static final int KEY_F1 = 1;
    public static final int KEY_WEAPON_1 = 11;

    /** Un écran fixe et le test de sa fin. */
    private record Step(Scene scene, BooleanSupplier finished) {
    }

    private final Path resources;
    private final Mixer mixer;
    private final Runnable quit;
    private final MenuAssets assets;
    private final FrontEnd frontEnd;
    private final MusicPlayer music;
    private final LevelView levelView = new LevelView();
    private final Controls controls = new Controls();
    private final int[] picture = new int[WIDTH * HEIGHT];
    private final Frame frame = new Frame(picture, WIDTH, HEIGHT);
    /** Ce qui change d'écran, fait après la VBL en cours. */
    private final List<Runnable> later = new ArrayList<>();

    private boolean inFrontEnd = true;
    private final Deque<Step> interlude = new ArrayDeque<>();
    private Runnable afterInterlude;
    private GameState gameState;
    /** Le bouton encore tenu ne doit pas valider l'écran suivant. */
    private boolean fireLatched;

    /** Difficulté de la partie en cours : celle du menu, ou celle de la partie chargée. */
    private int difficulty = 1;
    /** Réglages d'affichage de la partie en cours : ils passent d'un niveau à l'autre. */
    private fears.menu.MenuOptions display;
    /** Les stats de la partie en cours, transmises d'un niveau au suivant. */
    private fears.engine.Stats session;

    private Mouse mouse;
    /** Android : un glissé sur l'image tourne et lève le regard (comptes de souris par pixel), 0 sinon. */
    private double dragLook;
    private Consumer<Boolean> grab = on -> { };
    private double pointerX = -1;
    private double pointerY = -1;
    private volatile int functionKey = -1;
    private volatile int weaponKey = -1;
    private volatile boolean backRequested;
    private long lastStep = System.nanoTime();

    /**
     * @param resources les ressources extraites des disquettes
     * @param mixer     le son, déjà lancé
     * @param quit      quitter le jeu (Échap au menu)
     */
    public FearsGame(Path resources, Mixer mixer, Runnable quit) throws IOException {
        this.resources = resources;
        this.mixer = mixer;
        this.quit = quit;
        assets = MenuAssets.load(resources);
        music = new MusicPlayer(mixer);
        Path module = menuModule();
        if (module != null) {
            music.load(module);
        } else {
            System.err.println("AVERTISSEMENT : musique du menu introuvable dans " + resources.resolve("music"));
        }
        boolean boot = !"off".equals(System.getProperty("fears.intro"));
        frontEnd = new FrontEnd(assets, boot);
        frontEnd.tick();
        String direct = System.getProperty("fears.niveau");
        if (direct != null) {
            session = new fears.engine.Stats();
            startGame(Integer.parseInt(direct));
        }
    }

    /**
     * Les réglages du kit, ceux de la fenêtre ou de l'écran de jeu : la résolution de la 3D est
     * aussi proposée sur la page OPTIONS du jeu.
     */
    public void settings(DisplaySettings settings) {
        frontEnd.menu().portOption(() -> "3D " + settings.render3d().name().replace("SCREEN", "SCREEN RES"),
                () -> {
                    DisplaySettings.Render3D[] all = DisplaySettings.Render3D.values();
                    settings.render3d(all[(settings.render3d().ordinal() + 1) % all.length]);
                    settings.save();
                });
    }

    /** PC : la souris (pointeur des menus, regard en jeu) et la capture du pointeur en jeu. */
    public void mouse(Mouse m, Consumer<Boolean> grabber) {
        mouse = m;
        grab = grabber;
        grab.accept(gameState != null);
    }

    /**
     * Android : les touchers sur l'image ({@code GameScreen.mouse()}). Dans les menus, toucher
     * une ligne la choisit ; en jeu, glisser tourne et lève le regard.
     *
     * @param countsPerPixel comptes de souris (1/6° de rotation) par pixel d'écran glissé
     */
    public void touch(Mouse m, double countsPerPixel) {
        mouse = m;
        dragLook = countsPerPixel;
    }

    /**
     * PC : F1 à F7 ({@code KEY_F1 + n}) et 1 à 6 ({@code KEY_WEAPON_1 + n}), tenues ou relâchées.
     */
    public void key(int code, boolean pressed) {
        if (code >= KEY_F1 && code < KEY_F1 + 7) {
            if (pressed) {
                functionKey = code - KEY_F1 + 1;
            } else if (functionKey == code - KEY_F1 + 1) {
                functionKey = -1;
            }
        } else if (code >= KEY_WEAPON_1 && code < KEY_WEAPON_1 + 6 && pressed) {
            weaponKey = code - KEY_WEAPON_1;
        }
    }

    /** Android : le bouton retour, comme Échap (le jeu ramène au menu, le menu quitte). */
    public void back() {
        backRequested = true;
    }

    // ------------------------------------------------------------------ Game

    @Override
    public void step(Pad pad) {
        lastStep = System.nanoTime();
        controls.fromPad(pad);
        if (backRequested) {
            backRequested = false;
            controls.menuPressed = true;
        }
        controls.functionKey = functionKey;
        controls.weapon = weaponKey;
        weaponKey = -1;
        controls.mouseDx = 0;
        controls.mouseDy = 0;
        controls.centerLook = false;
        if (mouse != null) {
            double[] d = mouse.takeMotion();
            if (mouse.captured()) {
                controls.mouseDx = d[0];
                controls.mouseDy = d[1];
            } else if (dragLook > 0 && gameState != null) {
                controls.mouseDx = d[0] * dragLook;
                controls.mouseDy = d[1] * dragLook;
            }
            controls.centerLook = mouse.held(Mouse.MIDDLE);
            if (gameState == null) {
                // menus et écrans fixes : le clic (ou le toucher) choisit
                controls.fire |= mouse.held(Mouse.LEFT);
            }
        }
        if (fireLatched) {
            if (controls.fire) {
                controls.fire = false;
            } else {
                fireLatched = false;
            }
        }
        if (gameState != null) {
            gameState.vbl(controls);
        } else if (!interlude.isEmpty()) {
            interludeStep();
        } else if (inFrontEnd) {
            frontEndStep();
        }
        while (!later.isEmpty()) {
            List<Runnable> now = new ArrayList<>(later);
            later.clear();
            now.forEach(Runnable::run);
        }
    }

    @Override
    public boolean scene() {
        return gameState != null && !gameState.mapOpen();
    }

    @Override
    public Frame frame() {
        if (gameState != null) {
            if (gameState.mapOpen()) {
                scale(gameState.mapImage(), fears.engine.AutoMap.WIDTH, fears.engine.AutoMap.HEIGHT);
            }
            return frame;
        }
        Scene s = currentScene();
        if (s != null) {
            scale(s.frame(), s.width(), s.height());
        }
        return frame;
    }

    @Override
    public void glInit(Gl gl) {
        levelView.glInit(gl);
    }

    @Override
    public void render(Gl gl, int width, int height, DisplaySettings.Render3D mode) {
        double t = Math.min(1.0, (System.nanoTime() - lastStep) / 20e6);
        levelView.render(gl, width, height, mode, t);
    }

    @Override
    public void close() {
        if (gameState != null) {
            gameState.stop();
        }
        mixer.close();
    }

    // ------------------------------------------------------------------ écrans fixes

    private Scene currentScene() {
        if (!interlude.isEmpty()) {
            return interlude.peek().scene();
        }
        return inFrontEnd ? frontEnd.scene() : null;
    }

    /** Une image d'écran fixe, agrandie aux pixels près dans l'image 640×512. */
    private void scale(int[] src, int w, int h) {
        for (int y = 0; y < HEIGHT; y++) {
            int sy = y * h / HEIGHT;
            int row = sy * w;
            int out = y * WIDTH;
            for (int x = 0; x < WIDTH; x++) {
                picture[out + x] = src[row + x * w / WIDTH] & 0xFFFFFF;
            }
        }
    }

    /** Souris : le pointeur des menus suit le curseur sur l'image. */
    private void pointer(Scene scene) {
        if (mouse == null || !mouse.inside()) {
            return;
        }
        double x = mouse.x();
        double y = mouse.y();
        if (x != pointerX || y != pointerY) {
            pointerX = x;
            pointerY = y;
            scene.placePointer(x * scene.width() / WIDTH, y * scene.height() / HEIGHT);
        }
    }

    private void frontEndStep() {
        Scene scene = frontEnd.scene();
        pointer(scene);
        scene.setJoystick(controls.forward, controls.back, controls.left, controls.right);
        scene.setFire(controls.fire || controls.activate);
        frontEnd.tick();
        if (frontEnd.musicPlaying()) {
            music.play();
        }
        music.setVolume(frontEnd.musicVolume());
        MenuAction action = frontEnd.takeAction();
        if (action != null) {
            switch (action) {
                case START_GAME -> later.add(this::newGame);
                case LOAD_GAME -> later.add(this::loadGame);
                default -> {
                    // CREDITS : la présentation en tient lieu ; le reste n'est pas porté.
                }
            }
        }
        if (controls.menuPressed) {
            quit.run();
        }
    }

    private void interludeStep() {
        Step step = interlude.peek();
        pointer(step.scene());
        step.scene().setJoystick(controls.forward, controls.back, controls.left, controls.right);
        step.scene().setFire(controls.fire || controls.activate);
        step.scene().tick();
        if (step.finished().getAsBoolean()) {
            interlude.poll();
            fireLatched = true;
            if (interlude.isEmpty()) {
                Runnable then = afterInterlude;
                afterInterlude = null;
                later.add(then);
            }
        }
    }

    /** Joue une suite d'écrans fixes, puis enchaîne. */
    private void play(Runnable then, Step... steps) {
        leaveFrontEnd();
        interlude.clear();
        interlude.addAll(List.of(steps));
        afterInterlude = then;
    }

    private void leaveFrontEnd() {
        if (inFrontEnd) {
            inFrontEnd = false;
            music.stop();
        }
    }

    // ------------------------------------------------------------------ la partie

    /** Les sauvegardes, à côté du cache des ressources : {@code ~/.fears/sauvegardes}. */
    private Path saves() {
        String configured = System.getProperty("fears.sauvegardes");
        return configured != null ? Path.of(configured)
                : Resources.cacheDirectory().getParent().resolve("sauvegardes");
    }

    /** START GAME : une nouvelle partie au niveau 1, avec les réglages de la page OPTIONS. */
    private void newGame() {
        session = new fears.engine.Stats();
        difficulty = frontEnd.menu().options().difficulty();
        display = frontEnd.menu().options();
        startGame(1);
    }

    /** LOAD GAME ({@code L014524}) : choix d'un emplacement, puis reprise à son niveau. */
    private void loadGame() {
        fears.menu.SlotScreen slots = new fears.menu.SlotScreen(assets, saves(), false);
        play(() -> {
            int chosen = slots.chosen();
            if (chosen < 0 || chosen >= fears.engine.SaveGame.SLOTS) {
                backToFrontEnd();
                return;
            }
            fears.engine.SaveGame save = slots.slot(chosen);
            session = save.toStats();
            difficulty = save.difficulty();
            fears.menu.MenuOptions menu = frontEnd.menu().options();
            display = new fears.menu.MenuOptions(save.wallsOff(), save.ceilingOff(), save.dithering(),
                    save.screenSize(), menu.walkEffect(), save.difficulty(), menu.modemMaze(), menu.alienHero());
            frontEnd.menu().applyOptions(display);
            System.out.printf("Partie %d chargee : niveau %d, score %d%n", chosen + 1, save.level() + 1, save.score());
            startGame(save.level() + 1);
        }, new Step(slots, slots::finished));
    }

    /** Un niveau de la partie en cours. */
    private void startGame(int level) {
        leaveFrontEnd();
        interlude.clear();
        endLevel();
        fears.menu.MenuOptions menu = display != null ? display : frontEnd.menu().options();
        fears.menu.MenuOptions options = new fears.menu.MenuOptions(menu.wallsOff(), menu.ceilingOff(),
                menu.dithering(), menu.screenSize(), menu.walkEffect(), difficulty, menu.modemMaze(),
                menu.alienHero());
        try {
            gameState = new GameState(resources, level, options, session, mixer,
                    () -> later.add(this::backToFrontEnd), result -> later.add(() -> levelFinished(result)));
        } catch (IOException e) {
            System.err.println("ERREUR : niveau " + level + " illisible : " + e.getMessage());
            backToFrontEnd();
            return;
        }
        gameState.setOnGameOver(() -> later.add(this::gameOver));
        gameState.start();
        levelView.show(gameState);
        fireLatched = true;
        grab.accept(true);
    }

    /** Le niveau en cours s'arrête : ses réglages d'affichage reviennent à la partie. */
    private void endLevel() {
        if (gameState != null) {
            display = gameState.displayOptions();
            gameState.stop();
            gameState = null;
            levelView.show(null);
            grab.accept(false);
        }
    }

    /** Plus de vie ({@code L011b96} → {@code L012cfc}) : l'écran de game over, puis le menu. */
    private void gameOver() {
        endLevel();
        frontEnd.menu().applyOptions(display);
        session = null;
        try {
            fears.menu.GameOverScreen screen = new fears.menu.GameOverScreen(resources);
            MusicPlayer deadEnd = new MusicPlayer(mixer);
            deadEnd.load(resources.resolve("gameover").resolve("dead_end.mod"));
            deadEnd.play();
            play(() -> {
                deadEnd.stop();
                backToFrontEnd();
            }, new Step(screen, screen::finished));
        } catch (IOException e) {
            System.err.println("AVERTISSEMENT : ecran de game over illisible : " + e.getMessage());
            backToFrontEnd();
        }
    }

    /**
     * Sortie atteinte ({@code L011b7a}) : score, écran des statistiques, sauvegarde si elle est
     * demandée ({@code L014444}), puis le château pendant le « chargement » du niveau suivant ;
     * après le trentième, la séquence de fin.
     */
    private void levelFinished(fears.engine.LevelResult result) {
        int level = result.level();
        session.endLevel(result);
        System.out.printf("Niveau %d termine : aliens %d/%d, secrets %d/%d, tresors %d/%d, score %d%n",
                level, result.aliensKilled(), result.aliensTotal(), result.secretsFound(),
                result.secretsTotal(), result.goldTaken(), result.goldTotal(), session.score());
        endLevel();
        fears.menu.StatsScreen stats = new fears.menu.StatsScreen(assets, result,
                session.totalTime(), session.score());
        play(() -> {
            if (level >= 30) {
                theEnd();
            } else if (stats.saveRequested()) {
                saveThenContinue(level, result);
            } else {
                castleThenLevel(level + 1);
            }
        }, new Step(stats, stats::finished));
    }

    /** Après le niveau 30 : la séquence de fin (d2_0a9a00) sur le module « fin », puis le menu. */
    private void theEnd() {
        session = null;
        try {
            fears.menu.EndSequence end = new fears.menu.EndSequence(assets, resources);
            MusicPlayer endMusic = new MusicPlayer(mixer);
            endMusic.load(resources.resolve("fin").resolve("fin.mod"));
            endMusic.play();
            play(() -> {
                endMusic.stop();
                backToFrontEnd();
            }, new Step(end, end::finished));
        } catch (IOException e) {
            System.err.println("AVERTISSEMENT : sequence de fin illisible : " + e.getMessage());
            backToFrontEnd();
        }
    }

    /** SAVE GAME : choix d'un emplacement, écriture, puis le niveau suivant. */
    private void saveThenContinue(int level, fears.engine.LevelResult result) {
        fears.menu.SlotScreen slots = new fears.menu.SlotScreen(assets, saves(), true);
        play(() -> {
            int chosen = slots.chosen();
            if (chosen >= 0 && chosen < fears.engine.SaveGame.SLOTS) {
                try {
                    // Le niveau suivant, compté de 0 comme L011cc8 + 1.
                    fears.engine.SaveGame.of(session, level, result.time(), difficulty, display.wallsOff(),
                            display.ceilingOff(), display.dithering(), display.screenSize()).write(saves(), chosen);
                    System.out.println("Partie sauvegardee dans l'emplacement " + (chosen + 1));
                } catch (IOException e) {
                    System.err.println("AVERTISSEMENT : sauvegarde impossible : " + e.getMessage());
                }
            }
            castleThenLevel(level + 1);
        }, new Step(slots, slots::finished));
    }

    private void castleThenLevel(int next) {
        try {
            fears.menu.CastleScreen castle = new fears.menu.CastleScreen(assets, resources, next);
            play(() -> startGame(next), new Step(castle, castle::finished));
        } catch (IOException e) {
            System.err.println("AVERTISSEMENT : ecran du chateau illisible : " + e.getMessage());
            startGame(next);
        }
    }

    /** Retour du jeu : la boucle du menu reprend à la présentation, avec les réglages du jeu. */
    private void backToFrontEnd() {
        endLevel();
        if (display != null) {
            frontEnd.menu().applyOptions(display);
        }
        interlude.clear();
        inFrontEnd = true;
        fireLatched = true;
    }

    private Path menuModule() {
        try (Stream<Path> files = Files.list(resources.resolve("music"))) {
            return files.filter(p -> p.getFileName().toString().endsWith("_menu.mod"))
                    .findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }
}
