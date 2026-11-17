package com.commit451.logneko

import java.security.MessageDigest
import java.util.prefs.Preferences

/** Only explicit user settings and saved queries are persisted, never captured logs. */
class DesktopFilterSettings(private val preferences: Preferences) {
    fun savedFilters(): List<SavedLogFilter> {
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

    fun saveFilters(filters: List<SavedLogFilter>) {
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
            // Preserve the original preference fields until the user repairs the
            // legacy query. Other saves/deletes must still work.
            if (saved.filter.validation != null) return@forEach
            node.node(key).apply {
                put("name", saved.name); put("query", saved.filter.search)
                remove("tag"); remove("pid")
                put("minimum", saved.filter.minimum.name); putBoolean("matchCase", saved.filter.matchCase)
            }
        }
        node.flush()
    }
}
