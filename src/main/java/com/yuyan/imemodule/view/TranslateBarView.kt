package com.yuyan.imemodule.view

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.TranslateCommitMode
import com.yuyan.imemodule.prefs.behavior.TranslateTargetLang
import com.yuyan.imemodule.service.TranslateService
import com.yuyan.imemodule.view.widget.ImeEditText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

/**
 * 轻量边写边译面板视图：顶部语言切换与状态、实时译文预览、中文输入框与上屏操作。
 */
class TranslateBarView(
    context: Context,
    private val onCommitTranslation: (translatedText: String, sendAfterCommit: Boolean) -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private val tvSourceLang: TextView
    private val tvArrow: TextView
    private val tvTargetLang: TextView
    private val tvStatus: TextView
    private val btnClose: TextView
    private val previewContainer: LinearLayout
    private val tvPreview: TextView
    private val btnRetry: TextView
    private val btnCopy: TextView
    private val etSource: ImeEditText
    private val btnClear: TextView
    private val btnCommit: TextView

    private var uiScope: CoroutineScope? = null
    private var translateJob: Job? = null
    private var requestSeq = 0L
    private var targetLang = AppPrefs.getInstance().input.translateTargetLang.getValue()
    private var lastTranslatedSource = ""
    private var lastTranslatedLang: TranslateTargetLang? = null
    private var currentTranslation = ""
    private var statusState = StatusState.Idle

    private enum class StatusState { Idle, Loading, Done, Failed }

    init {
        orientation = VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))

        // Row 1: 中文 -> [目标语言 ▾]   [状态]   [✕]
        tvSourceLang = TextView(context).apply {
            setText(R.string.translate_source_zh)
            textSize = 12f
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        tvArrow = TextView(context).apply {
            text = "→"
            textSize = 12f
            setPadding(dp(4), 0, dp(4), 0)
        }
        tvTargetLang = TextView(context).apply {
            textSize = 12f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isClickable = true
            isFocusable = false
            setOnClickListener { showTargetLangMenu() }
        }
        tvStatus = TextView(context).apply {
            textSize = 11f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            visibility = GONE
            setOnClickListener {
                if (statusState == StatusState.Failed) triggerImmediateTranslate(commitAfter = false)
            }
        }
        btnClose = TextView(context).apply {
            text = "✕"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(2), dp(6), dp(2))
            setOnClickListener { onClose() }
        }
        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            add(tvSourceLang, lParams(wrapContent, wrapContent))
            add(tvArrow, lParams(wrapContent, wrapContent))
            add(tvTargetLang, lParams(wrapContent, wrapContent))
            add(tvStatus, lParams(wrapContent, wrapContent) { marginStart = dp(8) })
            add(LinearLayout(context), lParams(0, 1, weight = 1f))
            add(btnClose, lParams(wrapContent, wrapContent))
        }

        // Row 2: 译文预览区 + 重试 + 复制
        tvPreview = TextView(context).apply {
            textSize = 13f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setText(R.string.translate_preview_placeholder)
        }
        btnRetry = TextView(context).apply {
            text = "↻"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener { triggerImmediateTranslate(commitAfter = false) }
        }
        btnCopy = TextView(context).apply {
            text = "❐"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setOnClickListener { copyCurrentTranslation() }
        }
        previewContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(8), dp(6))
            add(tvPreview, lParams(0, wrapContent, weight = 1f))
            add(btnRetry, lParams(wrapContent, wrapContent))
            add(btnCopy, lParams(wrapContent, wrapContent))
        }

        // Row 3: 中文输入框 + 清空 + 上屏 / 译并发送
        etSource = ImeEditText(context).apply {
            background = null
            isCursorVisible = true
            isFocusable = true
            isFocusableInTouchMode = true
            textSize = 14f
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setHint(R.string.translate_input_hint)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    scheduleTranslate(s?.toString().orEmpty())
                }
            })
        }
        btnClear = TextView(context).apply {
            setText(R.string.translate_action_clear)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            setOnClickListener { clearAll() }
        }
        btnCommit = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener { submitCurrentTranslation() }
        }
        val inputRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            add(etSource, lParams(0, wrapContent, weight = 1f))
            add(btnClear, lParams(wrapContent, wrapContent) { marginStart = dp(4) })
            add(btnCommit, lParams(wrapContent, wrapContent) { marginStart = dp(4) })
        }

        add(headerRow, lParams(matchParent, wrapContent))
        add(previewContainer, lParams(matchParent, wrapContent) { topMargin = dp(6) })
        add(inputRow, lParams(matchParent, wrapContent) { topMargin = dp(6) })

        syncConfig()
        updateTheme(ThemeManager.activeTheme)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ensureScope()
    }

    override fun onDetachedFromWindow() {
        cancelPending()
        uiScope?.cancel()
        uiScope = null
        super.onDetachedFromWindow()
    }

    private fun ensureScope(): CoroutineScope {
        return uiScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main).also { uiScope = it }
    }

    fun syncConfig() {
        val inputPrefs = AppPrefs.getInstance().input
        targetLang = inputPrefs.translateTargetLang.getValue()
        tvTargetLang.text = "${targetLang.displayName} ▾"
        val isSendMode = inputPrefs.translateCommitMode.getValue() == TranslateCommitMode.CommitAndSend
        btnCommit.setText(if (isSendMode) R.string.translate_action_send else R.string.translate_action_commit)
    }

    fun requestEditorFocus() {
        etSource.requestFocus()
        val len = etSource.text?.length ?: 0
        if (etSource.selectionStart < 0) etSource.setSelection(len)
    }

    fun clearEditorFocus() {
        if (etSource.isFocused) etSource.clearFocus()
    }

    fun commitText(text: String) {
        if (!etSource.isFocused) etSource.requestFocus()
        if (etSource.selectionStart < 0) {
            etSource.setSelection(etSource.text?.length ?: 0)
        }
        etSource.commitText(text)
    }

    fun deleteBackward() {
        etSource.onKeyDown(KeyEvent.KEYCODE_DEL, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        etSource.onKeyUp(KeyEvent.KEYCODE_DEL, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
    }

    fun deleteBackward(count: Int) {
        val editable = etSource.text ?: return
        val selStart = etSource.selectionStart.coerceAtLeast(0)
        val selEnd = etSource.selectionEnd.coerceAtLeast(0)
        val from = if (selStart != selEnd) minOf(selStart, selEnd)
        else (minOf(selStart, selEnd) - count).coerceAtLeast(0)
        val to = maxOf(selStart, selEnd)
        if (from < to) editable.delete(from, to)
    }

    fun moveCursor(delta: Int) {
        val length = etSource.text?.length ?: 0
        val current = etSource.selectionStart.coerceAtLeast(0)
        etSource.setSelection((current + delta).coerceIn(0, length))
    }

    fun insertKeyChar(keyCode: Int) {
        val unicodeChar = KeyEvent(KeyEvent.ACTION_DOWN, keyCode).unicodeChar.toChar()
        if (unicodeChar != Character.MIN_VALUE) commitText(unicodeChar.toString())
    }

    fun clearAll() {
        cancelPending()
        etSource.setText("")
        resetPreview()
    }

    fun cancelPending() {
        requestSeq++
        translateJob?.cancel()
        translateJob = null
    }

    fun submitCurrentTranslation() {
        val source = etSource.text?.toString()?.trim().orEmpty()
        if (source.isEmpty()) return
        val isSendMode = AppPrefs.getInstance().input.translateCommitMode.getValue() == TranslateCommitMode.CommitAndSend
        if (currentTranslation.isNotBlank() && source == lastTranslatedSource && targetLang == lastTranslatedLang) {
            onCommitTranslation(currentTranslation, isSendMode)
        } else {
            triggerImmediateTranslate(commitAfter = true)
        }
    }

    private fun scheduleTranslate(raw: String) {
        val source = raw.trim()
        translateJob?.cancel()
        if (source.isEmpty()) {
            requestSeq++
            resetPreview()
            return
        }
        val seq = ++requestSeq
        val lang = targetLang
        setStatus(StatusState.Loading)
        translateJob = ensureScope().launch {
            delay(DEBOUNCE_MS)
            executeTranslate(seq, source, lang, commitAfter = false)
        }
    }

    private fun triggerImmediateTranslate(commitAfter: Boolean) {
        val source = etSource.text?.toString()?.trim().orEmpty()
        if (source.isEmpty()) return
        translateJob?.cancel()
        val seq = ++requestSeq
        val lang = targetLang
        setStatus(StatusState.Loading)
        translateJob = ensureScope().launch {
            executeTranslate(seq, source, lang, commitAfter = commitAfter)
        }
    }

    private suspend fun executeTranslate(
        seq: Long,
        source: String,
        lang: TranslateTargetLang,
        commitAfter: Boolean
    ) {
        val result = TranslateService.translate(source, lang)
        if (seq != requestSeq) return
        result.onSuccess { translated ->
            currentTranslation = translated
            lastTranslatedSource = source
            lastTranslatedLang = lang
            tvPreview.text = translated
            tvPreview.alpha = 1f
            setStatus(StatusState.Done)
            if (commitAfter) {
                val isSendMode = AppPrefs.getInstance().input.translateCommitMode.getValue() == TranslateCommitMode.CommitAndSend
                onCommitTranslation(translated, isSendMode)
            }
        }.onFailure {
            setStatus(StatusState.Failed)
        }
    }

    private fun resetPreview() {
        currentTranslation = ""
        lastTranslatedSource = ""
        lastTranslatedLang = null
        tvPreview.setText(R.string.translate_preview_placeholder)
        tvPreview.alpha = 0.6f
        setStatus(StatusState.Idle)
    }

    private fun setStatus(state: StatusState) {
        statusState = state
        when (state) {
            StatusState.Idle -> tvStatus.visibility = GONE
            StatusState.Loading -> {
                tvStatus.visibility = VISIBLE
                tvStatus.setText(R.string.translate_status_loading)
            }
            StatusState.Done -> {
                tvStatus.visibility = VISIBLE
                tvStatus.setText(R.string.translate_status_done)
            }
            StatusState.Failed -> {
                tvStatus.visibility = VISIBLE
                tvStatus.setText(R.string.translate_status_failed)
            }
        }
        applyStatusColors(ThemeManager.activeTheme)
    }

    private fun showTargetLangMenu() {
        val wrapper = ContextThemeWrapper(context, R.style.Theme_AppTheme)
        PopupMenu(wrapper, tvTargetLang).apply {
            TranslateTargetLang.entries.forEachIndexed { index, lang ->
                menu.add(0, index, index, lang.displayName)
            }
            setOnMenuItemClickListener { item ->
                val selected = TranslateTargetLang.entries.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
                if (selected != targetLang) {
                    targetLang = selected
                    AppPrefs.getInstance().input.translateTargetLang.setValue(selected)
                    tvTargetLang.text = "${selected.displayName} ▾"
                    triggerImmediateTranslate(commitAfter = false)
                }
                true
            }
            show()
        }
    }

    private fun copyCurrentTranslation() {
        if (currentTranslation.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("translation", currentTranslation))
        Toast.makeText(context, R.string.translate_copied, Toast.LENGTH_SHORT).show()
    }

    fun updateTheme(theme: Theme) {
        val radius = ThemeManager.prefs.keyRadius.getValue().toFloat().coerceAtLeast(dp(6).toFloat())
        val textColor = theme.keyTextColor
        setBackgroundColor(theme.barColor)

        tvSourceLang.background = roundedRect(theme.functionKeyBackgroundColor, radius)
        tvSourceLang.setTextColor(textColor)
        tvArrow.setTextColor(textColor)
        tvTargetLang.background = roundedRect(theme.functionKeyBackgroundColor, radius)
        tvTargetLang.setTextColor(textColor)
        btnClose.setTextColor(textColor)

        previewContainer.background = roundedRect(
            ColorUtils.blendARGB(theme.keyBackgroundColor, theme.barColor, 0.35f),
            radius
        )
        tvPreview.setTextColor(textColor)
        if (currentTranslation.isBlank()) tvPreview.alpha = 0.6f
        btnRetry.setTextColor(textColor)
        btnCopy.setTextColor(textColor)

        etSource.background = roundedRect(theme.keyBackgroundColor, radius)
        etSource.setTextColor(textColor)
        etSource.setHintTextColor(ColorUtils.setAlphaComponent(textColor, 140))

        btnClear.setTextColor(textColor)
        btnCommit.background = roundedRect(theme.accentKeyBackgroundColor, radius)
        btnCommit.setTextColor(theme.accentKeyTextColor)

        applyStatusColors(theme)
    }

    private fun applyStatusColors(theme: Theme) {
        val radius = dp(4).toFloat()
        if (statusState == StatusState.Failed) {
            val warnColor = Color.parseColor("#D9534F")
            tvStatus.background = roundedRect(ColorUtils.setAlphaComponent(warnColor, 36), radius)
            tvStatus.setTextColor(warnColor)
        } else {
            tvStatus.background = roundedRect(
                ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 40),
                radius
            )
            tvStatus.setTextColor(theme.keyTextColor)
        }
    }

    private fun roundedRect(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
    }

    private companion object {
        const val DEBOUNCE_MS = 350L
    }
}
