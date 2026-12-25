package com.arcturus.browser.settings.activity

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.core.content.edit
import androidx.core.widget.doOnTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.arcturus.browser.R
import com.arcturus.browser.browser.di.injector
import com.arcturus.browser.databinding.ActivityUserScriptEditorBinding
import com.arcturus.browser.extensions.setViewWithDialogMargins
import com.arcturus.browser.userscript.EditorAutoEdit
import com.arcturus.browser.userscript.UserScriptDraftStore
import com.arcturus.browser.userscript.UserScriptManager
import com.arcturus.browser.userscript.UserScriptMetadataParser
import com.arcturus.browser.userscript.UserScriptMetadataValidator
import com.arcturus.browser.userscript.UserScriptTemplate
import com.arcturus.browser.userscript.UserScriptSyntaxHighlighter
import com.arcturus.browser.userscript.UserScriptUrlMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject

class UserScriptEditorActivity : ThemableSettingsActivity() {

    @Inject lateinit var userScriptManager: UserScriptManager

    private lateinit var binding: ActivityUserScriptEditorBinding
    private lateinit var draftStore: UserScriptDraftStore
    private var scriptId: String? = null
    private var isSaving = false
    private var syntaxHighlightingEnabled = true
    private var autoEditing = false
    private var pendingDeleted = ""
    private var pendingStart = 0
    private var pendingInserted = ""
    private val draftSaveHandler = Handler(Looper.getMainLooper())
    private val draftSave = Runnable { persistDraft() }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        injector.inject(this)
        binding = ActivityUserScriptEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        draftStore = UserScriptDraftStore(File(filesDir, DRAFT_DIR))

