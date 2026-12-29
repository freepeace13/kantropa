plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// X.Y.Z from gradle.properties. Y and Z stay below 100, so the version code always goes up: 1.4.2 -> 10402.
val appVersion = providers.gradleProperty("kantropa.version").get()
val appVersionCode = Regex("""(\d+)\.(\d{1,2})\.(\d{1,2})""").matchEntire(appVersion)
    ?.destructured?.let { (major, minor, patch) -> major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt() }
    ?: error("kantropa.version must be X.Y.Z, with Y and Z below 100, but is \"$appVersion\"")

// Set by the release workflow. Without it, release builds are unsigned and won't install.
val releaseKeystore = providers.environmentVariable("KANTROPA_KEYSTORE").orNull

android {
    namespace = "dev.kinbasco.karaoke"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.kinbasco.kantropa" // the code keeps the dev.kinbasco.karaoke package
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
    }
    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = System.getenv("KANTROPA_KEYSTORE_PASSWORD")
            keyAlias = "kantropa"
            keyPassword = System.getenv("KANTROPA_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        // Its own ID, so a development build and a downloaded release can be on the same phone.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release { signingConfig = signingConfigs.findByName("release") }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // config/youtube.json is both the published file and the app's built-in copy.
    sourceSets["main"].assets.srcDir(rootProject.file("config"))
    testOptions { unitTests.isReturnDefaultValues = true } // android.util.Log does nothing in unit tests
    packaging {
        // Ktor and kotlinx ship duplicate metadata files.
        resources { excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties", "META-INF/*.kotlin_module", "META-INF/DEPENDENCIES") }
    }
}

// A unit test validates the real config file, so a change to it must run the tests again.
tasks.withType<Test>().configureEach { inputs.dir(rootProject.file("config")) }

dependencies {
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.partial.content)
    implementation(libs.ktor.server.auto.head)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
