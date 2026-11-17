import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

@CacheableTask
abstract class GenerateAppVersion : DefaultTask() {
    @get:Input abstract val versionName: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        // This task owns the directory; do not retain sources from an old package.
        outputDirectory.get().asFile.deleteRecursively()
        val target = outputDirectory.file("com/commit451/logneko/AppVersion.kt").get().asFile
        target.parentFile.mkdirs()
        target.writeText("package com.commit451.logneko\n\nobject AppVersion {\n    const val NAME = \"${versionName.get()}\"\n}\n")
    }
}

val generateAppVersion = tasks.register<GenerateAppVersion>("generateAppVersion") {
    versionName.set(project.version.toString())
    outputDirectory.set(layout.buildDirectory.dir("generated/appVersion/commonMain"))
}

kotlin {
    jvm()
    jvmToolchain(21)
    sourceSets {
        commonMain { kotlin.srcDir(generateAppVersion.flatMap { it.outputDirectory }) }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.materialIconsExtended)
            implementation(libs.compose.ui)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.androidx.datastore.preferences.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain.dependencies {
            implementation(libs.kotlinx.coroutinesSwing)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.testJunit)
            implementation(libs.compose.ui.test.junit4)
            implementation(compose.desktop.currentOs)
        }
    }
}

tasks.withType<Test>().configureEach {
    // Live ADB tests are opt-in and only accept an explicitly chosen device.
    val adb = System.getenv("LOGCAT_TEST_ADB") ?: ""
    val serial = System.getenv("LOGCAT_TEST_SERIAL") ?: ""
    val fixture = System.getenv("LOGCAT_TEST_FIXTURE_APK") ?: ""
    environment("LOGCAT_TEST_ADB", adb)
    environment("LOGCAT_TEST_SERIAL", serial)
    environment("LOGCAT_TEST_FIXTURE_APK", fixture)
    inputs.property("liveAdb", adb)
    inputs.property("liveSerial", serial)
    if (fixture.isNotBlank()) inputs.file(fixture).withPropertyName("logEmitterApk")
    outputs.upToDateWhen { serial.isBlank() }
    outputs.doNotCacheIf("Tests use a live Android device") { serial.isNotBlank() }
    testLogging { events("passed", "skipped", "failed") }
}