        scriptId = intent.getStringExtra(EXTRA_SCRIPT_ID)
        val existing = scriptId?.let(userScriptManager::find)
        if (scriptId != null && existing == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(
            if (existing == null) R.string.userscripts_editor_new_title
            else R.string.userscripts_editor_title
        )

        val initialSource = intent.getStringExtra(EXTRA_INITIAL_SOURCE)
        val baseSource = existing?.source ?: initialSource ?: UserScriptTemplate.SOURCE
        val draft = draftStore.read(draftKey())
        // Process death: the draft is simply the in-progress text. A fresh open with a
        // differing draft asks first, so a stale draft never silently wins.
        val restoreSilently = savedInstanceState != null
        binding.sourceEditor.setText(
            if (restoreSilently && draft != null) draft else baseSource
        )
        binding.sourceEditor.setSelection(binding.sourceEditor.length())
        if (!restoreSilently && draft != null && draft != baseSource) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.userscripts_draft_title)
                .setMessage(R.string.userscripts_draft_message)
                .setCancelable(false)
                .setPositiveButton(R.string.userscripts_draft_restore) { _, _ ->
                    binding.sourceEditor.setText(draft)
                    binding.sourceEditor.setSelection(binding.sourceEditor.length())
                }
                .setNegativeButton(R.string.userscripts_draft_discard) { _, _ ->
                    draftStore.clear(draftKey())
                }
                .show()
        }

        syntaxHighlightingEnabled = getPreferences(MODE_PRIVATE)
            .getBoolean(SYNTAX_HIGHLIGHTING_KEY, true)
        binding.syntaxHighlightingSwitch.isChecked = syntaxHighlightingEnabled
        if (syntaxHighlightingEnabled) {
            UserScriptSyntaxHighlighter.apply(binding.sourceEditor)
        }

        bindAutoEdit()
        binding.sourceEditor.doOnTextChanged { _, _, _, _ ->
            updateSourceStatus()
            updateMetadataValidation()
            scheduleDraftSave()
            if (syntaxHighlightingEnabled) {
                UserScriptSyntaxHighlighter.apply(binding.sourceEditor)
            }
        }
        updateSourceStatus()
        updateMetadataValidation()
        bindFindBar()
        binding.pasteButton.setOnClickListener { pasteFromClipboard() }
        binding.syntaxHighlightingSwitch.setOnCheckedChangeListener { _, enabled ->
            syntaxHighlightingEnabled = enabled
            getPreferences(MODE_PRIVATE).edit { putBoolean(SYNTAX_HIGHLIGHTING_KEY, enabled) }
            if (enabled) UserScriptSyntaxHighlighter.apply(binding.sourceEditor)
            else UserScriptSyntaxHighlighter.clear(binding.sourceEditor)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_user_script_editor, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            finish()
            true
        }
        R.id.action_find_userscript -> {
            binding.findBar.isVisible = !binding.findBar.isVisible
            if (binding.findBar.isVisible) binding.findQuery.requestFocus()
            true
        }
        R.id.action_test_userscript_match -> {
            val issues = UserScriptMetadataValidator.validate(source())
            if (issues.isEmpty()) showMatchTesterDialog() else showMetadataIssues(issues)
            true
        }
        R.id.action_save_userscript -> {
            saveSource()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onPause() {
        draftSaveHandler.removeCallbacks(draftSave)
        persistDraft()
        super.onPause()
    }

    override fun onDestroy() {
        draftSaveHandler.removeCallbacks(draftSave)
        super.onDestroy()
    }

    // ---- auto-indent / bracket pairing ----

    private fun bindAutoEdit() {
        binding.sourceEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (autoEditing || s == null) return
                pendingDeleted = s.subSequence(start, start + count).toString()
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (autoEditing || s == null) return
                pendingStart = start
                pendingInserted = s.subSequence(start, start + count).toString()
            }

            override fun afterTextChanged(editable: Editable?) {
                if (autoEditing || editable == null) return
                val plan = when {
                    pendingInserted.length == 1 ->
                        EditorAutoEdit.onInsert(editable, pendingStart, pendingInserted)
                    pendingInserted.isEmpty() && pendingDeleted.length == 1 ->
                        EditorAutoEdit.onDelete(editable, pendingStart, pendingDeleted)
                    else -> null
                }
                pendingDeleted = ""
                pendingInserted = ""
                if (plan == null) return
                autoEditing = true
                editable.replace(plan.start, plan.end, plan.text)
                binding.sourceEditor.setSelection(plan.caret.coerceIn(0, editable.length))
                autoEditing = false
            }
        })
    }

    // ---- find & replace ----

    private fun bindFindBar() {
        binding.findNext.setOnClickListener { findNext(forward = true) }
        binding.findPrevious.setOnClickListener { findNext(forward = false) }
        binding.findClose.setOnClickListener { binding.findBar.isVisible = false }
        binding.findQuery.setOnEditorActionListener { _, _, _ ->
            findNext(forward = true)
            true
        }
        binding.replaceOne.setOnClickListener { replaceCurrent() }
        binding.replaceAll.setOnClickListener { replaceAll() }
    }

    private fun findNext(forward: Boolean) {
        val query = binding.findQuery.text?.toString().orEmpty()
        if (query.isEmpty()) return
        val text = binding.sourceEditor.text?.toString().orEmpty()
        val start = binding.sourceEditor.selectionStart
        val end = binding.sourceEditor.selectionEnd
        val index = if (forward) {
            text.indexOf(query, end, ignoreCase = true).takeIf { it >= 0 }
                ?: text.indexOf(query, 0, ignoreCase = true)
        } else {
            text.lastIndexOf(query, (start - 1).coerceAtLeast(0), ignoreCase = true).takeIf { it >= 0 }
                ?: text.lastIndexOf(query, text.length, ignoreCase = true)
        }
        if (index >= 0) {
            binding.sourceEditor.requestFocus()
            binding.sourceEditor.setSelection(index, index + query.length)
        }
    }

    private fun replaceCurrent() {
        val query = binding.findQuery.text?.toString().orEmpty()
        if (query.isEmpty()) return
        val editor = binding.sourceEditor
        val selected = editor.text?.subSequence(editor.selectionStart, editor.selectionEnd)?.toString()
        if (!selected.isNullOrEmpty() && selected.equals(query, ignoreCase = true)) {
            editor.text?.replace(editor.selectionStart, editor.selectionEnd, binding.replaceQuery.text.toString())
        }
        findNext(forward = true)
    }

    private fun replaceAll() {
        val query = binding.findQuery.text?.toString().orEmpty()
        if (query.isEmpty()) return
        val replacement = binding.replaceQuery.text?.toString().orEmpty()
        val text = binding.sourceEditor.text?.toString().orEmpty()
        // Lambda form keeps `$` in the replacement literal.
        val updated = Regex(Regex.escape(query), RegexOption.IGNORE_CASE)
            .replace(text) { replacement }
        binding.sourceEditor.text?.replace(0, binding.sourceEditor.length(), updated)
    }

    // ---- metadata validation ----

    private fun updateMetadataValidation() {
        val issues = UserScriptMetadataValidator.validate(source())
        binding.sourceLayout.error = if (issues.isEmpty()) {
            null
        } else {
            getString(R.string.userscripts_metadata_issues, issues.size)
        }
    }

    private fun showMetadataIssues(issues: List<UserScriptMetadataValidator.Issue>) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.userscripts_metadata_issue_title)
            .setItems(issues.map { "${it.line}: ${issueMessage(it)}" }.toTypedArray()) { _, which ->
                selectLine(issues[which].line)
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun issueMessage(issue: UserScriptMetadataValidator.Issue): String =
        when (issue.kind) {
            UserScriptMetadataValidator.Kind.MISSING_BLOCK ->
                getString(R.string.userscripts_issue_missing_block)
            UserScriptMetadataValidator.Kind.MISSING_NAME ->
                getString(R.string.userscripts_issue_missing_name)
            UserScriptMetadataValidator.Kind.NO_MATCH ->
                getString(R.string.userscripts_issue_no_match)
            UserScriptMetadataValidator.Kind.INVALID_MATCH ->
                getString(R.string.userscripts_issue_invalid_match, issue.detail)
            UserScriptMetadataValidator.Kind.INVALID_INCLUDE ->
                getString(R.string.userscripts_issue_invalid_include, issue.detail)
            UserScriptMetadataValidator.Kind.DUPLICATE_KEY ->
                getString(R.string.userscripts_issue_duplicate, issue.detail)
            UserScriptMetadataValidator.Kind.UNKNOWN_RUN_AT ->
                getString(R.string.userscripts_issue_run_at, issue.detail)
            UserScriptMetadataValidator.Kind.BLANK_GRANT ->
                getString(R.string.userscripts_issue_grant)
        }

    private fun selectLine(line: Int) {
        val text = binding.sourceEditor.text ?: return
        var index = 0
        repeat((line - 1).coerceAtLeast(0)) {
            val next = text.indexOf('\n', index)
            if (next < 0) return@repeat
            index = next + 1
        }
        val end = text.indexOf('\n', index).takeIf { it >= 0 } ?: text.length
        binding.sourceEditor.requestFocus()
        binding.sourceEditor.setSelection(index.coerceAtMost(text.length), end.coerceAtMost(text.length))
    }

    // ---- match tester ----

    private fun showMatchTesterDialog() {
        val metadata = UserScriptMetadataParser.parse(source())
        if (metadata == null) {
            showEditorError(getString(R.string.userscripts_source_invalid))
            return
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val input = EditText(this).apply {
            hint = getString(R.string.userscripts_test_match_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        content.addView(input)
        val rules = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8.dp, 0, 0)
        }
        content.addView(rules)
        val overall = TextView(this).apply { setPadding(0, 12.dp, 0, 0) }
        content.addView(overall)

        fun refresh() {
            val url = input.text.toString().trim()
            rules.removeAllViews()
            UserScriptUrlMatcher.evaluate(metadata, url).forEach { rule ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, 3.dp, 0, 3.dp)
                }
                row.addView(ImageView(this).apply {
                    setImageResource(if (rule.matched) R.drawable.ic_action_check else R.drawable.ic_action_close)
                    setColorFilter(
                        MaterialColors.getColor(
                            this,
                            if (rule.matched) R.attr.colorPrimary else R.attr.colorOnSurfaceVariant,
                        ),
                    )
                }, LinearLayout.LayoutParams(16.dp, 16.dp).apply { marginEnd = 8.dp })
                row.addView(TextView(this).apply {
                    text = when (rule.kind) {
                        UserScriptUrlMatcher.RuleResult.Kind.MATCH -> "@match ${rule.rule}"
                        UserScriptUrlMatcher.RuleResult.Kind.INCLUDE -> "@include ${rule.rule}"
                        UserScriptUrlMatcher.RuleResult.Kind.EXCLUDE -> "@exclude ${rule.rule}"
                    }
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                    setTextColor(MaterialColors.getColor(this, R.attr.colorOnSurface))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                rules.addView(row)
            }
            val matched = UserScriptUrlMatcher.matches(metadata, url)
            overall.text = getString(
                if (matched) R.string.userscripts_match_overall_yes
                else R.string.userscripts_match_overall_no
            )
            overall.setTextColor(
                MaterialColors.getColor(
                    overall,
                    if (matched) R.attr.colorPrimary else R.attr.colorOnSurfaceVariant,
                ),
            )
        }

        input.doAfterTextChanged { refresh() }
        input.setText("https://example.com/")
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.userscript_studio_test_match)
            .setViewWithDialogMargins(content)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        refresh()
    }

    // ---- drafts ----

    private fun draftKey(): String = scriptId ?: DRAFT_KEY_NEW

    private fun scheduleDraftSave() {
        draftSaveHandler.removeCallbacks(draftSave)
        draftSaveHandler.postDelayed(draftSave, DRAFT_SAVE_DELAY_MS)
    }

    private fun persistDraft() {
        if (!::binding.isInitialized) return
        val source = binding.sourceEditor.text?.toString() ?: return
        lifecycleScope.launch(Dispatchers.IO) { draftStore.write(draftKey(), source) }
    }

    // ---- clipboard / saving ----

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (clip == null || clip.itemCount == 0 ||
            (!clip.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) &&
                !clip.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML))
        ) {
            Toast.makeText(this, R.string.userscripts_clipboard_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val text = clip.getItemAt(0).coerceToText(this).toString()
        binding.sourceEditor.setText(text)
        binding.sourceEditor.setSelection(binding.sourceEditor.length())
    }

    private fun saveSource() {
        if (isSaving) return
        val source = source()
        val sourceBytes = source.toByteArray(Charsets.UTF_8).size
        if (sourceBytes > MAX_SOURCE_BYTES) {
            showEditorError(getString(R.string.userscripts_source_too_large))
            return
        }
        val metadata = UserScriptMetadataParser.parse(source)
        if (metadata == null) {
            showEditorError(getString(R.string.userscripts_source_invalid))
            return
        }
        if (!metadata.isUnprivileged) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.userscripts_privileged_title)
                .setMessage(R.string.userscripts_privileged_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.action_save) { _, _ -> persistSource(source) }
                .show()
            return
        }
        persistSource(source)
    }

    private fun persistSource(source: String) {
        isSaving = true
        binding.toolbar.menu.findItem(R.id.action_save_userscript)?.isEnabled = false
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    scriptId?.let { userScriptManager.updateSource(it, source) }
                        ?: userScriptManager.install(source)
                    draftStore.clear(draftKey())
                }
            }.onSuccess {
                setResult(RESULT_OK)
                finish()
            }.onFailure { error ->
                isSaving = false
                binding.toolbar.menu.findItem(R.id.action_save_userscript)?.isEnabled = true
                showEditorError(error.message ?: getString(R.string.userscripts_source_invalid))
            }
        }
    }

    private fun showEditorError(message: String) {
        binding.sourceLayout.error = message
        binding.sourceStatus.text = message
    }

    private fun updateSourceStatus() {
        val bytes = source().toByteArray(Charsets.UTF_8).size
        val kib = bytes / 1024.0
        binding.sourceStatus.text = getString(
            R.string.userscripts_source_size,
            String.format(Locale.ROOT, "%.1f", kib),
            MAX_SOURCE_BYTES / 1024
        )
    }

    private fun source(): String = binding.sourceEditor.text?.toString().orEmpty()

    companion object {
        private const val EXTRA_SCRIPT_ID = "script_id"
        private const val EXTRA_INITIAL_SOURCE = "initial_source"
        private const val SYNTAX_HIGHLIGHTING_KEY = "userscripts_syntax_highlighting"
        private const val MAX_SOURCE_BYTES = 1024 * 1024
        private const val DRAFT_DIR = "userscript-drafts"
        private const val DRAFT_KEY_NEW = "new"
        private const val DRAFT_SAVE_DELAY_MS = 600L

        fun newIntent(context: Context, initialSource: String? = null) =
            Intent(context, UserScriptEditorActivity::class.java).apply {
                if (!initialSource.isNullOrBlank()) putExtra(EXTRA_INITIAL_SOURCE, initialSource)
            }

        fun editIntent(context: Context, scriptId: String) =
            newIntent(context).putExtra(EXTRA_SCRIPT_ID, scriptId)
    }
}
