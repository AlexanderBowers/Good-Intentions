import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    id("kotlin-parcelize")
}

android {
    namespace  = "com.example.goodintentions"
    compileSdk = 37 // androidx.appfunctions 1.0.0-beta01 needs 37

    defaultConfig {
        applicationId = "com.cloudydaygames.goodintentions" // Play listing ID; the Kotlin namespace stays com.example.goodintentions
        minSdk        = 26
        targetSdk     = 36
        // CI passes -PversionCode=<n> so each Play upload is higher than the last; local builds use 1.
        versionCode   = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName   = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Google Maps key: MAPS_API_KEY in local.properties (never committed) or the
        // environment. Without it the app builds and runs; only the place map is off.
        val localProps = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        val mapsKey = localProps.getProperty("MAPS_API_KEY") ?: System.getenv("MAPS_API_KEY") ?: ""
        manifestPlaceholders["MAPS_API_KEY"] = mapsKey
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsKey\"")

        // Pro isn't sold yet (waiting on the LLC): every feature is free and the upgrade
        // card is hidden. Set to true once the good_intentions_pro product exists in Play.
        buildConfigField("boolean", "PRO_FOR_SALE", "false")
    }

    signingConfigs {
        create("release") {
            val props = Properties()
            val propsFile = rootProject.file("keystore.properties")
            if (propsFile.exists()) props.load(propsFile.inputStream())

            keyAlias      = props.getProperty("keyAlias")      ?: ""
            keyPassword   = props.getProperty("keyPassword")   ?: ""
            storeFile     = props.getProperty("storeFile")?.let { file(it) }
            storePassword = props.getProperty("storePassword") ?: ""
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix   = "-debug"
        }
        release {
            isMinifyEnabled   = true
            isShrinkResources = true
            signingConfig     = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Modern Kotlin compiler configuration (fixes the AGP deprecation warnings)
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.cardview)
    implementation(libs.androidx.material3)
    // UI — Material 3
    implementation(libs.material)
    implementation(libs.constraintlayout)
    implementation(libs.recyclerview)
    implementation(libs.viewpager2)

    // Architecture
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.activity.ktx)
    implementation(libs.fragment.ktx)
    implementation(libs.navigation.fragment)
    implementation(libs.navigation.ui)

    // Data
    implementation(libs.datastore.preferences)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Gemini: lets Gemini add intentions ("add dishes to my intentions"). Android 16+.
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)

    // Kotlin
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)

    // Billing
    implementation(libs.billing.ktx)

    // Background & Location (RESTORED)
    implementation(libs.play.services.location)
    // Google Maps, for drawing a place's perimeter. Needs MAPS_API_KEY (see README).
    implementation(libs.play.services.maps)
    implementation(libs.work.runtime.ktx)

    // Unit tests
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)

    // Instrumented tests
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.room.testing)
}

// Automatically uninstall the app before building to wipe all permission states
tasks.register<Exec>("nukeAndResetAppState") {
    // Dynamically look up the ApplicationExtension interface to get the SDK path safely in modern AGP
    val androidExtension = extensions.getByType<com.android.build.api.dsl.ApplicationExtension>()
    val sdkDir = providers.environmentVariable("ANDROID_HOME")
        .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
        .getOrElse(androidExtension.sdkComponents.sdkDirectory.get().asFile.absolutePath)

    val adbPath = "$sdkDir/platform-tools/adb"

    // Targets the correct debug package name dynamically incorporating the suffix
    commandLine(adbPath, "shell", "pm", "uninstall", "${androidExtension.defaultConfig.applicationId}.debug")

    // Prevents the build from failing if the app isn't installed yet
    isIgnoreExitValue = true
}
