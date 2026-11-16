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
        val target = outputDirectory.file("com/commit451/logcat/AppVersion.kt").get().asFile
        target.parentFile.mkdirs()
        target.writeText("package com.commit451.logcat\n\nobject AppVersion {\n    const val NAME = \"${versionName.get()}\"\n}\n")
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
    environment("LOGCAT_TEST_ADB", System.getenv("LOGCAT_TEST_ADB") ?: "")
    environment("LOGCAT_TEST_SERIAL", System.getenv("LOGCAT_TEST_SERIAL") ?: "")
    testLogging { events("passed", "skipped", "failed") }
}
