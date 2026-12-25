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

/** Looks at the widgets that people want to publish. It is not part of the app. See .github/workflows/community.yml. */
val community: SourceSet = sourceSets.create("community") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().runtimeClasspath
}

dependencies {
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.androidx.remote.creation)

    testImplementation(community.output)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
}

tasks.register<JavaExec>("checkWidget") {
    description = "Writes down what is wrong with a drawing: -Pdrawing=<file> -Preport=<file>"
    classpath = community.runtimeClasspath
    mainClass = "dev.tessera.core.community.CheckKt"
    maxHeapSize = "512m"
    args(listOf("drawing", "report").map { providers.gradleProperty(it).map { path -> rootProject.file(path).path }.getOrElse("") })
}
