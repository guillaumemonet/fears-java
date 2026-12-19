package fears.game;

import fears.audio.Mixer;
import fears.engine.Aliens;
import fears.engine.Doors;
import fears.engine.EngineData;
import fears.engine.Hud;
import fears.engine.LevelMesh;
import fears.engine.Player;
import fears.engine.Stats;
import fears.engine.Trig;
import fears.engine.Weapons;
import fears.engine.World;
import fears.extract.Level;
import fears.extract.LevelCatalog;
import fears.menu.LinkedImage;
import fears.menu.MenuOptions;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Un niveau : la géométrie tirée de la grille, le joueur, les aliens, les portes et le HUD,
 * portés du moteur, à 50 Hz. Le dessin est fait par {@link LevelView}.
 *
 * <p>Commandes ({@link Controls}) : avancer, reculer, tourner, pas de côté, courir, tirer, 1 à 6
 * pour l'arme, ouvrir une porte ou un interrupteur, la carte, F1 à F7 pour l'affichage ; le menu
 * rend la main au menu, la sortie du niveau mène au suivant.
 */
final class GameState {

    /** Champ de vision vertical par défaut, en degrés ({@code -Dfears.fov}). */
    static final float DEFAULT_FOV = 50f;
    static final float FOV = Float.parseFloat(System.getProperty("fears.fov", String.valueOf(DEFAULT_FOV)));

    /** Une surface du niveau prête à dessiner : quelle image, quel ombrage, quel défilement. */
    record Material(String texture, float shadeStart, float shadeStep, float shadeAmount, float scrollV) {
    }

    /** Un panneau tourné vers le joueur : centre, taille (cases), image. */
    record Sprite(String texture, float x, float y, float z, float width, float height, boolean translucent) {
    }

    private final Path resources;
    private final int levelNumber;
    private final MenuOptions options;
    private final Mixer mixer;
    /** Réglages d'affichage modifiables en jeu (F1 à F7), rendus au menu à la sortie. */
    private boolean wallsOff;
    private boolean ceilingOff;
    private boolean dithering;
    private int screenSize;
    /** Anti-rebond des touches F (10 VBL pour F1-F3, 20 pour F4-F7). */
    private int keyDelay;
    private final Runnable onQuit;
    /**
     * Vue libre (liberté du portage) : la souris lève et baisse le regard. L'original a un
     * horizon fixe ; la visée du jeu reste horizontale, au centre de l'écran.
     * {@code -Dfears.vuelibre=off} la désactive, le bouton du milieu recentre.
     */
    private static final boolean FREE_LOOK = !"off".equals(System.getProperty("fears.vuelibre"));
    private static final double MAX_PITCH = 45;
    private double pitch;
    private double previousPitch;
    private Runnable onGameOver = () -> { };
    private final Consumer<fears.engine.LevelResult> onFinished;
    /** Comptes au chargement (L0155a4) et durée du niveau en VBL (L015ed8). */
    private int aliensTotal;
    private int secretsTotal;
    private int goldTotal;
    private int levelTime;

    private World world;
    private Player player;
    private Doors doors;
    private EngineData data;
    private EngineSounds sounds;
    /** Ambiances des murs (voies 2 et 3), ou null si le fichier de murs manque. */
    private AmbienceSound ambience;
    private Aliens aliens;
    /** Le boss du niveau 30, ou null. */
    private fears.engine.Boss boss;
    /** La carte (TAB) : cases vues, et son image quand elle est ouverte. */
    private fears.engine.AutoMap automap;
    private boolean mapOpen;
    private boolean tab;
    /** Toutes les touches de sortie ont été relâchées depuis l'ouverture (ou la fermeture). */
    private boolean mapReleased;
    private boolean closingWait;
    private final Stats stats;
    private final Weapons weapons;
    private Hud hud;
    private int hudRevision;
    private boolean fire;
    private final boolean[] taken = new boolean[1];
    private int lastCell = -1;
    private Level level;
    private List<LevelMesh.Batch> batches = List.of();
    private int builtRevision = -1;
    private int meshRevision;
    private int detailRevision;
    private boolean activate;
    /** Images des surfaces, des aliens et des objets, par nom de texture. */
    private final Map<String, Textures.Image> images = new HashMap<>();
    private Path objectImages;
    /** Les dossiers d'images des trois jeux d'aliens du niveau. */
    private final Path[] alienSets = new Path[3];
    /** Les objets posés, par case, et leurs panneaux. */
    private final Map<Integer, Sprite> objects = new HashMap<>();
    /** Entrées scriptées ({@code -Dfears.script}), pour les captures automatiques. */
    private final java.util.ArrayDeque<String[]> script = parseScript(System.getProperty("fears.script"));
    private int scriptFrames;
    /** Sortie atteinte : plus rien ne bouge en attendant le niveau suivant. */
    private boolean finished;
    /** Séquence de mort en cours : VBL écoulées, −1 sinon. */
    private int dying = -1;
    private boolean fireReleased;
    private double mouseTurn;
    private long vbls;

