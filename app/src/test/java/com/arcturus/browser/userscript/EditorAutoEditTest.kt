package com.arcturus.browser.userscript

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class EditorAutoEditTest {

    // Text arguments are the text AFTER the edit, exactly as the editor's TextWatcher sees them.

    @Test
    fun `typing an opener inserts its pair and keeps the caret inside`() {
        val text = "{"

        val plan = EditorAutoEdit.onInsert(text, 0, "{")

        assertThat(plan).isEqualTo(EditorAutoEdit.Plan(0, 1, "{}", 1))
    }

    @Test
    fun `typing a closing bracket before its pair skips over it`() {
        val text = "{}}" // typed "}" between "{ }"

        val plan = EditorAutoEdit.onInsert(text, 1, "}")

        assertThat(plan).isEqualTo(EditorAutoEdit.Plan(1, 2, "", 1))
    }

    @Test
    fun `typing a quote before the same quote skips instead of doubling`() {
        assertThat(EditorAutoEdit.onInsert("\"\"\"", 1, "\""))
            .isEqualTo(EditorAutoEdit.Plan(1, 2, "", 1))
        assertThat(EditorAutoEdit.onInsert("a\"b", 1, "\""))
            .isEqualTo(EditorAutoEdit.Plan(1, 2, "\"\"", 2))
    }

    @Test
    fun `newline keeps indentation and adds a level after an opener`() {
        val text = "    if (x) {\n"

        val plan = EditorAutoEdit.onInsert(text, text.lastIndex, "\n")!!

        assertThat(plan.text).isEqualTo("\n        ")
        assertThat(plan.caret).isEqualTo(text.lastIndex + 1 + 8)
    }

    @Test
    fun `newline before a closer splits the block`() {
        val text = "if (x) {\n\n}"

        val plan = EditorAutoEdit.onInsert(text, 9, "\n")!!

        assertThat(plan.text).isEqualTo("\n    \n")
        assertThat(plan.caret).isEqualTo(14)
    }

    @Test
    fun `backspace on an opener deletes its pair`() {
        // "(" was just deleted, leaving ")"; the closer is removed too.
        assertThat(EditorAutoEdit.onDelete(")", 0, "("))
            .isEqualTo(EditorAutoEdit.Plan(0, 1, "", 0))
        assertThat(EditorAutoEdit.onDelete("ab", 1, "b")).isNull()
    }
}
