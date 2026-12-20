package app.briks.mobile.ui

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import app.briks.mobile.R
import java.text.Normalizer

/** Lista de amigos: cabeçalho com você e o estado do app, busca, "Online" e "Offline" em cartões de vidro. */
class FriendsScreen(private val host: UiHost, private val onOpen: (Friend) -> Unit, private val groupsMatching: (String) -> List<GroupStore.Group> = { emptyList() }, private val onOpenGroup: (GroupStore.Group) -> Unit = {}) {
    private val c = host.activity
    /** A tela inteira rola (cabeçalho, busca e lista) num único ScrollView, o mesmo padrão dos Ajustes, que rola no aparelho. */
    val view: android.widget.ScrollView = android.widget.ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false; isFillViewport = true }
    private val inner = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val sub: TextView
    private val me: AvatarView
    private val hello: TextView
    private var query = ""
    private lateinit var searchField: SearchField
    private var touching = false; private var dirty = false; private var lastSig = ""
    private var lastScroll = -100_000L; private var scroller: android.widget.ScrollView? = null
    private val retry = Runnable { fill() }

    init {
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(20), c.dp(16), c.dp(20), c.dp(12)) }
        me = c.avatar(46, host.myName, host.myAvatarUrl)
        head.addView(me)
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, 0, 0) }
        hello = c.label("", 22f, Brand.INK, medium = true).also { col.addView(it) }
        sub = c.label("", 13f, Brand.DIM).apply { setPadding(0, c.dp(4), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }.also { col.addView(it) }
        head.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        inner.addView(head)

        searchField = SearchField(c, "Buscar amigos e grupos") { q -> query = q; fill() }
        inner.addView(searchField.view, LinearLayout.LayoutParams(-1, -2).apply { marginStart = c.dp(16); marginEnd = c.dp(16) })

        view.setOnScrollChangeListener { _, _, _, _, _ -> lastScroll = android.os.SystemClock.uptimeMillis() }
        scroller = view
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> touching = true
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { touching = false; if (dirty) view.post { fill() } }
            }
            false
        }
        list.setPadding(c.dp(16), 0, c.dp(16), c.dp(8))
        inner.addView(list, LinearLayout.LayoutParams(-1, -2))
        view.addView(inner, android.widget.FrameLayout.LayoutParams(-1, -2))
        refresh()
    }


    fun refresh() {
        hello.text = "Olá, ${host.myName.trim().split(" ").firstOrNull().orEmpty().ifEmpty { "você" }}"
        me.name = host.myName; me.photoUrl = host.myAvatarUrl; me.presence = 1
        sub.text = when {
            host.inRoom -> "Em chamada · ${host.roomName}"
            host.status.startsWith("Core desconectado") || host.status.startsWith("Erro") -> friendlyStatus(host.status)
            host.status.startsWith("Iniciando") -> "Conectando ao Briks…"
            host.myStatus.isNotEmpty() -> host.myStatus
            else -> "Online no celular"
        }
        fill()
    }


    private fun fill() {
        val gm = if (query.isBlank()) emptyList() else groupsMatching(query)
        val sig = query + "|" + gm.joinToString(",") { it.id + it.name } + "|" + host.friends.joinToString(";") { "${it.fp},${it.name},${it.nick},${it.online},${it.statusText},${it.avatarUrl}" }
        if (sig == lastSig && list.childCount > 0) { dirty = false; return }   // nada mudou: não mexe na lista
        // não refaz a lista enquanto o dedo está nela ou ela ainda desliza (fling): reconstruir interrompe o gesto
        if (touching || android.os.SystemClock.uptimeMillis() - lastScroll < 400) { dirty = true; view.removeCallbacks(retry); view.postDelayed(retry, 450); return }
        lastSig = sig; dirty = false
        val keep = scroller?.scrollY ?: 0
        list.removeAllViews()
        val all = host.friends
        if (all.isEmpty() && gm.isEmpty()) { list.addView(c.emptyState(R.drawable.ic_people, "Nenhum amigo por aqui ainda", "Adicione amigos pelo Briks no computador. Eles aparecem aqui na hora.")); return }
        val shown = all.filter { Search.matches(query, it.name, it.nick) }
        if (shown.isEmpty() && gm.isEmpty()) { list.addView(c.noResults(query) { searchField.clear() }); return }
        val on = shown.filter { it.online }.sortedBy { it.name.lowercase() }
        val off = shown.filter { !it.online }.sortedBy { it.name.lowercase() }
        if (on.isNotEmpty()) { list.addView(c.sectionTitle("Online · ${on.size}")); on.forEach { list.addView(card(it)) } }
        if (off.isNotEmpty()) { list.addView(c.sectionTitle("Offline · ${off.size}")); off.forEach { list.addView(card(it)) } }
        // busca única: com texto digitado, os grupos (e canais) que casam aparecem numa seção própria
        if (gm.isNotEmpty()) { list.addView(c.sectionTitle("Grupos · ${gm.size}")); gm.forEach { list.addView(groupCard(it)) } }
        if (keep > 0) scroller?.post { scroller?.scrollTo(0, keep) }
    }

    private fun groupCard(g: GroupStore.Group): View {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); background = c.ripple(c.glass(18f), 18f); tap { onOpenGroup(g) } }
        row.addView(c.avatar(48, g.name, GroupStore.imagePath(g.id)))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, c.dp(8), 0) }
        col.addView(c.label(g.name, 16f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val ch = g.channels.map { it.optString("name") }.filter { it.isNotEmpty() && Search.matches(query, it) }
        col.addView(c.label(if (ch.isNotEmpty() && !Search.matches(query, g.name)) "Canal " + ch.first() else "${g.members.size} membros", 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(c.icon(R.drawable.ic_chevron, Brand.DIM, 22))
        return row.also { it.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) } }
    }

    private fun card(f: Friend): View {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12))
            background = c.ripple(c.glass(18f), 18f); tap { onOpen(f) }
        }
        row.addView(c.avatar(48, f.name, f.avatarUrl, if (f.online) 1 else 2, f.online && f.mobile).also { it.dimmed = !f.online })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, c.dp(8), 0) }
        col.addView(c.label(f.name, 16f, if (f.online) Brand.INK else (Brand.INK and 0xFFFFFF) or 0xCC000000.toInt(), medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val line = buildString { if (f.nick.isNotEmpty()) append("@${f.nick}"); if (f.statusText.isNotEmpty()) { if (isNotEmpty()) append("  ·  "); append(f.statusText) } }
        if (line.isNotEmpty()) col.addView(c.label(line, 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(c.icon(R.drawable.ic_chat, Brand.DIM, 22))
        return row.also { it.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) } }
    }
}

object ViewGroupLP { fun match() = android.view.ViewGroup.LayoutParams(-1, -2) }
