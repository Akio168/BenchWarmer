import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// The Supabase project to back up to: in local.properties, which is not committed. Without it the app stays offline.
val local = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    buildFeatures {
        buildConfig = true
    }
    namespace = "com.benchwarmer"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.benchwarmer"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "SUPABASE_URL", "\"${local.getProperty("supabase.url", "")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${local.getProperty("supabase.key", "")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    // Model files in assets/ must stay uncompressed so the ML runtimes can memory-map them.
    androidResources {
        noCompress += listOf("tflite", "task")
    }
}

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.litert)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}

// Pass -Dreplay.* properties from the gradlew command line into unit tests (used by ReplayTraceTest).
tasks.withType<Test>().configureEach {
    // sim.* are used by the shot simulator (SimRulesReportTest, SimExportTest); score.* by ScoreboardReportTest (docs/session_workflow.md).
    listOf("replay.video", "replay.from", "replay.to", "sim.sessions", "sim.shots", "sim.out", "sim.seed", "sim.features", "score.cfg", "score.only").forEach { key ->
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
}
