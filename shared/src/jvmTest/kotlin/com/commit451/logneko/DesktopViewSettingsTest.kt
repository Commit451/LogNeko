package com.commit451.logneko

import org.junit.Test
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.*

class DesktopViewSettingsTest {
    @Test fun defaultIsOffAndBothChoicesSurviveNewStoresWithoutChangingOtherSettings() {
        val node = Preferences.userRoot().node("com/commit451/logneko-tests/${UUID.randomUUID()}")
        try {
            node.put("adbPath", "/synthetic/adb")
            node.node("columns").putBoolean("includeDateInTime", false)
            assertFalse(DesktopViewSettings(node).softWrap())
            DesktopViewSettings(node).saveSoftWrap(true)
            assertTrue(DesktopViewSettings(Preferences.userRoot().node(node.absolutePath())).softWrap())
            DesktopViewSettings(node).saveSoftWrap(false)
            assertFalse(DesktopViewSettings(Preferences.userRoot().node(node.absolutePath())).softWrap())
            assertEquals("/synthetic/adb", node.get("adbPath", ""))
            assertFalse(DesktopColumnSettings(node).includeDateInTime())
        } finally { node.removeNode(); Preferences.userRoot().flush() }
    }
}
