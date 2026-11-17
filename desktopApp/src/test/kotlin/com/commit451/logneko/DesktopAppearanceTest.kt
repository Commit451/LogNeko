package com.commit451.logneko

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopAppearanceTest {
    @Test
    fun startupMakesNativeChromeFollowTheSystemTheme() {
        val appearanceProperty = "apple.awt.application.appearance"
        val previousAppearance = System.getProperty(appearanceProperty)
        try {
            System.clearProperty(appearanceProperty)

            // Exercise the real entry point without starting Compose or an AWT window.
            main(arrayOf("--version"))

            assertEquals(
                "system",
                System.getProperty(appearanceProperty),
                "Native macOS chrome must follow the system theme rather than defaulting to light",
            )
        } finally {
            if (previousAppearance == null) {
                System.clearProperty(appearanceProperty)
            } else {
                System.setProperty(appearanceProperty, previousAppearance)
            }
        }
    }
}
