import java.util.Properties

plugins { id("com.android.application") }

// The signing key is kept outside the project; keystore.properties (not committed) points to it.
val keystore = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.airtv.receiver"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.airtv.receiver"
        minSdk = 26
        // 28 on purpose: the receiver is sideloaded on TV boxes and needs a plain foreground service.
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
    }
    signingConfigs {
        if (keystore.containsKey("storeFile")) {
            create("release") {
                storeFile = file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

dependencies {
    // ADB client: the receiver talks to the TV's own ADB service to start the key injector.
    implementation("dev.mobile:dadb:2.0.0")
}
