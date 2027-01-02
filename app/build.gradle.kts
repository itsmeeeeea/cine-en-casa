plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val osKey: String = System.getenv("OPENSUBTITLES_KEY") ?: ""
val tmdbKey: String = System.getenv("TMDB_KEY")?.takeIf { it.isNotBlank() } ?: (project.findProperty("tmdbKey") as String? ?: "")
val buildNumber: Int = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "es.paco.cine"
    compileSdk = 35

    defaultConfig {
        applicationId = "es.paco.kittv"
        minSdk = 25
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "TMDB_KEY", "\"$tmdbKey\"")
        buildConfigField("String", "OPENSUBTITLES_KEY", "\"$osKey\"")
        ndk { abiFilters += listOf("armeabi-v7a") }
    }

    // cpp/punch.c: libera espacio a trozos en la descarga directa de torrents
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    signingConfigs {
        create("cine") {
            storeFile = file("cine.keystore")
            storePassword = "cinecasa"
            keyAlias = "cine"
            keyPassword = "cinecasa"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("cine")
        }
        debug {
            signingConfig = signingConfigs.getByName("cine")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2") }
    }
    packaging {
        resources.excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Girar fotos sin recomprimirlas
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.videolan.android:libvlc-all:3.6.5")
    implementation("org.codelibs:jcifs:2.1.40")
    implementation("com.google.zxing:core:3.5.3")
    // Calendario: eventos que se repiten
    implementation("org.dmfs:lib-recur:0.12.2")
    // Skin del reloj: encontrar la figura de la foto
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    // Torrents (libtorrent); solo la versión del Fire Stick (ARM de 32 bits)
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-39")
    // Radio: Media3 deja leer el sonido para el visualizador de ondas
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.6.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
