package com.yuyan.imemodule.view

import android.view.View
import android.widget.RelativeLayout
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager

/**
 * 快捷翻译面板容器，挂载于主键盘上方。
 */
class TranslatePanel(
    private val container: RelativeLayout,
    private val anchor: View,
    private val onCommitTranslation: (translatedText: String, sendAfterCommit: Boolean) -> Unit,
    private val onClose: () -> Unit
) {
    var isShowing = false
        private set

    private var barView: TranslateBarView? = null

    val visibleView: TranslateBarView?
        get() = barView?.takeIf { isShowing }

    fun show(): TranslateBarView {
        val view = ensureView()
        isShowing = true
        view.syncConfig()
        view.visibility = View.VISIBLE
        return view
    }

    fun hide() {
        val view = barView ?: return
        isShowing = false
        view.cancelPending()
        view.clearEditorFocus()
        view.visibility = View.GONE
    }

    fun syncVisibility() {
        barView?.visibility = if (isShowing) View.VISIBLE else View.GONE
    }

    fun updateTheme(theme: Theme) {
        barView?.updateTheme(theme)
    }

    private fun ensureView(): TranslateBarView {
        barView?.let { return it }
        val view = TranslateBarView(
            context = container.context,
            onCommitTranslation = onCommitTranslation,
            onClose = onClose
        ).apply {
            visibility = View.GONE
            updateTheme(ThemeManager.activeTheme)
        }
        container.addView(
            view,
            RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ABOVE, anchor.id)
                addRule(RelativeLayout.ALIGN_LEFT, anchor.id)
            }
        )
        barView = view
        return view
    }
}
