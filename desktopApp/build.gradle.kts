import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin { jvmToolchain(21) }

val displayVersion = project.version.toString()
val versionParts = displayVersion.split('.').map(String::toInt)
// Always offset the major component so macOS installer versions stay monotonic
// across 0.x -> 1.x while satisfying JDK 21 jpackage's nonzero-major restriction.
val macPackageVersion = "${versionParts[0] + 1}.${versionParts[1]}.${versionParts[2]}"

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
}

compose.desktop {
    application {
        mainClass = "com.commit451.lognekko.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "LogNekko"
            packageVersion = displayVersion
            description = "A focused, local Android Logcat viewer"
            vendor = "Commit 451"
            modules("java.prefs", "jdk.unsupported")
            macOS {
                bundleID = "com.commit451.lognekko"
                packageVersion = macPackageVersion
                packageBuildVersion = macPackageVersion
                appCategory = "public.app-category.developer-tools"
                iconFile.set(project.file("icons/lognekko.icns"))
            }
            windows {
                iconFile.set(project.file("icons/lognekko.ico"))
                perUserInstall = true
                menuGroup = "LogNekko"
                shortcut = true
                upgradeUuid = "6f6fbfb7-0cdc-5f1c-9dd6-f2f1933df10b"
            }
            linux {
                iconFile.set(project.file("icons/lognekko.png"))
                packageName = "lognekko"
                appRelease = "1"
                shortcut = true
                menuGroup = "Development"
                appCategory = "devel"
            }
        }
    }
}

// jpackage 21 requires a nonzero macOS package major. Preserve the real product
// version in Finder/About metadata, then refresh only the outer ad-hoc signature.
// Distribution builds remain ad-hoc signed, not Developer ID signed/notarized.
val macAppImage = layout.buildDirectory.dir("compose/binaries/main/app/LogNekko.app").get().asFile
if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
    tasks.matching { it.name == "createDistributable" }.configureEach {
        val image = macAppImage // Capture a File, not the Gradle script object.
        val marketingVersion = displayVersion
        doLast {
            val plist = image.resolve("Contents/Info.plist")
            check(ProcessBuilder("/usr/bin/plutil", "-replace", "CFBundleShortVersionString", "-string", marketingVersion, plist.absolutePath).inheritIO().start().waitFor() == 0)
            check(ProcessBuilder("/usr/bin/codesign", "--force", "--sign", "-", "--preserve-metadata=entitlements", image.absolutePath).inheritIO().start().waitFor() == 0)
        }
    }
}
