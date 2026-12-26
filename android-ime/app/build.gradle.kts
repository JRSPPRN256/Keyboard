plugins {
    id("com.android.application")
}

android {
    namespace = "app.nazori.ime"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.nazori.ime"
        minSdk = 26
        targetSdk = 37
        versionCode = 14
        versionName = "0.2.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // For installing on one's own device. Publishing needs a key of its own.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The dictionaries are memory-mapped straight from the APK.
    androidResources { noCompress += "bin" }

    lint { abortOnError = true }
}

dependencies {
    implementation(project(":engine"))
}

val checkDictionary = tasks.register("checkDictionary") {
    val dir = layout.projectDirectory.dir("src/main/assets/dict")
    val files = listOf("grammar", "ja", "en", "trace-ja", "trace-fn", "trace-en").map { dir.file("$it.bin").asFile }
    doLast {
        val missing = files.filter { !it.exists() }
        check(missing.isEmpty()) { "Dictionaries are missing. Run: python tools/fetch_sources.py, then gradlew :dicttool:run" }
    }
}
tasks.named("preBuild") { dependsOn(checkDictionary) }
