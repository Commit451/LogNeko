package com.commit451.logneko

/** Query syntax follows Android Studio Logcat; plain adjacent words remain a phrase. */
data class FilterContext(val nowMillis: Long)

data class SavedLogFilter(val name: String, val filter: LogFilter)

class QueryEvaluationException(message: String) : RuntimeException(message)
internal fun interface QueryPattern { fun contains(text: String): Boolean }
internal expect fun compileQueryPattern(pattern: String, matchCase: Boolean): QueryPattern

class CompiledLogQuery internal constructor(
    private val predicate: (LogEntry, FilterContext) -> Boolean,
    val error: String? = null,
    val name: String? = null,
    val hasAge: Boolean = false,
    val needsIdentity: Boolean = false,
) {
    fun matches(entry: LogEntry, context: FilterContext): Boolean = error == null && predicate(entry, context)
}

internal enum class QueryTokenKind { TERM, AND, OR, OPEN, CLOSE }
internal data class QueryToken(
    val kind: QueryTokenKind, val start: Int, val end: Int,
    val key: String? = null, val value: String = "", val valueStart: Int = start,
    val negated: Boolean = false, val mode: Char? = null, val quoted: Boolean = false,
)

// Recognize the retired spelling only to reject it, never as a live alias.
internal val QueryToken.isRetiredPackageAlias: Boolean
    get() = key == "package" && mode == null && value == "mine"

internal const val REMOVED_PACKAGE_ALIAS_MESSAGE =
    "package:mine was removed. Choose an explicit package, such as package:com.example.app."

internal object QueryLexer {
    val textKeys = setOf("line", "message", "package", "process", "tag")
    val keys = textKeys + setOf("age", "level", "is", "name", "pid")
    private val keyPrefix = Regex("(-?)([A-Za-z]+)([~=]?):")

    fun tokens(text: String, strict: Boolean = true): List<QueryToken> {
        val result = mutableListOf<QueryToken>()
        var index = 0
        while (index < text.length) {
            if (text[index].isWhitespace()) { index++; continue }
            val start = index
            val special = when (text[index]) {
                '&' -> QueryTokenKind.AND; '|' -> QueryTokenKind.OR
                '(' -> QueryTokenKind.OPEN; ')' -> QueryTokenKind.CLOSE
                else -> null
            }
            if (special != null) { result += QueryToken(special, index, ++index); continue }
            val prefix = keyPrefix.find(text, index)?.takeIf { it.range.first == index && it.groupValues[2].lowercase() in keys }
            val key = prefix?.groupValues?.get(2)?.lowercase()
            val mode = prefix?.groupValues?.get(3)?.firstOrNull()
            val negated = prefix?.groupValues?.get(1) == "-"
            if (prefix != null) {
                index = prefix.range.last + 1
                while (index < text.length && text[index].isWhitespace()) index++
            }
            val valueStart = index
            val quote = text.getOrNull(index)?.takeIf { it == '\'' || it == '"' }
            val value = StringBuilder()
            if (quote != null) index++
            var closed = quote == null
            while (index < text.length) {
                val ch = text[index]
                if (quote != null && ch == quote) { index++; closed = true; break }
                if (quote == null && (ch.isWhitespace() || ch == '(' || ch == ')')) break
                if (ch == '\\' && index + 1 < text.length) {
                    val next = text[index + 1]
                    if (next == quote || next.isWhitespace() || (mode != '~' && (next == '\\' || next == ':' || next == '"' || next == '\''))) {
                        value.append(next); index += 2; continue
                    }
                }
                value.append(ch); index++
            }
            if (strict && !closed) throw IllegalArgumentException("Close the quoted value near character ${start + 1}.")
            if (strict && key != null && value.isEmpty() && quote == null) throw IllegalArgumentException("Add a value after $key:.")
            if (index == start) { index++ } // Lenient completion must always make progress.
            result += QueryToken(QueryTokenKind.TERM, start, index, key, value.toString(), valueStart, negated, mode, quote != null)
        }
        return result
    }
}