    private boolean forward;
    private boolean back;
    private boolean left;
    private boolean right;
    private boolean strafeLeft;
    private boolean strafeRight;
    private boolean run;
    private int pendingKey = -1;

    /**
     * @param onQuit     menu : retour au menu
     * @param onFinished sortie du niveau atteinte : reçoit le résultat du niveau achevé
     */
    GameState(Path resources, int levelNumber, MenuOptions options, Stats stats, Mixer mixer, Runnable onQuit,
              Consumer<fears.engine.LevelResult> onFinished) throws IOException {
        this.stats = stats;
        this.weapons = new Weapons(stats);
        this.resources = resources;
        this.levelNumber = levelNumber;
        this.options = options;
        this.mixer = mixer;
        this.wallsOff = options.wallsOff();
        this.ceilingOff = options.ceilingOff();
        this.dithering = options.dithering();
        this.screenSize = options.screenSize();
        this.onQuit = onQuit;
        this.onFinished = onFinished;
        load();
    }

    /** Ce qui suit la dernière vie perdue. */
    void setOnGameOver(Runnable onGameOver) {
        this.onGameOver = onGameOver;
    }

    private void load() throws IOException {
        level = new Level(Files.readAllBytes(levelFile(levelNumber)));
        LevelCatalog.Entry entry = LevelCatalog.forLevel(levelNumber);
        System.out.println("Niveau " + levelNumber + " : " + level.title + " (murs " + entry.walls() + ")");

        LinkedImage engine = LinkedImage.load(resources.resolve("raw").resolve("d1_0282da.bin"));
        data = new EngineData(engine);
        world = new World(level);
        spawn();
        sounds = new EngineSounds(data, mixer);
        // Les interrupteurs ne basculent pas au niveau 30 (L017ca2).
        doors = new Doors(world, player, !entry.paletteB());
        doors.setListener(sounds);
        int[][] frames = new int[17][];
        int[][] indices = new int[17][];
        for (int i = 0; i < frames.length; i++) {
            Path file = resources.resolve("engine").resolve("armes").resolve(String.format("arme_%02d.png", i));
            frames[i] = Textures.argb(file);
            indices[i] = Textures.indices(file);
        }
        hud = new Hud(LinkedImage.load(resources.resolve("raw").resolve("d1_0282da.bin")), frames, indices);
        hud.update(stats, weapons);
        // Les apparitions d'aliens (objets 15 à 17) sont converties avant d'afficher les objets.
        int[] sets = entry.aliens();
        aliens = new Aliens(world, player, data, sets, options.difficulty());
        aliens.setListener(sounds);
        weapons.setProjectileFlying(aliens::playerShotFlying);
        automap = new fears.engine.AutoMap(engine, world);
        if (entry.paletteB()) {
            boss = new fears.engine.Boss(engine, world, doors, aliens);
            aliens.setBoss(boss);
        }
        Path sprites = resources.resolve("sprites");
        for (int set = 0; set < 3; set++) {
            alienSets[set] = spriteDirectory(sprites, sets[set]);
        }
        objectImages = resources.resolve("objects").resolve("d1_00bf00");
        aliensTotal = aliens.alive();
        secretsTotal = world.secretsLeft();
        goldTotal = world.goldLeft();
        placeObjects();

        Path wallsFile = resources.resolve("raw").resolve(entry.walls() + ".bin");
        if (Files.isRegularFile(wallsFile)) {
            ambience = new AmbienceSound(new fears.engine.Ambience(Files.readAllBytes(wallsFile)), mixer);
        } else {
            System.err.println("AVERTISSEMENT : ambiances des murs introuvables : " + wallsFile);
        }

        Path walls = resources.resolve("walls").resolve(entry.walls());
        for (int i = 0; i < 16; i++) {
            Path file = walls.resolve(String.format("%02d.png", i));
            images.put("wall/" + i, Textures.image(file));
            images.put("flatwall/" + i, Textures.solid(Textures.dominantColor(file)));
        }
        images.put("floor/1", Textures.solid(0x111122));
        images.put("floor/other", Textures.solid(0x221111));
        rebuild();
    }

