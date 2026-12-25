package com.arcturus.browser.userscript

import java.io.File

/**
 * Unsaved editor contents, one file per script (or the shared "new script" slot), so a
 * crash or accidental back gesture does not lose edits.
 */
class UserScriptDraftStore(private val directory: File) {

    fun read(key: String): String? = runCatching {
        fileFor(key).takeIf(File::isFile)?.readText()
    }.getOrNull()

    fun write(key: String, source: String) {
        runCatching {
            directory.mkdirs()
            fileFor(key).writeText(source)
        }
    }

    fun clear(key: String) {
        runCatching { fileFor(key).delete() }
    }

    private fun fileFor(key: String): File =
        File(directory, key.replace(NON_FILE_CHARS, "_") + ".draft")

    private companion object {
        val NON_FILE_CHARS = Regex("[^A-Za-z0-9_-]")
    }
}