object LogQuery {
    private val firebaseTags = setOf(
        "AppInstallOperation", "AppInviteActivity", "AppInviteAgent", "AppInviteAnalytics", "AppInviteLogger",
        "BackgroundTask", "ClassMapper", "Connection", "DataOperation", "EventRaiser", "FA", "FirebaseAppIndex",
        "FirebaseDatabase", "FirebaseInstanceId", "FirebaseMessaging", "FirebaseRemoteConfig", "NetworkRequest",
        "Persistence", "PersistentConnection", "RepoOperation", "RunLoop", "StorageTask", "SyncTree", "Transaction", "WebSocket",
    )
    val isValues = listOf("crash", "stacktrace", "firebase", "verbose", "debug", "info", "warn", "error", "assert")
    val levelValues = listOf("VERBOSE", "DEBUG", "INFO", "WARN", "ERROR", "ASSERT")

    fun compile(text: String, matchCase: Boolean = false): CompiledLogQuery = try {
        require(text.length <= 4096) { "Filter queries are limited to 4,096 characters." }
        Parser(text, QueryLexer.tokens(text), matchCase).compile()
    } catch (e: IllegalArgumentException) {
        CompiledLogQuery({ _, _ -> false }, error = e.message ?: "Invalid filter query.")
    }

    fun level(value: String): LogLevel? = when (value.uppercase()) {
        "V", "VERBOSE" -> LogLevel.VERBOSE; "D", "DEBUG" -> LogLevel.DEBUG
        "I", "INFO" -> LogLevel.INFO; "W", "WARN", "WARNING" -> LogLevel.WARN
        "E", "ERROR" -> LogLevel.ERROR; "A", "F", "ASSERT", "FATAL" -> LogLevel.FATAL
        else -> null
    }

    private data class Node(
        val matches: (LogEntry, FilterContext) -> Boolean,
        val group: String? = null, val bare: String? = null, val start: Int = 0, val end: Int = 0,
    )

    private class Parser(val source: String, val tokens: List<QueryToken>, val matchCase: Boolean) {
        var index = 0
        var depth = 0
        var name: String? = null
        var hasAge = false
        var needsIdentity = false

        fun compile(): CompiledLogQuery {
            require(tokens.size <= 256) { "Too many filter terms." }
            val root = sequence()
            require(index == tokens.size) { "Unexpected closing parenthesis." }
            return CompiledLogQuery(root.matches, name = name, hasAge = hasAge, needsIdentity = needsIdentity)
        }

        fun sequence(): Node {
            val nodes = mutableListOf<Node>()
            while (index < tokens.size && tokens[index].kind != QueryTokenKind.CLOSE) {
                val node = or()
                val previous = nodes.lastOrNull()
                if (node.bare != null && previous?.bare != null) {
                    val phrase = previous.bare + source.substring(previous.end, node.start) + node.bare
                    nodes[nodes.lastIndex] = literal(phrase).copy(bare = phrase, start = previous.start, end = node.end)
                } else nodes += node
            }
            val groups = linkedMapOf<String, MutableList<Node>>()
            nodes.forEachIndexed { i, node -> groups.getOrPut(node.group ?: "#$i") { mutableListOf() }.add(node) }
            return Node({ row, context -> groups.values.all { group -> group.any { it.matches(row, context) } } })
        }

        fun or(): Node {
            var left = and()
            while (tokens.getOrNull(index)?.kind == QueryTokenKind.OR) {
                index++
                val right = and()
                val before = left
                left = Node({ row, ctx -> before.matches(row, ctx) || right.matches(row, ctx) })
            }
            return left
        }

        fun and(): Node {
            var left = atom()
            while (tokens.getOrNull(index)?.kind == QueryTokenKind.AND) {
                index++
                val right = atom()
                val before = left
                left = Node({ row, ctx -> before.matches(row, ctx) && right.matches(row, ctx) })
            }
            return left
        }

