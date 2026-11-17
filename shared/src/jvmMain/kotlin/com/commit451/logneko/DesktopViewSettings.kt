package com.commit451.logneko

import java.util.prefs.Preferences

/** Presentation-only preference; capture, filters, and log contents remain untouched. */
class DesktopViewSettings(preferences: Preferences) {
    private val view = preferences.node("view")
    fun softWrap(): Boolean = view.getBoolean("softWrap", false)
    fun saveSoftWrap(enabled: Boolean) {
        view.putBoolean("softWrap", enabled)
        view.flush()
    }
}
