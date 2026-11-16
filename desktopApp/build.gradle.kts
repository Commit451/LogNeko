import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
}

compose.desktop {
    application {
        mainClass = "com.commit451.logcat.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "LogNekko"
            packageVersion = "0.1.0"
            description = "A focused, local Android Logcat viewer"
            vendor = "Commit 451"
            modules("java.prefs", "jdk.unsupported")
            // JDK 21's macOS jpackage rejects a zero major version. Keep its
            // internal package/build number separate from the visible v0.1.0.
            macOS {
                bundleID = "com.commit451.logcat"
                packageVersion = "1.0.0"
                packageBuildVersion = "1.0.0"
                appCategory = "public.app-category.developer-tools"
                iconFile.set(project.file("icons/lognekko.icns"))
            }
            windows { iconFile.set(project.file("icons/lognekko.ico")) }
            linux { iconFile.set(project.file("icons/lognekko.png")) }
        }
    }
}

// jpackage 21 requires a nonzero macOS package major. Preserve the real product
// version in Finder/About metadata, then refresh only the outer ad-hoc signature.
// These v0.1 builds are local/unsigned distribution builds, not notarized releases.
val macAppImage = layout.buildDirectory.dir("compose/binaries/main/app/LogNekko.app").get().asFile
if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
    tasks.matching { it.name == "createDistributable" }.configureEach {
        val image = macAppImage // Capture a File, not the Gradle script object.
        doLast {
            val plist = image.resolve("Contents/Info.plist")
            check(ProcessBuilder("/usr/bin/plutil", "-replace", "CFBundleShortVersionString", "-string", "0.1.0", plist.absolutePath).inheritIO().start().waitFor() == 0)
            check(ProcessBuilder("/usr/bin/codesign", "--force", "--sign", "-", "--preserve-metadata=entitlements", image.absolutePath).inheritIO().start().waitFor() == 0)
        }
    }
}
