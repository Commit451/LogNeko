package com.commit451.logneko

import java.util.prefs.Preferences

/** Read-only legacy importer. All new filter writes go to AndroidX DataStore. */
internal class DesktopFilterSettings(internal val preferences: Preferences) {
    fun activeFilter(): LogFilter {
        if (!preferences.nodeExists("activeFilter")) return LogFilter()
        val node = preferences.node("activeFilter")
        return LogFilter(
            search = node.get("query", ""),
            minimum = LogLevel.entries.firstOrNull { it.name == node.get("minimum", "") } ?: LogLevel.VERBOSE,
            matchCase = node.getBoolean("matchCase", false),
        )
    }

    fun savedFilters(): List<SavedLogFilter> {
        if (!preferences.nodeExists("savedFilters")) return emptyList()
        val node = preferences.node("savedFilters")
        return node.childrenNames().mapNotNull { key ->
            val child = node.node(key)
            val name = child.get("name", "")
            val query = child.get("query", "")
            val matchCase = child.getBoolean("matchCase", false)
            // Validate the rest of a legacy query without executing or changing
            // its retired alias. The real query stays visible and fails closed
            // until the user chooses an explicit package and saves it again.
            val retired = runCatching { QueryLexer.tokens(query).filter { it.isRetiredPackageAlias } }.getOrElse { return@mapNotNull null }
            val validationQuery = retired.asReversed().fold(query) { text, token ->
                text.replaceRange(token.start, token.end, (if (token.negated) "-" else "") + "package=:x")
            }
            val original = LogQuery.compile(validationQuery, matchCase)
            if (name.isBlank() || original.error != null || original.name != name) return@mapNotNull null
            val tag = child.get("tag", "").trim()
            val legacyPid = child.get("pid", "")
            // Validate legacy numeric values before translating them; never turn a
            // malformed saved PID into a broader filter by silently dropping it.
            val pid = if (legacyPid.isBlank()) null else {
                legacyPid.toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            }
            val minimum = LogLevel.entries.firstOrNull { it.name == child.get("minimum", "VERBOSE") } ?: LogLevel.VERBOSE
            val hasMinimum = minimum != LogLevel.VERBOSE && minimum != LogLevel.UNKNOWN
            val migratedQuery = if (tag.isEmpty() && pid == null && !hasMinimum) query else buildList {
                // Appending same-key terms with whitespace would OR them into the
                // original query. These old controls were always additional ANDs.
                if (query.isNotBlank()) add("($query)")
                if (tag.isNotEmpty()) add("tag:${quoteQueryValue(tag)}")
                if (pid != null) add("pid:$pid")
                // The sidebar is gone: make every old severity restriction visible
                // and editable in the query, without OR-ing it with existing levels.
                if (hasMinimum) add("level:${minimum.name}")
            }.joinToString(" & ")
            val filter = LogFilter(
                search = migratedQuery,
                matchCase = matchCase,
            )
            // Keep retired aliases and over-budget combined legacy controls as
            // editable errors instead of silently losing those saved filters.
            SavedLogFilter(name, filter)
        }.sortedBy { it.name }.take(20)
    }
}