        fun atom(): Node {
            val token = tokens.getOrNull(index++) ?: throw IllegalArgumentException("Add a filter after the operator.")
            if (token.kind == QueryTokenKind.OPEN) {
                require(++depth <= 32) { "Filter parentheses are nested too deeply." }
                require(tokens.getOrNull(index)?.kind != QueryTokenKind.CLOSE) { "Empty parentheses are not a filter." }
                val nested = sequence()
                require(tokens.getOrNull(index)?.kind == QueryTokenKind.CLOSE) { "Close the filter parentheses." }
                index++; depth--
                return nested
            }
            require(token.kind == QueryTokenKind.TERM) { "Expected a filter near character ${token.start + 1}." }
            if (token.key == null) return literal(token.value).copy(bare = token.value.takeUnless { token.quoted }, start = token.start, end = token.end)
            val key = token.key
            require(!token.isRetiredPackageAlias) { REMOVED_PACKAGE_ALIAS_MESSAGE }
            if (key !in QueryLexer.textKeys && key != "pid") require(!token.negated && token.mode == null) { "$key: does not support negation or match modifiers." }
            val predicate: (LogEntry, FilterContext) -> Boolean = when (key) {
                "name" -> {
                    require(token.value.length <= 120) { "Filter names are limited to 120 characters." }
                    name = token.value.takeIf { it.isNotBlank() }
                    ({ _: LogEntry, _: FilterContext -> true })
                }
                "level" -> {
                    val minimum = level(token.value) ?: throw IllegalArgumentException("Unknown level '${token.value}'. Use VERBOSE, DEBUG, INFO, WARN, ERROR, or ASSERT.")
                    ({ row: LogEntry, _: FilterContext -> row.level.priority >= minimum.priority })
                }
                "pid" -> {
                    require(token.mode == null || token.mode == '=') { "pid: matches an exact process ID; regex is not supported." }
                    val pid = token.value.toIntOrNull()
                    require(token.value.isNotEmpty() && token.value.all { it in '0'..'9' } && pid != null && pid >= 0) {
                        "PID must be a non-negative whole number from 0 to 2147483647 (for example, pid:1234)."
                    }
                    ({ row: LogEntry, _: FilterContext -> row.pid == pid })
                }
                "age" -> {
                    val duration = Regex("([0-9]+)([smhd])").matchEntire(token.value)
                        ?: throw IllegalArgumentException("Use an age such as 30s, 5m, 1h, or 1d.")
                    val amount = duration.groupValues[1].toLongOrNull() ?: throw IllegalArgumentException("Age is too large.")
                    val multiplier = when (duration.groupValues[2]) { "s" -> 1_000L; "m" -> 60_000L; "h" -> 3_600_000L; else -> 86_400_000L }
                    require(amount <= Long.MAX_VALUE / multiplier) { "Age is too large." }
                    val millis = amount * multiplier
                    hasAge = true
                    ({ row: LogEntry, ctx: FilterContext -> row.timestampMillis?.let { ctx.nowMillis - it <= millis } == true })
                }
                "is" -> when (val value = token.value.lowercase()) {
                    "crash" -> { row, _ -> row.isCrash }
                    "stacktrace" -> { row, _ -> row.isStacktrace }
                    "firebase" -> { row, _ -> row.tag in firebaseTags }
                    else -> {
                        val exact = level(value) ?: throw IllegalArgumentException("Unknown is: value. Use crash, stacktrace, firebase, or a log level.")
                        ({ row: LogEntry, _: FilterContext -> row.level == exact })
                    }
                }
                else -> {
                    if (key == "package" || key == "process") needsIdentity = true
                    val pattern = if (token.mode == '~') compileQueryPattern(token.value, matchCase) else null
                    val test: (String) -> Boolean = { value ->
                        when {
                            pattern != null -> pattern.contains(value)
                            token.mode == '=' -> value.equals(token.value, ignoreCase = !matchCase)
                            else -> value.contains(token.value, ignoreCase = !matchCase)
                        }
                    }
                    ({ row: LogEntry, _: FilterContext -> test(when (key) { "tag" -> row.tag; "package" -> row.packageName.orEmpty(); "process" -> row.processName.orEmpty(); "message" -> row.message; else -> row.asText() }) })
                }
            }
            return Node(
                matches = if (token.negated) ({ row, ctx -> !predicate(row, ctx) }) else predicate,
                group = key.takeUnless { token.negated || key == "name" },
            )
        }