    /** Le dossier d'images du jeu d'aliens n° id ({@code sprites/<fichier>_setNN/}). */
    private static Path spriteDirectory(Path sprites, int id) throws IOException {
        String suffix = String.format("_set%02d", id);
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(sprites)) {
            for (Path entry : entries) {
                if (Files.isDirectory(entry) && entry.getFileName().toString().endsWith(suffix)) {
                    return entry;
                }
            }
        }
        System.err.println("AVERTISSEMENT : images du jeu d'aliens " + id + " introuvables");
        return null;
    }

    /**
     * Les objets posés sur les cases (grille C, octet 4), en panneaux toujours tournés vers le
     * joueur (MOTEUR.md, rendu §6.2–6.3) : hauteur Hs unités de hauteur, largeur W × 0,186 case,
     * centre à {@code référence − 2,7465 + dy/16} unités, la référence étant le sol (ou le
     * plafond pour la stalactite).
     */
    private void placeObjects() {
        for (int cell = 0; cell < World.SIZE * World.SIZE; cell++) {
            int type = world.item(cell);
            EngineData.ObjectSprite sprite = data.object(type);
            if (sprite == null) {
                continue;                       // vide, ou apparition d'alien (15 à 17)
            }
            float w = (float) sprite.width() * LevelView.WIDTH_PER_W;
            float h = (float) (sprite.height() * LevelMesh.HEIGHT_UNIT);
            int reference = type == LevelView.STALACTITE ? world.ceiling(cell) : world.floor(cell);
            float center = (float) ((reference - LevelView.CENTER_OFFSET + sprite.dy() / 16.0) * -LevelMesh.HEIGHT_UNIT);
            objects.put(cell, new Sprite("object/" + sprite.image(), cell % World.SIZE + 0.5f, center,
                    cell / World.SIZE + 0.5f, w, h, false));
        }
    }

    // ------------------------------------------------------------------ ce que la vue dessine

    /** L'image d'une texture, lue au besoin. */
    Textures.Image image(String key) {
        return images.computeIfAbsent(key, k -> {
            try {
                if (k.startsWith("object/")) {
                    return Textures.image(objectImages.resolve(String.format("%02d.png",
                            Integer.parseInt(k.substring(7)))));
                }
                if (k.startsWith("alien/")) {
                    String[] p = k.split("/");
                    Path dir = alienSets[Integer.parseInt(p[1])];
                    return dir == null ? null : Textures.image(dir.resolve(String.format("%02d.png", Integer.parseInt(p[2]))));
                }
            } catch (IOException e) {
                System.err.println("AVERTISSEMENT : image illisible " + k + " : " + e.getMessage());
            }
            return null;
        });
    }

    /** Le nombre d'images du jeu d'aliens n° set. */
    private final int[] alienFrames = {-1, -1, -1};

    private int alienFrames(int set) {
        if (alienFrames[set] < 0) {
            int n = 0;
            Path dir = alienSets[set];
            while (dir != null && Files.isRegularFile(dir.resolve(String.format("%02d.png", n)))) {
                n++;
            }
            alienFrames[set] = n;
        }
        return alienFrames[set];
    }

    List<LevelMesh.Batch> batches() {
        return batches;
    }

    /** Change quand les maillages changent. */
    int meshRevision() {
        return meshRevision;
    }

    /** Change quand l'aspect des surfaces change (F2, F3, boss). */
    int detailRevision() {
        return detailRevision;
    }

    /**
     * Modes de détail (MOTEUR.md, rendu §4.4) : WALLS OFF → murs de texture &lt; 12 en couleur
     * unie, la plus fréquente de la texture, assombrie d'un cran par 1024 au-delà de 7000 ;
     * CEILING OFF → sols et plafonds de texture non nulle en $112 (texture 1) ou $211.
     * Texture 0 animée (§4.2, §4.3) : un texel par image de rendu, à 25 images/s.
     */
    Material material(LevelMesh.Batch batch) {
        int texture = batch.texture;
        boolean flat = batch.flat;
        int shown = boss != null && !flat ? boss.remap(texture) : texture;
        float speed = 25f / 64f;
        float scroll = texture == 0 ? (flat ? -speed : speed) : 0;
        if (!flat && wallsOff && texture < 12) {
            return new Material("flatwall/" + shown, 7000f, 1024f, 1f / 15f, scroll);
        }
        if (flat && ceilingOff && texture != 0) {
            return new Material(texture == 1 ? "floor/1" : "floor/other", 9000f, 2048f, 2f / 15f, scroll);
        }
        return new Material("wall/" + shown, flat ? 9000f : 7500f, 2048f, 2f / 15f, scroll);
    }

    /** Les panneaux à dessiner (objets, aliens, projectiles) à la fraction {@code t} de VBL. */
    List<Sprite> sprites(double t) {
        List<Sprite> list = new ArrayList<>(objects.values());
        for (Aliens.Alien alien : aliens.aliens()) {
            int frames = alienFrames(alien.set);
            if (frames == 0) {
                continue;
            }
            int image = Math.min(alien.image(), frames - 1);
            double[] display = alien.display();
            float w = (float) (display[0] * Aliens.UNITS_PER_W / 64.0);
            float h = (float) (display[1] * LevelMesh.HEIGHT_UNIT);
            double center = world.floor(alien.cell()) - LevelView.CENTER_OFFSET + display[2];
            list.add(new Sprite("alien/" + alien.set + "/" + image, (float) (alien.x(t) / 64.0),
                    (float) (-center * LevelMesh.HEIGHT_UNIT), (float) (alien.y(t) / 64.0), w, h,
                    alien.type.translucent()));
        }
        for (Aliens.Shot shot : aliens.shots()) {
            float w = (float) (shot.width * Aliens.UNITS_PER_W / 64.0);
            float h = (float) (shot.height * LevelMesh.HEIGHT_UNIT);
            // Comme les objets, le tir se projette par rapport à l'œil des sprites ($18 − L01408c,
            // 0x1173c) : son image est 2,7465 unités plus haut que sa hauteur moteur.
            double center = shot.h(t) - LevelView.CENTER_OFFSET;
            list.add(new Sprite("object/" + shot.image, (float) (shot.x(t) / 64.0),
                    (float) (-center * LevelMesh.HEIGHT_UNIT), (float) (shot.y(t) / 64.0), w, h, false));
        }
        return list;
    }

    /** Le HUD (640 × 256, transparent sur la vue) et son numéro de version. */
    int[] hudImage() {
        return hud.image();
    }

    int hudRevision() {
        return hudRevision;
    }

    boolean dithering() {
        return dithering;
    }

    int screenSize() {
        return screenSize;
    }

    /** La carte est ouverte : elle remplace la vue. */
    boolean mapOpen() {
        return mapOpen || closingWait;
    }

    int[] mapImage() {
        return automap.image();
    }

    /** Secondes de jeu, pour le défilement de la texture 0. */
    double seconds(double t) {
        return (vbls + t) / 50.0;
    }

    // ------------------------------------------------------------------ la caméra

    /** État de la caméra à la VBL précédente : x, y (unités), hauteur des yeux, angle (degrés). */
    private final double[] previousView = new double[4];
    private final double[] currentView = new double[4];
    private boolean viewKnown;

    private void snapshotView(double[] view) {
        view[0] = player.worldX();
        view[1] = player.worldY();
        view[2] = player.eyeHeight();
        view[3] = player.angle() * 360.0 / Trig.FULL_TURN;
    }

    /** Les sauts voulus (réapparition) ne sont pas lissés. */
    private void resetView() {
        snapshotView(currentView);
        System.arraycopy(currentView, 0, previousView, 0, 4);
        viewKnown = true;
    }

    /**
     * La caméra à la fraction {@code t} de la VBL (l'affichage interpole entre les deux
     * dernières, la logique reste à 50 Hz fixes) : x, y, z (cases), cap et tangage (radians).
     * Le regard du cap 0 est +z ; x croît vers la droite du joueur tourné vers −x… comme le moteur.
     */
    float[] camera(double t) {
        if (!viewKnown) {
            resetView();
        }
        double[] p = previousView;
        double[] c = currentView;
        float x = (float) ((p[0] + (c[0] - p[0]) * t) / 64.0);
        float z = (float) ((p[1] + (c[1] - p[1]) * t) / 64.0);
        float y = (float) (-(p[2] + (c[2] - p[2]) * t) * LevelMesh.HEIGHT_UNIT);
        // Angle par le plus court chemin.
        double turn = ((c[3] - p[3] + 540) % 360) - 180;
        double a = Math.toRadians(p[3] + turn * t);
        double up = Math.toRadians(previousPitch + (pitch - previousPitch) * t);
        return new float[] {x, y, z, (float) a, (float) up};
    }

    /** Champ de vision horizontal de la caméra, en degrés. */
    private static double horizontalFov() {
        double vertical = Math.toRadians(FOV);
        return Math.toDegrees(2 * Math.atan(Math.tan(vertical / 2) * Hud.WIDTH / (2.0 * Hud.HEIGHT)));
    }

    // ------------------------------------------------------------------ la logique

    /** Le joueur à la case et à l'angle de départ du niveau. */
    private void spawn() {
        if (player == null) {
            player = new Player(world, data.trig(), level.p1x, level.p1y, level.p1angle);
            player.setBobbing(options.walkEffect());
        } else {
            player.respawn(level.p1x, level.p1y, level.p1angle);
        }
        viewKnown = false;
        lastCell = player.cell();
    }

    /**
     * Refait les maillages d'après la grille vivante. Une porte ne bouge que de quelques
     * unités en quelques trames : tout reconstruire coûte moins d'une milliseconde.
     */
    private void rebuild() {
        batches = new LevelMesh(world).batches();
        builtRevision = world.revision();
        meshRevision++;
    }

    /** Les réglages d'affichage tels qu'ils sont à la sortie du niveau (rendus au menu, L017CC2). */
    MenuOptions displayOptions() {
        return new MenuOptions(wallsOff, ceilingOff, dithering, screenSize, options.walkEffect(),
                options.difficulty(), options.modemMaze(), options.alienHero());
    }

    /**
     * F1 tramage, F2 murs unis, F3 sols et plafonds unis ({@code L01377a}, anti-rebond commun de
     * 10 VBL) ; F4 à F7 : taille de la vue (20 VBL).
     */
    private void displayKeys() {
        if (keyDelay > 0) {
            keyDelay--;
            return;
        }
        int key = pendingKey;
        if (key < 1 || key > 7) {
            return;
        }
        switch (key) {
            case 1 -> dithering = !dithering;        // $50 : L017cc4
            case 2 -> wallsOff = !wallsOff;          // $51 : bit 1 de L017cc3
            case 3 -> ceilingOff = !ceilingOff;      // $52 : bit 0 de L017cc3
            default -> screenSize = key - 4;
        }
        keyDelay = key <= 3 ? 10 : 20;
        detailRevision++;
    }

    void start() {
        if (ambience != null) {
            ambience.start();
        }
    }

    void stop() {
        if (sounds != null) {
            sounds.stopAll();
        }
        if (ambience != null) {
            ambience.stop();
        }
    }

    /** Une VBL avec ces commandes. */
    void vbl(Controls in) {
        forward = in.forward;
        back = in.back;
        left = in.left;
        right = in.right;
        strafeLeft = in.strafeLeft;
        strafeRight = in.strafeRight;
        run = in.run;
        fire = in.fire;
        activate = in.activate;
        tab = in.map;
        pendingKey = in.functionKey;
        if (in.weapon >= 0) {
            weapons.select(in.weapon);
        }
        if (in.nextWeaponPressed) {
            for (int i = 1; i <= Weapons.CHAINSAW; i++) {
                int w = (weapons.weapon() + i) % (Weapons.CHAINSAW + 1);
                if (weapons.owned(w)) {
                    weapons.select(w);
                    break;
                }
            }
        }
        mouseTurn += in.mouseDx;
        previousPitch = pitch;
        if (FREE_LOOK) {
            // Vue libre : 1/6° par pixel, comme la rotation ; la logique du jeu n'en sait rien.
            pitch = Math.max(-MAX_PITCH, Math.min(MAX_PITCH, pitch - in.mouseDy / 6.0));
        }
        if (in.centerLook) {
            pitch = 0;
        }
        if (in.menuPressed) {
            onQuit.run();
            return;
        }
        if (!viewKnown) {
            resetView();
        }
        System.arraycopy(currentView, 0, previousView, 0, 4);
        vbls++;
        vblLogic();
        if (viewKnown) {
            snapshotView(currentView);
        } else {
            resetView();        // réapparition pendant la VBL : pas de glissé
        }
    }

    /**
     * La carte ({@code L01602a}) : TAB l'ouvre et suspend le jeu ; TAB ou le feu la referment,
     * une fois relâchés. Vrai tant que la carte occupe la VBL.
     */
    private boolean mapStep() {
        boolean exitKeys = tab || fire;
        if (closingWait) {
            // En sortie, le moteur attend que tout soit relâché avant de reprendre.
            if (exitKeys) {
                return true;
            }
            closingWait = false;
            return false;
        }
        if (!mapOpen) {
            automap.markSeen(player, horizontalFov());
            if (tab) {
                mapOpen = true;
                mapReleased = false;
                automap.open(player);
                return true;
            }
            return false;
        }
        if (!exitKeys) {
            mapReleased = true;
        } else if (mapReleased) {
            mapOpen = false;
            closingWait = true;
            return true;
        }
        automap.tick(player);
        return true;
    }

    private void vblLogic() {
        if (ambience != null) {
            ambience.tick();
        }
        displayKeys();
        if (finished) {
            return;
        }
        if (mapStep()) {
            return;
        }
        if (dying >= 0) {
            deathStep();
            return;
        }
        playScript();
        levelTime++;
        int move = forward ? 1 : back ? -1 : 0;
        int strafe = strafeRight ? 1 : strafeLeft ? -1 : 0;
        int turn = (right ? Player.TURN : 0) - (left ? Player.TURN : 0);
        // Souris : 1/6° par compte, soit deux octets de table ; l'angle reste multiple de 4.
        int mouse = (int) (mouseTurn / 2);
        mouseTurn -= mouse * 2;
        turn += mouse * 4;
        player.tick(move, strafe, run, turn);
        if (player.cell() != lastCell) {
            lastCell = player.cell();
            pickUp(lastCell);
        }
        if (stats.tick(world.acid(player.cell()))) {
            died();
        }
        int sound = weapons.tick(fire);
        if (sound != 0) {
            sounds.play(sound);
        }
        int fired = weapons.takeFired();
        if (fired >= 0) {
            aliens.playerFired(fired);
        }
        if (boss != null) {
            boss.tick();
            if (boss.takeRemapChanged()) {
                detailRevision++;
            }
        }
        int damage = aliens.tick();
        sounds.tick();
        if (aliens.takeHits() > 0) {
            sounds.play(Aliens.SOUND_HIT);
            hud.flash();
            // L0122fa : déjà mort pendant cette VBL (acide), pas de seconde vie perdue.
            if (dying < 0 && stats.damage(damage)) {
                died();
            }
        }
        hud.update(stats, weapons);
        hudRevision++;
        doors.tick(activate);
        if (world.revision() != builtRevision) {
            rebuild();
        }
        if (doors.exitReached()) {
            stats.setWeaponInHand(weapons.weapon());
            sounds.doorStopped();
            fears.engine.LevelResult result = new fears.engine.LevelResult(levelNumber, levelTime,
                    aliensTotal, aliensTotal - aliens.alive(), secretsTotal, secretsTotal - world.secretsLeft(),
                    goldTotal, goldTotal - world.goldLeft());
            finished = true;
            onFinished.accept(result);
        }
    }

    /**
     * {@code avancer:150,gauche:30,espace:1,attendre:60} : chaque étape tient une commande
     * pendant N VBL (avancer, reculer, gauche, droite, espace, courir, tirer, carte, f1 à f7,
     * armeN, mourir, attendre).
     */
    private static java.util.ArrayDeque<String[]> parseScript(String text) {
        java.util.ArrayDeque<String[]> steps = new java.util.ArrayDeque<>();
        if (text != null) {
            for (String step : text.split(",")) {
                String[] parts = step.trim().split(":");
                steps.add(new String[]{parts[0], parts.length > 1 ? parts[1] : "1"});
            }
        }
        return steps;
    }

    private void playScript() {
        if (script.isEmpty()) {
            return;
        }
        String[] step = script.peek();
        forward = "avancer".equals(step[0]);
        back = "reculer".equals(step[0]);
        left = "gauche".equals(step[0]);
        right = "droite".equals(step[0]);
        activate = "espace".equals(step[0]);
        fire = "tirer".equals(step[0]);
        tab = "carte".equals(step[0]);
        pendingKey = step[0].matches("f[1-7]") ? step[0].charAt(1) - '0' : -1;
        if ("mourir".equals(step[0]) && dying < 0 && scriptFrames == 0 && stats.damage(999)) {
            died();
        }
        if (step[0].startsWith("arme")) {
            weapons.select(Integer.parseInt(step[0].substring(4)) - 1);
        }
        run = "courir".equals(step[0]);
        forward |= run;
        if (++scriptFrames >= Integer.parseInt(step[1])) {
            script.poll();
            scriptFrames = 0;
        }
    }

    /** Mort (MOTEUR.md « acteurs » §4) : fondu rouge, puis réapparition ou fin de partie. */
    private void died() {
        dying = 0;
        fireReleased = false;
        sounds.stopAll();
    }

    /**
     * Fondu rouge (64 VBL [S]), puis, s'il reste des vies, le message et l'attente du bouton ;
     * ensuite retour au départ (L01779a) : santé et balles à 99, projectiles effacés, aliens,
     * objets et portes inchangés, pistolet repris si l'arme était le poing ou la tronçonneuse.
     * Sans vie : fin de partie (game over).
     */
    private void deathStep() {
        dying++;
        int red = Math.min(64, dying);
        boolean over = stats.gameOver();
        hud.death(red, dying >= 64 && !over ? stats.get(Stats.LIVES) : -1);
        hud.update(stats, weapons);
        hudRevision++;
        if (dying < 64) {
            return;
        }
        if (over) {
            System.out.println("Plus de vie : fin de partie.");
            finished = true;
            onGameOver.run();
            return;
        }
        if (!fire) {
            fireReleased = true;
            return;
        }
        if (!fireReleased) {
            return;
        }
        dying = -1;
        hud.death(0, -1);
        stats.revive();
        aliens.clearShots();
        if (weapons.weapon() == Weapons.FIST || weapons.weapon() == Weapons.CHAINSAW) {
            weapons.select(stats.get(Stats.ROLLING) != 0 ? Weapons.ROLLING : Weapons.PISTOL);
        }
        spawn();
    }

    /** {@code L013866} : l'objet de la case où l'on vient d'entrer. */
    private void pickUp(int cell) {
        int type = world.item(cell);
        if (type == 0) {
            return;
        }
        int sound = stats.pickUp(type, taken);
        if (sound != 0) {
            sounds.play(sound);
        }
        if (taken[0]) {
            weapons.select(stats.takePickedWeapon());
            world.removeItem(cell);
            objects.remove(cell);
            System.out.printf("Ramasse %s : sante %d, vies %d, munitions %d/%d/%d, bouclier %d%n",
                    Level.OBJECT_NAMES[type], stats.get(Stats.HEALTH), stats.get(Stats.LIVES),
                    stats.get(Stats.AMMO_1), stats.get(Stats.AMMO_2), stats.get(Stats.AMMO_3),
                    stats.get(Stats.SHIELD));
        }
    }

    private Path levelFile(int number) throws IOException {
        String prefix = String.format("niveau%02d_", number);
        try (Stream<Path> files = Files.list(resources.resolve("levels"))) {
            return files.filter(p -> p.getFileName().toString().startsWith(prefix)
                            && p.getFileName().toString().endsWith(".lvl"))
                    .findFirst().orElseThrow(() -> new IOException("niveau " + number + " introuvable"));
        }
    }
}
