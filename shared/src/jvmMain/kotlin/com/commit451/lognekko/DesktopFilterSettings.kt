package com.commit451.lognekko

import java.security.MessageDigest
import java.util.prefs.Preferences

/** Only explicit user settings and saved queries are persisted, never captured logs. */
class DesktopFilterSettings(private val preferences: Preferences) {
    fun myPackages(): Set<String> = preferences.get("myPackages", "").split('\n').filter(String::isNotBlank).toSet()

    fun saveMyPackages(packages: Set<String>) {
        require(packages.size <= 20 && packages.all { it.length <= 255 })
        preferences.put("myPackages", packages.sorted().joinToString("\n"))
        preferences.flush()
    }

    fun savedFilters(): List<SavedLogFilter> {
        val node = preferences.node("savedFilters")
        return node.childrenNames().mapNotNull { key ->
            val child = node.node(key)
            val name = child.get("name", "")
            val filter = LogFilter(
                search = child.get("query", ""), tag = child.get("tag", ""), pid = child.get("pid", ""),
                minimum = LogLevel.entries.firstOrNull { it.name == child.get("minimum", "VERBOSE") } ?: LogLevel.VERBOSE,
                matchCase = child.getBoolean("matchCase", false),
            )
            if (name.isBlank() || filter.validation != null || filter.compiled.name != name) null else SavedLogFilter(name, filter)
        }.sortedBy { it.name }.take(20)
    }

    fun saveFilters(filters: List<SavedLogFilter>) {
        require(filters.size <= 20)
        require(filters.all { it.filter.search.length <= 4096 && it.filter.tag.length <= 4096 && it.name.length <= 120 })
        val node = preferences.node("savedFilters")
        val keys = filters.associateBy { saved -> MessageDigest.getInstance("SHA-256").digest(saved.name.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) } }
        filters.forEach { require(it.filter.validation == null && it.filter.compiled.name == it.name) }
        node.childrenNames().filter { it !in keys }.forEach { node.node(it).removeNode() }
        keys.forEach { (key, saved) ->
            node.node(key).apply {
                put("name", saved.name); put("query", saved.filter.search); put("tag", saved.filter.tag); put("pid", saved.filter.pid)
                put("minimum", saved.filter.minimum.name); putBoolean("matchCase", saved.filter.matchCase)
            }
        }
        node.flush()
    }
}
