import com.android.build.api.dsl.ApplicationExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

/** Has the version, the key and the versions of Android that both apps share. */
val tessera = evaluationDependsOn(":app").extensions.getByType<ApplicationExtension>()

android {
    namespace = "dev.tessera.music"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "dev.tessera.music"
        minSdk = tessera.defaultConfig.minSdk
        targetSdk = tessera.defaultConfig.targetSdk
        versionCode = tessera.defaultConfig.versionCode
        versionName = tessera.defaultConfig.versionName
    }

    signingConfigs {
        tessera.signingConfigs.findByName("release")?.let { key -> create("release") { initWith(key) } }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint { ignoreTestSources = true }

    testOptions { unitTests { isIncludeAndroidResources = true } }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
