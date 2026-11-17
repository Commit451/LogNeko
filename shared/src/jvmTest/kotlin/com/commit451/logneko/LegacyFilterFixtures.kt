package com.commit451.logneko

import java.security.MessageDigest

/** Test-only writer for seeding/updating the pre-DataStore format. Never shipped. */
internal fun DesktopFilterSettings.saveActiveFilter(filter: LogFilter) {
    preferences.node("activeFilter").apply {
        put("query", filter.search)
        put("minimum", filter.minimum.name)
        putBoolean("matchCase", filter.matchCase)
        flush()
    }
}

/** Preserves historical writer behavior for the legacy-format compatibility tests. */
internal fun DesktopFilterSettings.saveFilters(filters: List<SavedLogFilter>) {
    require(filters.size <= 20)
    val pendingRepairs = savedFilters().filter { it.filter.validation != null }.associateBy { it.name }
    filters.forEach { saved ->
        require(saved.name.length <= 120)
        require((saved.filter.validation == null && saved.filter.compiled.name == saved.name) || pendingRepairs[saved.name] == saved)
    }
    val node = preferences.node("savedFilters")
    val keys = filters.associateBy { saved -> MessageDigest.getInstance("SHA-256").digest(saved.name.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) } }
    node.childrenNames().filter { it !in keys }.forEach { node.node(it).removeNode() }
    keys.forEach { (key, saved) ->
        if (saved.filter.validation != null) return@forEach
        node.node(key).apply {
            put("name", saved.name); put("query", saved.filter.search)
            remove("tag"); remove("pid")
            put("minimum", saved.filter.minimum.name); putBoolean("matchCase", saved.filter.matchCase)
        }
    }
    node.flush()
}
