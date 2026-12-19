plugins {
    application
}

group = "fears"
version = "0.3.0"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// Le lanceur PC (fenêtre, boîte de choix des disquettes en Swing) vit à part : le module
// android reprend src/main/java tel quel, sans AWT ni Swing.
sourceSets {
    main {
        java.srcDir("src/desktop/java")
    }
}

dependencies {
    // bibliothèque commune des portages (ports/amiga-port-kit) : la fenêtre du jeu (OpenGL calé
    // sur 50 Hz, rendus, plein écran, manettes, souris) et le mode 3D (GlGame)
    implementation("fr.eloane.kit:kit-display-desktop:0.7.0")

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Les tests qui lisent les ressources extraites les cherchent la ou le jeu les range.
    System.getProperties().forEach { key, value ->
        if (key.toString().startsWith("fears.")) {
            systemProperty(key.toString(), value)
        }
    }
}

application {
    mainClass.set("fears.game.Main")
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
    // gradle run -Dfears.adf=<repertoire des disquettes>, -Dfears.ressources=<cache>…
    // -Dkit.screenshot=<png> -Dkit.screenshot.after=N : une capture de l'image, puis fin
    System.getProperties().forEach { key, value ->
        if (key.toString().startsWith("fears.") || key.toString().startsWith("kit.")) {
            systemProperty(key.toString(), value)
        }
    }
}

/** L'extracteur seul : gradle extract --args="<sortie> <disk1.adf> <disk2.adf>". */
tasks.register<JavaExec>("extract") {
    group = "application"
    description = "Extrait les ressources des disquettes d'origine"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("fears.extract.ExtractAll")
    workingDir = projectDir
}

// --------------------------------------------------------------------------------------
// Le paquet autonome
//
// jpackage ne produit que pour le système qui le fait tourner : la tâche construit le paquet
// de la machine courante, sous forme d'« app-image » — un répertoire qui porte son propre JRE
// et se lance sans rien installer.
//
// Le paquet ne contient aucune donnée du jeu : au premier lancement, il cherche les disquettes
// (ADF ou zip) et extrait ses ressources dans ~/.fears/ressources.
// --------------------------------------------------------------------------------------

val packageDir = layout.buildDirectory.dir("jpackage")
val runtimeDir = layout.buildDirectory.dir("jpackage-input")

/** Le système courant, sous la forme que LWJGL donne à ses jars de natifs. */
val nativesClassifier: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val name = when {
        os.contains("win") -> "windows"
        os.contains("mac") -> "macos"
        else -> "linux"
    }
    when {
        arch == "amd64" || arch == "x86_64" -> name
        arch == "aarch64" -> "$name-arm64"
        else -> "$name-$arch"
    }
}

/** Nom du système, tel qu'il apparaît dans le nom de l'archive publiée. */
val platform: String = nativesClassifier + if (nativesClassifier.contains("-")) "" else "-x64"

/** Le jar du jeu et ses dépendances, sans les natifs LWJGL des autres systèmes. */
val collectRuntime by tasks.registering(Sync::class) {
    group = "distribution"
    description = "Rassemble le jar du jeu et ses dépendances pour jpackage"
    from(tasks.named("jar"))
    from(configurations.runtimeClasspath) {
        exclude { file ->
            val name = file.name
            name.contains("-natives-") && !name.endsWith("-natives-$nativesClassifier.jar")
        }
    }
    into(runtimeDir)
}

val jpackage by tasks.registering(Exec::class) {
    group = "distribution"
    description = "Construit le paquet autonome du jeu pour le système courant"
    dependsOn(collectRuntime)

    val out = packageDir.get().asFile
    val input = runtimeDir.get().asFile
    val mainJar = "fears-java-$version.jar"

    doFirst {
        out.deleteRecursively()
        out.mkdirs()
        require(File(input, mainJar).isFile) { "jar principal introuvable : $mainJar" }
    }

    val tool = javaToolchains.launcherFor(java.toolchain).get()
            .metadata.installationPath.file("bin/jpackage").asFile.absolutePath

    commandLine(
        tool,
        "--type", "app-image",
        "--name", "Fears",
        "--app-version", version,
        "--input", input.absolutePath,
        "--main-jar", mainJar,
        "--main-class", "fears.game.Main",
        "--dest", out.absolutePath,
        // Seulement les modules dont le jeu se sert : l'interface (la boîte de choix des
        // disquettes, Java Sound), la journalisation, les préférences, et sun.misc.Unsafe
        // dont LWJGL a besoin. Sans cette liste, jpackage embarque le JDK entier.
        "--add-modules", listOf(
            "java.base", "java.desktop", "java.logging", "java.management", "java.prefs",
            "java.xml", "jdk.unsupported",
        ).joinToString(","),
        "--java-options", "-Xss4m",
        "--vendor", "Portage Fears",
        "--description", "Fears (Manyk / Bomb Software, 1995), porté en Java",
    )
}

/** L'archive publiée : le paquet, tel quel, compressé. */
val packageZip by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Compresse le paquet autonome, prêt à publier"
    dependsOn(jpackage)
    from(packageDir)
    archiveFileName.set("fears-$version-$platform.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
}
