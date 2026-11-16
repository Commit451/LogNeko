package com.commit451.lognekko

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** Keep Java regex compatibility without allowing pathological patterns to hang a filter worker. */
internal actual fun compileQueryPattern(pattern: String, matchCase: Boolean): QueryPattern {
    require(pattern.length <= 1024) { "Regular expressions are limited to 1,024 characters." }
    val compiled = try {
        Pattern.compile(pattern, if (matchCase) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    } catch (e: PatternSyntaxException) {
        throw IllegalArgumentException("Invalid regular expression: ${e.description}")
    } catch (_: StackOverflowError) {
        throw IllegalArgumentException("Regular expression is too deeply nested.")
    }
    return QueryPattern { text ->
        try {
            compiled.matcher(DeadlineText(text, System.nanoTime() + 50_000_000L)).find()
        } catch (_: StackOverflowError) {
            throw QueryEvaluationException("Regular expression is too complex; simplify it.")
        }
    }
}

private class DeadlineText(private val value: String, private val deadline: Long) : CharSequence {
    private var accesses = 0
    private fun checkBudget() {
        if (++accesses and 127 == 0 && (Thread.currentThread().isInterrupted || System.nanoTime() > deadline)) {
            throw QueryEvaluationException("Regular expression took too long; simplify it.")
        }
    }
    override val length: Int get() { checkBudget(); return value.length }
    override fun get(index: Int): Char { checkBudget(); return value[index] }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = DeadlineText(value.substring(startIndex, endIndex), deadline)
    override fun toString(): String = value
}
