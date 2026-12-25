package com.arcturus.browser.userscript

/**
 * Plans the text edits behind auto-indent and bracket/quote pairing. Pure functions so the
 * rules are unit-testable; the editor applies a [Plan] exactly once.
 */
object EditorAutoEdit {

    /** Replace [start, end) with [text], then place the caret at [caret]. */
    data class Plan(val start: Int, val end: Int, val text: String, val caret: Int)

    /** Called after [inserted] was typed into [text] at [start]. */
    fun onInsert(text: CharSequence, start: Int, inserted: String): Plan? {
        if (inserted.length != 1) return null
        val char = inserted[0]
        val next = text.getOrNull(start + 1)
        return when {
            char == '\n' -> newlinePlan(text, start)
            char == '{' || char == '(' || char == '[' -> {
                val close = closingFor(char)
                Plan(start, start + 1, "$char$close", start + 1)
            }
            char == '"' || char == '\'' ->
                if (next == char) Plan(start, start + 1, "", start)
                else Plan(start, start + 1, "$char$char", start + 1)
            char == '}' || char == ')' || char == ']' ->
                if (next == char) Plan(start, start + 1, "", start) else null
            else -> null
        }
    }

    /** Called after [deleted] was removed at [start]; deletes the paired closer too. */
    fun onDelete(text: CharSequence, start: Int, deleted: String): Plan? {
        if (deleted.length != 1) return null
        val close = closingFor(deleted[0]) ?: return null
        return if (text.getOrNull(start) == close) Plan(start, start + 1, "", start) else null
    }

    private fun newlinePlan(text: CharSequence, start: Int): Plan {
        val lineStart = (start - 1 downTo 0).firstOrNull { text[it] == '\n' }?.plus(1) ?: 0
        val indent = text.subSequence(lineStart, start).toString()
            .takeWhile { it == ' ' || it == '\t' }
        val previous = text.subSequence(0, start).toString().trimEnd()
        val extra = if (previous.lastOrNull() in setOf('{', '(', '[')) "    " else ""
        val inner = indent + extra
        val next = text.getOrNull(start + 1)
        return if (next == '}' || next == ')' || next == ']') {
            Plan(start, start + 1, "\n$inner\n$indent", start + 1 + inner.length)
        } else {
            Plan(start, start + 1, "\n$inner", start + 1 + inner.length)
        }
    }

    private fun closingFor(open: Char): Char? = when (open) {
        '(' -> ')'
        '[' -> ']'
        '{' -> '}'
        else -> null
    }
}
