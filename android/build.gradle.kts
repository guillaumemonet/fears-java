import java.util.Properties

// L'application Android : le même code que le jeu PC (../src/main/java), sans le lanceur PC
// (../src/desktop/java), avec l'écran de jeu du kit (OpenGL ES, pad tactile, manettes, options).
//
// Comme sur PC, l'APK ne contient aucune donnée du jeu : au premier lancement, on choisit les
// deux disquettes (ADF ou zip) et le jeu en extrait ses ressources dans le stockage de l'appli.

plugins {
    id("com.android.application") version "9.5.3"
}

repositories {
    google()
    mavenCentral()
}

android {
    namespace = "fears.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.guillaumemonet.fears"
        minSdk = 26
        targetSdk = 36
        versionName = rootProject.version.toString()
        // 0.1.2 → 102 : un code par version publiée.
        versionCode = rootProject.version.toString().split(".")
                .map { it.toInt() }.let { (a, b, c) -> a * 10_000 + b * 100 + c }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    sourceSets {
        getByName("main") {
            java.srcDir("../src/main/java")
        }
    }

    // La signature de publication se lit dans keystore.properties (hors dépôt) ; sans lui,
    // la version « release » est signée avec la clé de débogage.
    val keystore = rootProject.file("keystore.properties")
    if (keystore.isFile) {
        val props = Properties().apply { keystore.inputStream().use { load(it) } }
        signingConfigs {
            create("publication") {
                storeFile = rootProject.file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("publication") ?: signingConfigs.getByName("debug")
        }
    }

    packaging {
        resources.excludes += listOf("META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

dependencies {
    // bibliothèque commune des portages (ports/amiga-port-kit) : écran de jeu, mode 3D, pad tactile
    implementation("fr.eloane.kit:kit-display-android:0.7.0")
}
