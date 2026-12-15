package app.briks.mobile.ui

import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import app.briks.mobile.R
import java.text.SimpleDateFormat
import java.util.*

/** Conversa direta: barra com avatar e presença, bolhas (suas em gradiente, do amigo em vidro) e barra de entrada com botão de enviar. */
class ChatScreen(private val host: UiHost, private val onBack: () -> Unit) {
    private val c = host.activity
    val view: LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val msgs = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), c.dp(8), c.dp(14), c.dp(8)) }
    private val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
    private val avatar = AvatarView(c)
    private val title = c.label("", 18f, Brand.INK, medium = true)
    private val subtitle = c.label("", 12f, Brand.DIM)
    private val input = EditText(c)
    private val send = CircleButton(c, 48, R.drawable.ic_send)
    private val attachBtn = CircleButton(c, 44, R.drawable.ic_attach, Brand.DIM)
    private val emojiBtn = CircleButton(c, 44, R.drawable.ic_smile, Brand.DIM)
    private val emojiPanel = EmojiPanel(c) { e -> insertEmoji(e) }
    private var xferPending = false
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var friend: Friend? = null
    private val hm = SimpleDateFormat("HH:mm", Locale("pt", "BR"))

    init {
        // barra superior
        val bar = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(10), c.dp(16), c.dp(10)) }
        val back = CircleButton(c, 44, R.drawable.ic_back, Brand.INK).onTap { onBack() }; back.set(Brand.GLASS, stroke = Brand.GLASS_STROKE)
        back.contentDescription = "Voltar"
        bar.addView(back)
        avatar.layoutParams = LinearLayout.LayoutParams(c.dp(42), c.dp(42)).apply { marginStart = c.dp(12) }
        bar.addView(avatar)
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), 0, 0, 0) }
        title.maxLines = 1; title.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(title); subtitle.setPadding(0, c.dp(3), 0, 0); col.addView(subtitle)
        bar.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        view.addView(bar)
        view.addView(View(c).apply { setBackgroundColor(Brand.GLASS_STROKE) }, LinearLayout.LayoutParams(-1, 1))

        scroll.addView(msgs, ViewGroup.LayoutParams(-1, -2))
        view.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // barra de entrada
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(10)) }
        input.apply {
            hint = "Mensagem"; setHintTextColor(Brand.FAINT); setTextColor(Brand.INK); textSize = sp(16f)
            background = c.rounded(Brand.FIELD, 24f, Brand.FIELD_STROKE); setPadding(c.dp(18), c.dp(12), c.dp(18), c.dp(12))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4; imeOptions = EditorInfo.IME_ACTION_SEND
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { syncSend() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            })
            setOnFocusChangeListener { _, f -> background = c.rounded(Brand.FIELD, 24f, if (f) Brand.ACCENT_LINE else Brand.FIELD_STROKE) ; if (f) scrollDown() }
        }
        attachBtn.contentDescription = "Anexar"; attachBtn.set(0, tint = Brand.DIM); attachBtn.onTap { friend?.let { AttachKit.menu(c, it.fp) } }
        emojiBtn.contentDescription = "Emoji"; emojiBtn.set(0, tint = Brand.DIM); emojiBtn.onTap { toggleEmoji() }
        row.addView(attachBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(48)))
        row.addView(emojiBtn, LinearLayout.LayoutParams(c.dp(44), c.dp(48)))
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        send.contentDescription = "Enviar"; send.onTap { doSend() }
        row.addView(send, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginStart = c.dp(8) })
        view.addView(row)
        emojiPanel.visibility = View.GONE
        view.addView(emojiPanel, LinearLayout.LayoutParams(-1, c.dp(300)))
        input.setOnClickListener { hideEmoji() }
        Transfers.onChange = { fp -> if (fp == friend?.fp) refreshSoon() }   // anexo novo/andando: refaz a conversa sem pular a rolagem
        syncSend()
        view.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t < ob - ot) scrollDown() }   // teclado abriu: mantém a última mensagem à vista
    }

    private fun toggleEmoji() {
        if (emojiPanel.visibility == View.VISIBLE) { hideEmoji(); (c.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input, 0); return }
        (c.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        emojiPanel.visibility = View.VISIBLE; emojiBtn.set(Brand.ACCENT_SOFT, tint = Brand.LINK, stroke = Brand.ACCENT_LINE); scrollDown()
    }
    private fun hideEmoji() { emojiPanel.visibility = View.GONE; emojiBtn.set(0, tint = Brand.DIM) }
    private fun insertEmoji(e: String) {
        val (t, pos) = EmojiLogic.insertAt(input.text.toString(), input.selectionStart, input.selectionEnd, e)
        input.setText(t); input.setSelection(pos.coerceIn(0, t.length))
    }
    private fun refreshSoon() {
        if (xferPending) return; xferPending = true
        ui.postDelayed({ xferPending = false; val y = scroll.scrollY; val bottom = msgs.height - scroll.height - y < c.dp(80); refreshMessages(); if (!bottom) scroll.post { scroll.scrollTo(0, y) } }, 250)
    }

    private fun syncSend() {
        val ok = input.text.toString().trim().isNotEmpty()
        if (ok) send.set(0, tint = Brand.ON_ACCENT).also { send.background = c.ripple(c.gradientFill(24f).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }, 0f, oval = true) }
        else send.set(Brand.GLASS_STRONG, tint = Brand.FAINT)
        send.isEnabled = ok
    }

    private fun doSend() {
        val f = friend ?: return
        val t = input.text.toString().trim(); if (t.isEmpty()) return
        host.sendMessage(f.fp, t); input.setText(""); refreshMessages()
    }

    fun open(f: Friend) {
        friend = f
        title.text = f.name
        avatar.name = f.name; avatar.photoUrl = f.avatarUrl; avatar.presence = if (f.online) 1 else 2; avatar.mobile = f.online && f.mobile
        subtitle.text = if (f.online) (if (f.mobile) "Online no celular" else "Online") else "Offline"; subtitle.setTextColor(if (f.online) Brand.ONLINE else Brand.DIM)
        input.setText(""); syncSend(); hideEmoji(); refreshMessages()
    }

    fun refreshMessages() {
        val f = friend ?: return
        msgs.removeAllViews()
        val list = host.messages(f.fp); val files = Transfers.forPeer(f.fp)
        if (list.isEmpty() && files.isEmpty()) {
            msgs.addView(c.emptyState(R.drawable.ic_chat, "Diga oi para ${f.name.split(" ").first()}", "As mensagens vão direto para o Briks dele, no computador ou no celular."))
        }
        var prev: Msg? = null
        for (item in (list.map { it.at to it as Any } + files.map { it.at to it as Any }).sortedBy { it.first }.map { it.second }) {
            if (item is Xfer) { msgs.addView(fileRow(item)); prev = null; continue }
            val m = item as Msg
            val joined = prev != null && prev.mine == m.mine && m.at - prev.at < 120_000
            msgs.addView(bubble(m, joined))
            prev = m
        }
        scrollDown()
    }

    private fun fileRow(x: Xfer): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = if (x.mine) Gravity.END else Gravity.START }
        box.addView(c.attachCard(x) { refreshSoon() }, LinearLayout.LayoutParams(-2, -2))
        box.addView(c.label(hm.format(Date(x.at)), 11f, Brand.FAINT).apply { setPadding(c.dp(6), c.dp(3), c.dp(6), 0) }, LinearLayout.LayoutParams(-2, -2))
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(10) }
        return box
    }

    private fun scrollDown() { scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }

    /** Bolha: cantos de 20dp e a quina junto ao remetente com 6dp (a "cauda"); o gradiente é pintado pelo próprio fundo, sem sobras. */
    private fun bubble(m: Msg, joined: Boolean): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = if (m.mine) Gravity.END else Gravity.START }
        val tv = TextView(c).apply {
            text = m.text; textSize = sp(if (EmojiLogic.isEmojiOnly(m.text)) 34f else 16f); setTextColor(if (m.mine && Brand.BUBBLE_OWN == 0) Brand.ON_ACCENT else Brand.INK); setLineSpacing(0f, 1.1f); setTextIsSelectable(false)
            setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10)); maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtMost(c.dp(420))
            background = if (m.mine)
                android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, if (Brand.BUBBLE_OWN != 0) intArrayOf(Brand.BUBBLE_OWN, Brand.BUBBLE_OWN) else intArrayOf(Brand.BLUE, Brand.VIOLET)).apply {
                    cornerRadii = floatArrayOf(20f, 20f, 20f, 20f, 6f, 6f, 20f, 20f).map { it * Brand.radiusK * resources.displayMetrics.density }.toFloatArray() }
            else c.roundedCorners(Brand.GLASS_STRONG, 20f, 20f, 20f, 6f, Brand.GLASS_STROKE)
        }
        box.addView(tv, LinearLayout.LayoutParams(-2, -2))
        box.addView(c.label(hm.format(Date(m.at)), 11f, Brand.FAINT).apply { setPadding(c.dp(6), c.dp(3), c.dp(6), 0) }, LinearLayout.LayoutParams(-2, -2))
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(if (joined) 3 else 10) }
        return box
    }

    fun focusInput() { input.requestFocus() }
}
