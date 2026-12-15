package app.briks.mobile.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import app.briks.mobile.R

/** Botão de emoji + painel que alterna com o teclado (como no WhatsApp). Reutilizável em qualquer campo de mensagem. */
class EmojiBar(private val c: Context, private val input: EditText, startOpen: Boolean = false, private val onState: (Boolean) -> Unit = {}) {
    val button = CircleButton(c, 44, R.drawable.ic_smile, Brand.DIM)
    val panel = EmojiPanel(c) { e -> insert(e) }
    val isOpen get() = panel.visibility == View.VISIBLE

    init {
        button.contentDescription = "Emoji"
        panel.layoutParams = LinearLayout.LayoutParams(-1, c.dp(300))
        input.setOnClickListener { hide() }
        button.onTap { toggle() }
        if (startOpen) show(false) else hide()
    }

    /** Põe o botão antes do campo na linha; o painel (`panel`) o chamador coloca logo abaixo da linha. */
    fun attach(row: ViewGroup) {
        row.addView(button, row.indexOfChild(input).coerceAtLeast(0), LinearLayout.LayoutParams(c.dp(44), c.dp(48)))
    }

    private fun ime() = c.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    fun toggle() { if (isOpen) { hide(); ime().showSoftInput(input, 0) } else show(true) }
    fun show(closeKeyboard: Boolean) {
        if (closeKeyboard) ime().hideSoftInputFromWindow(input.windowToken, 0)
        panel.visibility = View.VISIBLE; button.set(Brand.ACCENT_SOFT, tint = Brand.LINK, stroke = Brand.ACCENT_LINE); onState(true)
    }
    fun hide() { panel.visibility = View.GONE; button.set(0, tint = Brand.DIM); onState(false) }
    private fun insert(e: String) {
        val (t, pos) = EmojiLogic.insertAt(input.text.toString(), input.selectionStart, input.selectionEnd, e)
        input.setText(t); input.setSelection(pos.coerceIn(0, t.length))
    }
}
