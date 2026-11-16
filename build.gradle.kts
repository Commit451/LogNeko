plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
}

val appVersion = providers.gradleProperty("appVersion").get()
require(Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matches(appVersion)) {
    "appVersion must be MAJOR.MINOR.PATCH without a v prefix or leading zeroes."
}
val versionParts = appVersion.split('.').map { it.toIntOrNull() ?: error("appVersion component is too large.") }
require(versionParts[0] in 0..255 && versionParts[1] in 0..255 && versionParts[2] in 0..65535) {
    "appVersion exceeds Windows installer limits (255.255.65535)."
}
allprojects { version = appVersion }