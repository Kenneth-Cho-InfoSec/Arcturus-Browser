package com.arcturus.browser.userscript

/**
 * Structural checks for the `// ==UserScript==` metadata block. Returns issues with 1-based
 * line numbers so the editor can jump to them. Does not execute anything.
 */
object UserScriptMetadataValidator {

    enum class Kind {
        MISSING_BLOCK,
        MISSING_NAME,
        NO_MATCH,
        INVALID_MATCH,
        INVALID_INCLUDE,
        DUPLICATE_KEY,
        UNKNOWN_RUN_AT,
        BLANK_GRANT,
    }

    data class Issue(val kind: Kind, val line: Int, val detail: String = "")

    private val HEADER_LINE = Regex("^\\s*//\\s*@([^\\s]+)(?:\\s+(.*?))?\\s*$")
    private val RUN_AT_VALUES = setOf(
        "document-start", "document-body", "document-end", "document-idle", "context-menu",
    )

    fun validate(source: String): List<Issue> {
        val lines = source.lines()
        val start = lines.indexOfFirst { it.contains("==UserScript==") }
        if (start < 0) return listOf(Issue(Kind.MISSING_BLOCK, 1))
        val end = (start + 1 until lines.size).firstOrNull { lines[it].contains("==/UserScript==") }
            ?: return listOf(Issue(Kind.MISSING_BLOCK, start + 1))

        // key, value, 1-based line
        val entries = mutableListOf<Triple<String, String, Int>>()
        for (index in start + 1 until end) {
            val match = HEADER_LINE.matchEntire(lines[index]) ?: continue
            entries += Triple(match.groupValues[1].lowercase(), match.groupValues[2].trim(), index + 1)
        }

        val issues = mutableListOf<Issue>()
        if (entries.none { it.first == "name" && it.second.isNotBlank() }) {
            issues += Issue(Kind.MISSING_NAME, start + 1)
        }
        val matches = entries.filter { it.first == "match" }
        val includes = entries.filter { it.first == "include" }
        if (matches.isEmpty() && includes.isEmpty()) {
            issues += Issue(Kind.NO_MATCH, start + 1)
        }
        matches.forEach { (_, value, line) ->
            if (!isValidMatchPattern(value)) issues += Issue(Kind.INVALID_MATCH, line, value)
        }
        includes.forEach { (_, value, line) ->
            if (value.isBlank()) issues += Issue(Kind.INVALID_INCLUDE, line, value)
        }
        entries.groupBy { it.first to it.second }
            .filterValues { it.size > 1 }
            .forEach { (keyAndValue, duplicates) ->
                issues += Issue(
                    Kind.DUPLICATE_KEY,
                    duplicates[1].third,
                    "@${keyAndValue.first} ${keyAndValue.second}".trim(),
                )
            }
        entries.filter { it.first == "run-at" }.forEach { (_, value, line) ->
            if (value.lowercase() !in RUN_AT_VALUES) issues += Issue(Kind.UNKNOWN_RUN_AT, line, value)
        }
        entries.filter { it.first == "grant" && it.second.isBlank() }.forEach {
            issues += Issue(Kind.BLANK_GRANT, it.third)
        }
        return issues.sortedBy(Issue::line)
    }

    /** `scheme://host/path` with an http(s) or `*` scheme, a host, and a path when given. */
    fun isValidMatchPattern(pattern: String): Boolean {
        val separator = pattern.indexOf("://")
        if (separator <= 0) return false
        val scheme = pattern.substring(0, separator).lowercase()
        if (scheme !in setOf("*", "http", "https")) return false
        val rest = pattern.substring(separator + 3)
        if (rest.isBlank()) return false
        val slash = rest.indexOf('/')
        val host = if (slash < 0) rest else rest.substring(0, slash)
        if (host.isBlank()) return false
        if (slash >= 0 && rest.substring(slash).isBlank()) return false
        return true
    }
}
