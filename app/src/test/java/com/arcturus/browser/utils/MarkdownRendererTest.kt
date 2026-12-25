package com.arcturus.browser.utils

import android.content.Context
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MarkdownRendererTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    private fun render(markdown: String): Spanned =
        MarkdownRenderer.render(context, markdown) as Spanned

    @Test
    fun `headings lose hashes and become bold`() {
        val result = render("## Fixed crash on rotate")

        assertThat(result.toString()).isEqualTo("Fixed crash on rotate")
        assertThat(result.getSpans(0, result.length, StyleSpan::class.java).map { it.style })
            .contains(Typeface.BOLD)
    }

    @Test
    fun `bullets and bold are rendered`() {
        val result = render("- **Peek** now defaults to off")

        assertThat(result.toString()).isEqualTo("• Peek now defaults to off")
        assertThat(result.getSpans(0, result.length, StyleSpan::class.java).map { it.style })
            .contains(Typeface.BOLD)
    }

    @Test
    fun `inline code and fenced code use monospace`() {
        val result = render("Use `adb` now:\n```\nadb install -r app.apk\nadb shell\n```")

        assertThat(result.toString()).contains("adb install -r app.apk")
        assertThat(result.toString()).doesNotContain("```")
        assertThat(result.getSpans(0, result.length, TypefaceSpan::class.java).size)
            .isGreaterThanOrEqualTo(3)
    }

    @Test
    fun `links keep their target url`() {
        val result = render("See [the notes](https://example.com/notes) for details")

        assertThat(result.toString()).isEqualTo("See the notes for details")
        val links = result.getSpans(0, result.length, URLSpan::class.java)
        assertThat(links).hasSize(1)
        assertThat(links[0].url).isEqualTo("https://example.com/notes")
    }

    @Test
    fun `ordered lists and quotes keep their text`() {
        val result = render("1. First\n2. Second\n> quoted line")

        assertThat(result.toString()).isEqualTo("1. First\n2. Second\nquoted line")
    }

    @Test
    fun `horizontal rule becomes a drawn line`() {
        val result = render("a\n\n---\n\nb")

        assertThat(result.toString()).isEqualTo("a\n\n────────\n\nb")
    }

    @Test
    fun `plain prose is untouched`() {
        val markdown = "Just a sentence with a period."
        assertThat(render(markdown).toString()).isEqualTo(markdown)
    }
}
