import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask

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
val macSigningIdentity = providers.environmentVariable("LOGNEKO_SIGNING_IDENTITY").orNull?.takeIf(String::isNotBlank)
val macSigningKeychain = providers.environmentVariable("LOGNEKO_SIGNING_KEYCHAIN").orNull?.takeIf(String::isNotBlank)
val isMac = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
require((macSigningIdentity == null) == (macSigningKeychain == null)) {
    "Set both LOGNEKO_SIGNING_IDENTITY and LOGNEKO_SIGNING_KEYCHAIN, or neither for local development."
}
if (isMac && providers.environmentVariable("LOGNEKO_REQUIRE_SIGNING").orNull == "true") {
    require(macSigningIdentity != null) { "Release builds require a Developer ID signing identity; refusing an ad-hoc fallback." }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
    testImplementation(libs.kotlin.testJunit)
}

compose.desktop {
    application {
        mainClass = "com.commit451.logneko.MainKt"
        // Keep the bundled runtime and jpackage behavior independent of Gradle's JDK.
        javaHome = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
            vendor.set(JvmVendorSpec.AZUL)
        }.get().metadata.installationPath.asFile.absolutePath
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "LogNeko"
            packageVersion = displayVersion
            description = "A focused, local Android Logcat viewer"
            vendor = "Commit 451"
            modules("java.prefs", "jdk.unsupported")
            // Compose 1.13 otherwise removes fonts that previous packages included.
            stripJreFonts = false
            macOS {
                bundleID = "com.commit451.logneko"
                packageVersion = macPackageVersion
                packageBuildVersion = macPackageVersion
                appCategory = "public.app-category.developer-tools"
                iconFile.set(project.file("icons/logneko.icns"))
                signing {
                    sign.set(macSigningIdentity != null)
                    if (macSigningIdentity != null) {
                        identity.set(macSigningIdentity)
                        keychain.set(macSigningKeychain)
                    }
                }
            }
            windows {
                iconFile.set(project.file("icons/logneko.ico"))
                perUserInstall = true
                menuGroup = "LogNeko"
                shortcut = true
                upgradeUuid = "6f6fbfb7-0cdc-5f1c-9dd6-f2f1933df10b"
            }
            linux {
                iconFile.set(project.file("icons/logneko.png"))
                packageName = "logneko"
                appRelease = "1"
                shortcut = true
                menuGroup = "Development"
                appCategory = "devel"
            }
        }
    }
}

// jpackage 21 requires a nonzero macOS package major. Preserve the real product
// version before the FINAL signature. Never replace Developer ID with ad-hoc.
// Compose/jpackage sign nested libraries and the runtime using the same identity.
val macAppImage = layout.buildDirectory.dir("compose/binaries/main/app/LogNeko.app").get().asFile
if (isMac) {
    // Compose passes --icon when creating the app, but omits it when packaging
    // that existing --app-image. jpackage then uses Java's mascot for the DMG
    // volume (including Finder's title-bar icon), independently of the app icon.
    tasks.withType<AbstractJPackageTask>().configureEach {
        if (targetFormat == TargetFormat.Dmg) {
            freeArgs.add("--icon")
            freeArgs.add(iconFile.map { "\"${it.asFile.absolutePath}\"" })
        }
    }

    tasks.matching { it.name == "createDistributable" }.configureEach {
        val image = macAppImage // Capture a File, not the Gradle script object.
        val marketingVersion = displayVersion
        val signingIdentity = macSigningIdentity?.let { "Developer ID Application: $it" } ?: "-"
        val signingKeychain = macSigningKeychain
        doLast {
            val plist = image.resolve("Contents/Info.plist")
            check(ProcessBuilder("/usr/bin/plutil", "-replace", "CFBundleShortVersionString", "-string", marketingVersion, plist.absolutePath).inheritIO().start().waitFor() == 0)
            val command = mutableListOf("/usr/bin/codesign", "--force", "--sign", signingIdentity,
                "--options", "runtime", "--preserve-metadata=entitlements")
            if (signingKeychain != null) command.addAll(listOf("--timestamp", "--keychain", signingKeychain))
            command.add(image.absolutePath)
            check(ProcessBuilder(command).inheritIO().start().waitFor() == 0)
            check(ProcessBuilder("/usr/bin/codesign", "--verify", "--deep", "--strict", image.absolutePath).inheritIO().start().waitFor() == 0)
        }
    }
}
