package com.arcturus.browser.userscript

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class UserScriptMetadataValidatorTest {

    private val valid = """
        // ==UserScript==
        // @name         Example
        // @namespace    arcturus.local
        // @version      1.0.0
        // @match        https://example.com/*
        // @grant        none
        // ==/UserScript==
        (function () {})();
    """.trimIndent()

    @Test
    fun `valid metadata has no issues`() {
        assertThat(UserScriptMetadataValidator.validate(valid)).isEmpty()
    }

    @Test
    fun `missing block is reported on line 1`() {
        val issues = UserScriptMetadataValidator.validate("alert(1)")
        assertThat(issues).hasSize(1)
        assertThat(issues[0].kind).isEqualTo(UserScriptMetadataValidator.Kind.MISSING_BLOCK)
        assertThat(issues[0].line).isEqualTo(1)
    }

    @Test
    fun `missing name no match invalid match and run-at are all reported`() {
        val source = """
            // ==UserScript==
            // @version 1.0.0
            // @match not-a-pattern
            // @run-at whenever
            // ==/UserScript==
        """.trimIndent()

        val kinds = UserScriptMetadataValidator.validate(source).map { it.kind }

        assertThat(kinds).containsExactly(
            UserScriptMetadataValidator.Kind.MISSING_NAME,
            UserScriptMetadataValidator.Kind.INVALID_MATCH,
            UserScriptMetadataValidator.Kind.UNKNOWN_RUN_AT,
        )
    }

    @Test
    fun `duplicate values are reported with their line`() {
        val source = """
            // ==UserScript==
            // @name Example
            // @match https://example.com/*
            // @match https://example.com/*
            // ==/UserScript==
        """.trimIndent()

        val issues = UserScriptMetadataValidator.validate(source)

        assertThat(issues.map { it.kind }).containsExactly(UserScriptMetadataValidator.Kind.DUPLICATE_KEY)
        assertThat(issues[0].line).isEqualTo(4)
    }

    @Test
    fun `match patterns accept scheme wildcards and reject malformed ones`() {
        assertThat(UserScriptMetadataValidator.isValidMatchPattern("*://*.example.com/*")).isTrue()
        assertThat(UserScriptMetadataValidator.isValidMatchPattern("https://example.com")).isTrue()
        assertThat(UserScriptMetadataValidator.isValidMatchPattern("ftp://example.com/*")).isFalse()
        assertThat(UserScriptMetadataValidator.isValidMatchPattern("example.com/*")).isFalse()
        assertThat(UserScriptMetadataValidator.isValidMatchPattern("https:///*")).isFalse()
    }
}
