import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.androidx.remote.creation)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
}

/** Puts the widgets of the community gallery into the one file that the app downloads. */
val galleryIndex = tasks.register("galleryIndex") {
    val widgets = rootProject.fileTree("gallery/widgets") { include("*.json") }
    val index = rootProject.file("gallery/index.json")
    inputs.files(widgets)
    outputs.file(index)
    doLast {
        val entries = widgets.files.sortedBy { it.name }.joinToString(",\n") { it.readText().trim() }
        index.writeText("{ \"schema\": 1, \"widgets\": [\n$entries\n] }\n")
    }
}

// The tests read these too.
tasks.test {
    mustRunAfter(galleryIndex)
    inputs.files(rootProject.fileTree("gallery"), rootProject.fileTree("app/src/main/assets/presets"))
}
