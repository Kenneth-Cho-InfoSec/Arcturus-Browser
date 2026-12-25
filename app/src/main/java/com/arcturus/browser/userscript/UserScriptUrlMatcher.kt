package com.arcturus.browser.userscript

import java.net.URI

/** Safe, bounded matching for @match and the common userscript @include form. */
object UserScriptUrlMatcher {

    /** One metadata rule and whether it applies to the tested URL. */
    data class RuleResult(val rule: String, val kind: Kind, val matched: Boolean) {
        enum class Kind { MATCH, INCLUDE, EXCLUDE }
    }

    fun matches(metadata: UserScriptMetadata, url: String): Boolean =
        evaluate(metadata, url).let { results ->
            results.any { it.kind != RuleResult.Kind.EXCLUDE && it.matched } &&
                results.none { it.kind == RuleResult.Kind.EXCLUDE && it.matched }
        }

    /** Every @match/@include/@exclude rule with its outcome, for the match tester UI. */
    fun evaluate(metadata: UserScriptMetadata, url: String): List<RuleResult> {
        val uri = runCatching { URI(url) }.getOrNull()
        val valid = uri != null && uri.scheme in setOf("http", "https")
        return buildList {
            metadata.matches.forEach {
                add(RuleResult(it, RuleResult.Kind.MATCH, valid && matchPattern(it, uri!!)))
            }
            metadata.includes.forEach {
                add(RuleResult(it, RuleResult.Kind.INCLUDE, valid && includePattern(it, url)))
            }
            metadata.excludes.forEach {
                add(
                    RuleResult(
                        it,
                        RuleResult.Kind.EXCLUDE,
                        valid && (matchPattern(it, uri!!) || includePattern(it, url)),
                    ),
                )
            }
        }
    }

    private fun matchPattern(pattern: String, uri: URI): Boolean {
        val separator = pattern.indexOf("://")
        if (separator <= 0) return false
        val schemePattern = pattern.substring(0, separator).lowercase()
        val rest = pattern.substring(separator + 3)
        val pathSeparator = rest.indexOf('/')
        val hostAndPort = if (pathSeparator < 0) rest else rest.substring(0, pathSeparator)
        val pathPattern = if (pathSeparator < 0) "/*" else rest.substring(pathSeparator)
        val portSeparator = hostAndPort.lastIndexOf(':').takeIf {
            it > 0 && hostAndPort.substring(it + 1).toIntOrNull() != null
        }
        val hostPattern = portSeparator?.let { hostAndPort.substring(0, it) } ?: hostAndPort
        val requestedPort = portSeparator?.let { hostAndPort.substring(it + 1).toInt() }
        val schemeMatches = schemePattern == "*" || schemePattern == uri.scheme?.lowercase()
        val host = uri.host?.lowercase() ?: return false
        val hostMatches = when {
            hostPattern == "*" -> true
            hostPattern.startsWith("*.") -> host.endsWith(hostPattern.drop(1)) && host != hostPattern.drop(2)
            else -> host == hostPattern.lowercase()
        }
        val portMatches = requestedPort == null || requestedPort == uri.port
        return schemeMatches && hostMatches && portMatches && glob(pathPattern, uri.rawPath ?: "/")
    }

    private fun includePattern(pattern: String, url: String): Boolean = glob(pattern, url, ignoreCase = false)

    private fun glob(pattern: String, value: String, ignoreCase: Boolean = true): Boolean {
        if (pattern.length > MAX_PATTERN_LENGTH || value.length > MAX_URL_LENGTH) return false
        val regex = buildString(pattern.length * 2 + 2) {
            append('^')
            pattern.forEach { char ->
                when (char) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    else -> append(Regex.escape(char.toString()))
                }
            }
            append('$')
        }
        return Regex(regex, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()).matches(value)
    }

    private const val MAX_PATTERN_LENGTH = 2048
    private const val MAX_URL_LENGTH = 32 * 1024
}
