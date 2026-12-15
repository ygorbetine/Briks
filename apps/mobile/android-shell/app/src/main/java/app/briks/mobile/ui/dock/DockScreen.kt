package app.briks.mobile.ui.dock

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.briks.mobile.R
import app.briks.mobile.ui.*

/**
 * Aba "Espaço": blocos modulares (Amigos, Chamada, Membros, Conversa, Transmissão) que o usuário arruma como quiser.
 * Pressione e segure o título de um bloco para movê-lo; arraste a barrinha entre blocos para mudar o tamanho.
 */
class DockScreen(private val host: UiHost, private val onOpenChat: (Friend) -> Unit) {
    private val c = host.activity
    val view = FrameLayout(c)
    private var selected: String? = null
    private val bodies = LinkedHashMap<String, FrameLayout>()
    private val menu = FrameLayout(c).apply { visibility = View.GONE }
    private val dock: DockLayout

    init {
        fun holder(id: String) = FrameLayout(c).also { bodies[id] = it }
        val panels = listOf(
            DockPanel("amigos", "Amigos", R.drawable.ic_people, holder("amigos")),
            DockPanel("chamada", "Chamada", R.drawable.ic_headset, holder("chamada")),
            DockPanel("conversa", "Conversa", R.drawable.ic_chat, holder("conversa")),
            DockPanel("membros", "Membros", R.drawable.ic_people, holder("membros")),
            DockPanel("transmissao", "Transmissão", R.drawable.ic_cloud, holder("transmissao")),
        )
        dock = DockLayout(c, "espaco", panels, { portrait ->
            if (portrait) Split(true, 0.40f, Leaf("amigos"), Split(true, 0.5f, Leaf("chamada"), Leaf("conversa")))
            else Split(false, 0.34f, Leaf("amigos"), Split(false, 0.5f, Leaf("chamada"), Leaf("conversa")))
        })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(20), c.dp(20), c.dp(14), c.dp(8)) }
        head.addView(c.label("Espaço", 24f, Brand.INK, medium = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(c.glassButton("Restaurar", Brand.DIM, 16f) { dock.resetLayout() }.apply { textSize = sp(13f) }, LinearLayout.LayoutParams(-2, c.dp(38)).apply { marginEnd = c.dp(8) })
        head.addView(c.primaryButton("Bloco", iconRes = R.drawable.ic_add, radius = 16f) { showMenu() }.apply { textSize = sp(13f); minimumWidth = 0 }, LinearLayout.LayoutParams(-2, c.dp(38)))
        col.addView(head, LinearLayout.LayoutParams(-1, -2))
        col.addView(dock, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(6) })
        view.addView(col, FrameLayout.LayoutParams(-1, -1))
        view.addView(menu, FrameLayout.LayoutParams(-1, -1))
        refresh()
    }

    private fun sp(v: Float) = v * Brand.textScale

    // ---------------------------------------------------------------- menu "adicionar bloco"
    fun showMenu() {
        menu.removeAllViews()
        menu.setBackgroundColor(0x99000000.toInt()); menu.setOnClickListener { hideMenu() }
        val card = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(8), c.dp(8), c.dp(8), c.dp(8)); background = c.rounded(Brand.NIGHT or 0xFF000000.toInt(), 24f, Brand.GLASS_STROKE); isClickable = true }
        card.addView(c.label("Adicionar bloco", 16f, Brand.INK, medium = true).apply { setPadding(c.dp(12), c.dp(10), c.dp(12), c.dp(6)) })
        val left = dock.absent()
        if (left.isEmpty()) card.addView(c.label("Todos os blocos já estão na tela.", 14f, Brand.DIM).apply { setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(12)) })
        for (p in left) {
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(12), 0, c.dp(12), 0); background = c.ripple(c.rounded(0, 16f), 16f); tap { if (dock.addPanel(p.id)) hideMenu() else android.widget.Toast.makeText(c, "Não cabe: feche ou recolha um bloco primeiro.", android.widget.Toast.LENGTH_SHORT).show() } }
            row.addView(c.icon(p.icon, Brand.DIM, 22)); row.addView(c.label(p.title, 16f, Brand.INK, medium = true).apply { setPadding(c.dp(14), 0, 0, 0) })
            card.addView(row, LinearLayout.LayoutParams(-1, c.dp(52)))
        }
        card.addView(c.label("Layouts prontos", 16f, Brand.INK, medium = true).apply { setPadding(c.dp(12), c.dp(14), c.dp(12), c.dp(2)) })
        card.addView(c.label("Pontos de partida: depois é só arrastar, fechar ou recolher.", 12f, Brand.DIM).apply { setPadding(c.dp(12), 0, c.dp(12), c.dp(6)) })
        for (pr in Presets.ALL) {
            val row = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(8)); background = c.ripple(c.rounded(0, 16f), 16f); tap { dock.applyPreset(pr); hideMenu() } }
            row.addView(c.label(pr.title, 15f, Brand.INK, medium = true)); row.addView(c.label(pr.hint, 12f, Brand.DIM))
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        menu.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { marginStart = c.dp(28); marginEnd = c.dp(28) })
        menu.visibility = View.VISIBLE
    }
    fun hideMenu() { menu.visibility = View.GONE; menu.removeAllViews() }
    val menuOpen get() = menu.visibility == View.VISIBLE

    /** Para renders e testes. */
    val layout get() = dock

    // ---------------------------------------------------------------- conteúdo dos blocos
    fun refresh() {
        if (dock.dragging) return
        fill("amigos", friendsBody()); fill("chamada", callBody()); fill("membros", membersBody()); fill("conversa", chatBody()); fill("transmissao", c.emptyState(R.drawable.ic_cloud, "Ninguém transmitindo", "Quando um amigo da sala transmitir a tela, ela aparece aqui."))
    }
    private fun fill(id: String, v: View) { bodies[id]?.let { it.removeAllViews(); it.addView(v, FrameLayout.LayoutParams(-1, -1)) } }

    private fun scroll(inner: LinearLayout): View = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(inner, FrameLayout.LayoutParams(-1, -2)) }
    private fun box() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(8), c.dp(2), c.dp(8), c.dp(10)) }

    private fun friendsBody(): View {
        val b = box()
        if (host.friends.isEmpty()) return c.emptyState(R.drawable.ic_people, "Nenhum amigo ainda", "Adicione amigos pelo Briks no computador.")
        for (f in host.friends.sortedWith(compareByDescending<Friend> { it.online }.thenBy { it.name.lowercase() })) {
            val sel = f.fp == selected
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(6), c.dp(8), c.dp(6))
                background = c.ripple(if (sel) c.rounded(Brand.ACCENT_SOFT, 14f) else c.rounded(0, 14f), 14f)
                tap { selected = f.fp; refresh() }; setOnLongClickListener { onOpenChat(f); true } }
            row.addView(c.avatar(34, f.name, f.avatarUrl, if (f.online) 1 else 2).also { it.dimmed = !f.online }, LinearLayout.LayoutParams(c.dp(34), c.dp(34)))
            val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(10), 0, 0, 0) }
            t.addView(c.label(f.name, 14f, if (f.online) Brand.INK else Brand.DIM, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (f.nick.isNotEmpty()) t.addView(c.label("@${f.nick}", 12f, Brand.DIM).apply { maxLines = 1 })
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            b.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        return scroll(b)
    }

    private fun callBody(): View {
        if (!host.inRoom) return c.emptyState(R.drawable.ic_headset, "Fora da chamada", "Entre numa sala pela aba Chamada.")
        // Controles nunca cortam: com pouca altura o bloco vira só a barra de ícones (compacta) e centraliza; o resto rola
        val info = ArrayList<View>()
        lateinit var rowV: LinearLayout
        val b = object : LinearLayout(c) {
            override fun onMeasure(w: Int, h: Int) {
                val avail = (parent as? View)?.height ?: 0      // dentro do ScrollView a medida vem sem limite: vale a altura do pai
                val compact = avail > 0 && avail < c.dp(150)
                val pw = (parent as? View)?.width ?: 0
                if (pw > 0) {   // botões encolhem para os 3 caberem na largura do bloco
                    val hp = if (pw < c.dp(150)) c.dp(4) else c.dp(12)
                    val size = minOf(c.dp(48), (pw - 2 * hp - c.dp(12)) / 3).coerceAtLeast(c.dp(26))
                    val gap = minOf(c.dp(10), c.dp(6))
                    for (i in 0 until rowV.childCount) { val lp = rowV.getChildAt(i).layoutParams as LinearLayout.LayoutParams; lp.width = size; lp.height = size; val mg = if (i < rowV.childCount - 1) gap else 0; lp.marginEnd = mg; lp.rightMargin = mg; rowV.getChildAt(i).layoutParams = lp }
                }
                info.forEach { it.visibility = if (compact) View.GONE else View.VISIBLE }
                val hp2 = if (pw < c.dp(150)) c.dp(4) else c.dp(12)
                setPadding(hp2, c.dp(if (compact) 2 else 4), hp2, c.dp(if (compact) 2 else 12))
                super.onMeasure(w, h)
            }
        }.apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        b.addView(c.label(host.roomName, 16f, Brand.INK, medium = true).also { info += it })
        b.addView(c.label(if (host.activeMode == "sfu") "Servidor" else "Direto", 12f, Brand.ONLINE).apply { setPadding(0, c.dp(2), 0, c.dp(10)) }.also { info += it })
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun btn(res: Int, on: Boolean, danger: Boolean = false, cd: String, f: () -> Unit) = FrameLayout(c).apply {
            background = c.ripple(c.rounded(if (danger) 0x66E95555 else if (on) 0x6657D28B else 0x44E95555, 28f), 28f); contentDescription = cd; tap { f() }
            addView(c.icon(res, Brand.INK, 22), FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
        }
        row.addView(btn(if (host.micOn) R.drawable.ic_mic else R.drawable.ic_mic_off, host.micOn, cd = "Microfone") { host.setMic(!host.micOn); refresh() }, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginEnd = c.dp(10) })
        row.addView(btn(if (host.deaf) R.drawable.ic_headset_off else R.drawable.ic_headset, !host.deaf, cd = "Ouvir") { host.setDeaf(!host.deaf); refresh() }, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginEnd = c.dp(10) })
        row.addView(btn(R.drawable.ic_call_end, false, true, "Sair da sala") { host.leaveRoom(); refresh() }, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
        rowV = row
        b.addView(row)
        return android.widget.ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = true; addView(b, FrameLayout.LayoutParams(-1, -2)) }
    }

    private fun membersBody(): View {
        if (!host.inRoom) return c.emptyState(R.drawable.ic_people, "Sala vazia", "Quem estiver na chamada aparece aqui.")
        val b = box()
        b.addView(peerRow(host.myName + " (você)", host.micOn, false))
        for (p in host.peers) b.addView(peerRow(p.name.ifEmpty { "Amigo" }, !p.micOff, p.deaf))
        return scroll(b)
    }
    private fun peerRow(name: String, micOn: Boolean, deaf: Boolean): View = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(6), c.dp(8), c.dp(6))
        addView(c.avatar(30, name, "", 1), LinearLayout.LayoutParams(c.dp(30), c.dp(30)))
        addView(c.label(name, 14f, Brand.INK).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(c.dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (!micOn) addView(c.icon(R.drawable.ic_mic_off, Brand.DANGER, 16))
        if (deaf) addView(c.icon(R.drawable.ic_headset_off, Brand.DANGER, 16).apply { setPadding(c.dp(6), 0, 0, 0) })
    }

    private fun chatBody(): View {
        val f = host.friends.firstOrNull { it.fp == selected } ?: return c.emptyState(R.drawable.ic_chat, "Escolha um amigo", "Toque num amigo para ver a conversa aqui. Segure para abrir inteira.")
        val b = box()
        b.addView(c.label(f.name, 13f, Brand.DIM, medium = true).apply { setPadding(c.dp(6), c.dp(2), 0, c.dp(6)) })
        val msgs = host.messages(f.fp).takeLast(30)
        if (msgs.isEmpty()) b.addView(c.label("Sem mensagens ainda.", 13f, Brand.DIM).apply { setPadding(c.dp(6), c.dp(4), 0, 0) })
        for (m in msgs) b.addView(c.label(m.text, 14f, if (m.mine) Brand.LINK else Brand.INK).apply { setPadding(c.dp(6), c.dp(3), c.dp(6), c.dp(3)); gravity = if (m.mine) Gravity.END else Gravity.START }, LinearLayout.LayoutParams(-1, -2))
        return scroll(b).also { sv -> sv.post { (sv as ScrollView).fullScroll(View.FOCUS_DOWN) } }
    }

    fun onMessages(fp: String) { if (fp == selected) refresh() }
}