        fun literal(text: String) = Node({ row, _ -> row.asText().contains(text, ignoreCase = !matchCase) })
    }
}

internal fun quoteQueryValue(value: String): String =
    if (value.isNotEmpty() && value.none { it.isWhitespace() || it in "()&|\"'\\" }) value
    else "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

data class QuerySuggestion(val label: String, val description: String, val replacement: String, val start: Int, val end: Int) {
    fun apply(text: String): Pair<String, Int> =
        (text.take(start) + replacement + text.drop(end)) to (start + replacement.length)
}

object QueryCompletion {
    val keyDescriptions = linkedMapOf(
        "age:" to "Filter by max age", "is:" to "Filter by type of log message", "level:" to "Filter by minimum log level",
        "line:" to "Log line contains string", "message:" to "Log message contains string", "name:" to "Name this saved filter",
        "package:" to "Package name contains string",
        "pid:" to "Exact process ID", "process:" to "Process name contains string", "tag:" to "Log tag contains string",
    )

    fun suggestions(text: String, caret: Int, packages: List<String> = emptyList(), processes: List<String> = emptyList(), tags: List<String> = emptyList()): List<QuerySuggestion> {
        if (text.length > 4096) return emptyList()
        val cursor = caret.coerceIn(0, text.length)
        val token = QueryLexer.tokens(text, strict = false).lastOrNull { it.kind == QueryTokenKind.TERM && cursor in it.start..it.end }
        val start = token?.start ?: cursor
        val end = token?.end ?: cursor
        val raw = text.substring(start, cursor)
        val key = token?.key
        if (key != null && cursor >= token.valueStart) {
            if (token.mode == '~') return emptyList()
            val prefix = raw.substringAfter(':').trimStart().trimStart('"', '\'')
            val values = when (key) {
                "level" -> LogQuery.levelValues
                "is" -> LogQuery.isValues
                "age" -> if (prefix.isNotEmpty() && prefix.all(Char::isDigit)) listOf("${prefix}s", "${prefix}m", "${prefix}h", "${prefix}d") else listOf("30s", "5m", "1h", "1d")
                "package" -> packages
                "process" -> processes
                "tag" -> tags
                else -> emptyList()
            }
            val head = (if (token.negated) "-" else "") + key + (token.mode?.toString() ?: "") + ":"
            return values.distinct().filter { it.contains(prefix, ignoreCase = true) }.take(12).map { value ->
                // A device can literally have an application ID "mine". Insert an
                // explicit exact match instead of resurrecting the retired alias.
                val valueHead = if (key == "package" && token.mode == null && value == "mine") head.dropLast(1) + "=:" else head
                QuerySuggestion(valueHead + value, "Filter $key", valueHead + quoteQueryValue(value), start, end)
            }
        }
        if (token?.quoted == true) return emptyList()
        val negated = raw.startsWith('-')
        val modifier = raw.firstOrNull { it == '~' || it == '=' }
        return keyDescriptions.entries.mapNotNull { (keyText, hint) ->
            val base = keyText.substringBefore(':')
            if (negated && base !in QueryLexer.textKeys && base != "pid") return@mapNotNull null
            if (modifier != null && base !in QueryLexer.textKeys && !(base == "pid" && modifier == '=')) return@mapNotNull null
            val label = (if (negated) "-" else "") + if (modifier != null) "$base$modifier:" else keyText
            if (!label.startsWith(raw, ignoreCase = true)) return@mapNotNull null
            QuerySuggestion(label, hint, label, start, end)
        }
    }
}
