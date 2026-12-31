package com.example.data.intelligence

import java.util.Locale

/**
 * Unicode-aware whole-word and multi-word phrase matcher safe for Latin, Bengali, Devanagari,
 * Arabic, and other scripts that use combining vowel signs / diacritics.
 *
 * Unlike regex `\b` or `Character.isLetterOrDigit`, this treats Unicode combining marks
 * (`NON_SPACING_MARK`, `COMBINING_SPACING_MARK`, `ENCLOSING_MARK`) as part of the surrounding
 * word so Bengali words like `"রাত"` do not falsely match inside `"রাতের"` and `"বৃষ্ট"` does
 * not match inside `"বৃষ্টি"`, while ASCII terms like `"edit"`, `"night"`, and `"rain"` do
 * not match inside `"meditation"`, `"knight"`, or `"train"`.
 */
object UnicodeWordMatcher {

    fun isWordCodePoint(codePoint: Int): Boolean {
        if (Character.isLetterOrDigit(codePoint)) return true
        return when (Character.getType(codePoint).toByte()) {
            Character.NON_SPACING_MARK,
            Character.COMBINING_SPACING_MARK,
            Character.ENCLOSING_MARK -> true
            else -> false
        }
    }

    /**
     * Returns true if [rawTerm] occurs in [rawText] as a whole word or whole phrase (case-insensitive).
     */
    fun containsWholeTerm(rawText: String, rawTerm: String): Boolean {
        if (rawText.isEmpty()) return false
        val term = rawTerm.trim().lowercase(Locale.ROOT)
        if (term.isEmpty()) return false
        val text = rawText.lowercase(Locale.ROOT)
        return containsWholeTermNormalized(text, term)
    }

    /**
     * Returns true if any term in [terms] occurs in [rawText] as a whole word or phrase.
     */
    fun containsAnyWholeTerm(rawText: String, terms: Iterable<String>): Boolean {
        if (rawText.isEmpty()) return false
        val text = rawText.lowercase(Locale.ROOT)
        for (rawTerm in terms) {
            val term = rawTerm.trim().lowercase(Locale.ROOT)
            if (term.isNotEmpty() && containsWholeTermNormalized(text, term)) {
                return true
            }
        }
        return false
    }

    /**
     * Vararg overload for normalized (already lowercased) or raw text.
     */
    fun containsAnyWholeTerm(rawText: String, vararg terms: String): Boolean {
        if (rawText.isEmpty()) return false
        val text = rawText.lowercase(Locale.ROOT)
        for (rawTerm in terms) {
            val term = rawTerm.trim().lowercase(Locale.ROOT)
            if (term.isNotEmpty() && containsWholeTermNormalized(text, term)) {
                return true
            }
        }
        return false
    }

    private fun containsWholeTermNormalized(text: String, term: String): Boolean {
        var searchFrom = 0
        val termLen = term.length
        val textLen = text.length
        while (searchFrom <= textLen - termLen) {
            val idx = text.indexOf(term, searchFrom)
            if (idx < 0) return false
            val end = idx + termLen
            val leftOk = idx == 0 || !isWordCodePoint(text.codePointBefore(idx))
            val rightOk = end == textLen || !isWordCodePoint(text.codePointAt(end))
            if (leftOk && rightOk) return true
            searchFrom = idx + Character.charCount(text.codePointAt(idx))
        }
        return false
    }
}
