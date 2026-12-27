plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// API keys come from ../.env (same file the web app uses) or from environment variables.
// They are compiled into the app as defaults; they can also be changed inside the app (Settings).
val envValues = mutableMapOf<String, String>()
rootProject.file("../.env").takeIf { it.exists() }?.readLines()?.forEach { line ->
    val t = line.trim()
    if (t.isNotEmpty() && !t.startsWith("#") && t.contains("=")) {
        envValues[t.substringBefore("=").trim()] = t.substringAfter("=").trim()
    }
}
fun secret(name: String): String =
    (System.getenv(name) ?: envValues[name] ?: "").replace("\"", "").replace("\\", "")

// android-native/sources.json goes into the app as the default list of video sources.
// It is kept out of git (it holds your own server's address); without it, sources.example.json is used.
val bundleSources = tasks.register<Copy>("bundleSources") {
    from(rootProject.file("sources.json").takeIf { it.exists() } ?: rootProject.file("sources.example.json"))
    rename { "sources.json" }
    into(layout.buildDirectory.dir("generated/defaultSources"))
}
tasks.named("preBuild") { dependsOn(bundleSources) }

android {
    namespace = "app.filmy"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.filmy.tv"
        minSdk = 23
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"
        buildConfigField("String", "TMDB_KEY", "\"${secret("VITE_TMDB_API_KEY")}\"")
        buildConfigField("String", "OMDB_KEY", "\"${secret("VITE_OMDB_API_KEY")}\"")
        buildConfigField("String", "YOUTUBE_KEY", "\"${secret("VITE_YOUTUBE_API_KEY")}\"")
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/defaultSources"))

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so the release APK installs straight away.
            // Replace with your own signing config before publishing to Google Play.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // This check from the lifecycle library crashes the lint tool itself on this Kotlin version.
    lint { disable += "NullSafeMutableLiveData" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Remembers the server's provider list (player/Resolver.kt).
    implementation("androidx.datastore:datastore-preferences:1.1.1")
}
