package com.arcturus.browser.utils

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import com.arcturus.browser.R

/**
 * Small dependency-free Markdown renderer for short prose such as GitHub release notes.
 * Supports headings, bold/italic, inline code, fenced code blocks, links, lists,
 * blockquotes and horizontal rules. Anything else is kept as plain text.
 */
object MarkdownRenderer {

    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val UNORDERED = Regex("^\\s*[-*+]\\s+(.*)$")
    private val ORDERED = Regex("^\\s*(\\d+)[.)]\\s+(.*)$")
    private val QUOTE = Regex("^\\s*>\\s?(.*)$")
    private val RULE = Regex("^\\s*([-*_])\\s*(\\1\\s*){2,}$")
    private val LINK = Regex("\\[([^\\]]+)]\\(([^)\\s]+)\\)")
    private val INLINE_CODE = Regex("`([^`]+)`")
    private val BOLD = Regex("\\*\\*([^*]+)\\*\\*|__([^_]+)__")
    private val ITALIC = Regex("(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)|(?<!_)_([^_\\n]+)_(?!_)")

    fun render(context: Context, markdown: String): CharSequence {
        val out = SpannableStringBuilder()
        var inCodeBlock = false

        val lines = markdown.replace("\r\n", "\n").lines()
        lines.forEachIndexed { index, raw ->
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) {
                inCodeBlock = !inCodeBlock
            } else if (inCodeBlock) {
                appendStyled(out, line, TypefaceSpan("monospace"))
                out.append('\n')
            } else {
                when {
                    RULE.matches(line) -> {
                        out.append(context.getString(R.string.markdown_horizontal_rule)).append('\n')
                    }
                    HEADING.matches(line) -> {
                        val match = HEADING.find(line)!!
                        val level = match.groupValues[1].length
                        val start = out.length
                        appendInline(out, match.groupValues[2])
                        out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.setSpan(
                            RelativeSizeSpan(when (level) { 1 -> 1.35f; 2 -> 1.22f; else -> 1.12f }),
                            start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        out.append('\n')
                    }
                    QUOTE.matches(line) -> {
                        val start = out.length
                        appendInline(out, QUOTE.find(line)!!.groupValues[1])
                        out.setSpan(
                            LeadingMarginSpan.Standard(context.resources.getDimensionPixelSize(R.dimen.markdown_indent)),
                            start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.append('\n')
                    }
                    UNORDERED.matches(line) -> {
                        val start = out.length
                        out.append(context.getString(R.string.markdown_bullet)).append(' ')
                        appendInline(out, UNORDERED.find(line)!!.groupValues[1])
                        out.setSpan(
                            LeadingMarginSpan.Standard(context.resources.getDimensionPixelSize(R.dimen.markdown_indent)),
                            start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        out.append('\n')
                    }
                    ORDERED.matches(line) -> {
                        val match = ORDERED.find(line)!!
                        val start = out.length
                        out.append(match.groupValues[1]).append(". ")
                        appendInline(out, match.groupValues[2])
                        out.setSpan(
                            LeadingMarginSpan.Standard(context.resources.getDimensionPixelSize(R.dimen.markdown_indent)),
                            start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                        out.append('\n')
                    }
                    else -> {
                        appendInline(out, line)
                        out.append('\n')
                    }
                }
            }
            if (index == lines.lastIndex && out.isNotEmpty() && out.last() == '\n') {
                out.delete(out.length - 1, out.length)
            }
        }
        return out
    }

    private fun appendStyled(out: SpannableStringBuilder, text: String, span: Any) {
        val start = out.length
        out.append(text)
        out.setSpan(span, start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun appendInline(out: SpannableStringBuilder, text: String) {
        // Links first so their label can still get emphasis spans inside.
        var cursor = 0
        val linkMatches = LINK.findAll(text).toList()
        linkMatches.forEach { match ->
            appendEmphasis(out, text.substring(cursor, match.range.first))
            val start = out.length
            out.append(match.groupValues[1])
            out.setSpan(URLSpan(match.groupValues[2]), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            cursor = match.range.last + 1
        }
        appendEmphasis(out, text.substring(cursor))
    }

    private fun appendEmphasis(out: SpannableStringBuilder, text: String) {
        val codeRanges = mutableListOf<IntRange>()
        INLINE_CODE.findAll(text).forEach { match ->
            codeRanges += match.range
        }
        var index = 0
        while (index < text.length) {
            val code = codeRanges.firstOrNull { index == it.first }
            if (code != null) {
                val inner = text.substring(code.first + 1, code.last)
                appendStyled(out, inner, TypefaceSpan("monospace"))
                index = code.last + 1
                continue
            }
            if (codeRanges.any { index in it }) { index++; continue }
            val rest = text.substring(index)
            val bold = BOLD.find(rest)?.takeIf { it.range.first == 0 }
            if (bold != null) {
                val inner = bold.groupValues[1].ifEmpty { bold.groupValues[2] }
                val start = out.length
                appendEmphasis(out, inner)
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                index += bold.value.length
                continue
            }
            val italic = ITALIC.find(rest)?.takeIf { it.range.first == 0 }
            if (italic != null) {
                val inner = italic.groupValues[1].ifEmpty { italic.groupValues[2] }
                val start = out.length
                appendEmphasis(out, inner)
                out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                index += italic.value.length
                continue
            }
            out.append(text[index])
            index++
        }
    }
}
