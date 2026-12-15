package app.briks.mobile.ui

import android.view.Gravity
import android.view.ViewGroup
import android.view.View
import android.widget.*
import app.briks.mobile.R

/**
 * Casca das telas pós-login: fundo do Briks, telas empilhadas (Amigos, Chamada, Ajustes e a Conversa por cima),
 * faixa verde "Em chamada" quando você está numa sala fora da aba Chamada, e a barra de navegação flutuante em pílula.
 * As telas são criadas uma vez e só trocam de visibilidade: o que foi digitado e a rolagem ficam como estavam.
 */
class AppShell(private val host: UiHost, restore: String? = null) {
    private val c = host.activity
    val view = FrameLayout(c)
    private val content = FrameLayout(c)
    private val column = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val frame = MaxWidthFrame(c)
    private val outer = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
    private val rail = FrameLayout(c)
    private var land = false
    private val friends = FriendsScreen(host) { f -> openChat(f) }
    private val groups = GroupsScreen(host)
    private val call = CallScreen(host)
    private val settings = SettingsScreen(host, { showAppearance() }, { showProfile() })
    private val profile: ProfileScreen = ProfileScreen(host) { showTab("settings") }
    private val appearance: AppearanceScreen = AppearanceScreen(host) { leaveAppearance() }
    var sub: String? = null; private set
    private val chat = ChatScreen(host) { closeChat() }
    private val banner = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
    private val bannerText = c.label("", 14f, Brand.INK, medium = true)
    private val nav = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = c.rounded(Brand.NAV_BG, 30f, Brand.GLASS_STROKE); setPadding(c.dp(6), c.dp(6), c.dp(6), c.dp(6)) }
    private val items = LinkedHashMap<String, LinearLayout>()
    var tab = "friends"; private set
    var chatFp: String? = null; private set

    init {
                view.addView(Backdrop(c), FrameLayout.LayoutParams(-1, -1))
        for (v in listOf(friends.view, groups.view, call.view, settings.view, appearance.view, profile.view, chat.view)) content.addView(v, FrameLayout.LayoutParams(-1, -1))
        column.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        banner.background = c.ripple(c.rounded(0x3357D28B, 22f, 0x8857D28B.toInt()), 22f); banner.setPadding(c.dp(16), 0, c.dp(16), 0)
        banner.addView(View(c).apply { background = c.rounded(Brand.ONLINE, 5f) }, LinearLayout.LayoutParams(c.dp(10), c.dp(10)))
        banner.addView(bannerText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(10) })
        banner.addView(c.label("Voltar à chamada", 13f, Brand.ONLINE, medium = true))
        banner.tap { showTab("call") }
        column.addView(banner, LinearLayout.LayoutParams(-1, c.dp(44)).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(8) })

        addItem("friends", "Amigos", R.drawable.ic_people); addItem("groups", "Grupos", R.drawable.ic_groups); addItem("call", "Chamada", R.drawable.ic_headset); addItem("settings", "Ajustes", R.drawable.ic_tune)
        column.addView(nav, LinearLayout.LayoutParams(-1, c.dp(64)).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(10) })
        outer.addView(rail, LinearLayout.LayoutParams(-2, -1)); rail.visibility = View.GONE
        outer.addView(column, LinearLayout.LayoutParams(0, -1, 1f))
        frame.addView(outer, FrameLayout.LayoutParams(-1, -1))
        view.addView(frame, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        // paisagem: a barra vira um trilho à esquerda (sobra altura para o conteúdo); tablets/paisagem: largura máxima centralizada
        view.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> val nl = (r - l) > (b - t); if (nl != land) view.post { applyLandscape(nl) } }
        applyLandscape(c.resources.displayMetrics.widthPixels > c.resources.displayMetrics.heightPixels)
        if (restore == "appearance") { showTab("settings"); showAppearance() } else if (restore == "profile") { showTab("settings"); showProfile() } else showTab(restore ?: "friends")
    }

    private fun leaveAppearance() { appearance.saveScroll(); showTab("settings") }
    fun showProfile() { showTab("settings"); sub = "profile"; settings.view.visibility = View.GONE; profile.view.visibility = View.VISIBLE }
    fun onProfile() { profile.refresh(); settings.refresh() }
    fun showAppearance() { showTab("settings"); sub = "appearance"; settings.view.visibility = View.GONE; appearance.view.visibility = View.VISIBLE }

    private fun addItem(id: String, text: String, icon: Int) {
        val it = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; tap { showTab(id) } }
        it.addView(c.icon(icon, Brand.DIM, 22)); it.addView(c.label(text, 14f, Brand.DIM, medium = true).apply { setPadding(c.dp(8), 0, 0, 0) })
        it.contentDescription = text
        items[id] = it; nav.addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { if (id != "friends") marginStart = c.dp(4) })
    }

    private fun applyLandscape(l: Boolean) {
        land = l
        frame.maxDp = if (l) 880 else 560
        (nav.parent as? ViewGroup)?.removeView(nav)
        if (l) {
            nav.orientation = LinearLayout.VERTICAL; nav.gravity = Gravity.CENTER
            rail.addView(nav, FrameLayout.LayoutParams(c.dp(68), -2, Gravity.CENTER_VERTICAL).apply { marginStart = c.dp(8); marginEnd = c.dp(4) }); rail.visibility = if (chatFp == null) View.VISIBLE else View.GONE
        } else {
            nav.orientation = LinearLayout.HORIZONTAL; nav.gravity = Gravity.CENTER_VERTICAL; rail.visibility = View.GONE
            column.addView(nav, LinearLayout.LayoutParams(-1, c.dp(64)).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(10) })
        }
        for ((id, it) in items) it.layoutParams = if (l) LinearLayout.LayoutParams(c.dp(56), c.dp(56)).apply { topMargin = c.dp(2); bottomMargin = c.dp(2) } else LinearLayout.LayoutParams(0, -1, 1f).apply { if (id != "friends") marginStart = c.dp(4) }
        call.setLandscape(l); paintNav(); content.requestLayout()
    }

    private fun paintNav() {
        for ((id, it) in items) {
            val sel = id == tab
            it.background = c.ripple(if (sel) c.gradientFill(24f) else c.rounded(0, 24f), 24f)
            (it.getChildAt(0) as ImageView).setColorFilter(if (sel) Brand.ON_ACCENT else Brand.DIM)
            (it.getChildAt(1) as TextView).apply { setTextColor(if (sel) Brand.ON_ACCENT else Brand.DIM); visibility = if (sel && !land) View.VISIBLE else View.GONE; isSingleLine = true }
            // a aba ativa mostra o rótulo: com 4 abas precisa de mais largura, senão "Chamada" quebra em duas linhas
            (it.layoutParams as? LinearLayout.LayoutParams)?.let { lp -> if (lp.width == 0) { lp.weight = if (sel && !land) 2.3f else 1f; it.layoutParams = lp } }
        }
    }

    fun showTab(t: String) {
        tab = t; chatFp = null; sub = null; appearance.view.visibility = View.GONE; profile.view.visibility = View.GONE
        friends.view.visibility = if (t == "friends") View.VISIBLE else View.GONE
        groups.view.visibility = if (t == "groups") View.VISIBLE else View.GONE
        call.view.visibility = if (t == "call") View.VISIBLE else View.GONE
        settings.view.visibility = if (t == "settings") View.VISIBLE else View.GONE
        chat.view.visibility = View.GONE
        nav.visibility = View.VISIBLE
        if (t == "call") call.refresh(); if (t == "settings") settings.refresh(); if (t == "friends") friends.refresh(); if (t == "groups") groups.refresh()
        paintNav(); syncBanner()
    }

    fun openChat(f: Friend) {
        host.openChat(f); chatFp = f.fp
        chat.open(f)
        friends.view.visibility = View.GONE; chat.view.visibility = View.VISIBLE
        nav.visibility = View.GONE; banner.visibility = View.GONE
    }

    fun closeChat() { if (chatFp == null) return; host.closeChat(); showTab("friends") }

    /** Botão Voltar do sistema: fecha a conversa; nas abas Chamada/Ajustes volta para Amigos. Devolve false para sair do app. */
    fun back(): Boolean { if (tab == "groups" && groups.back()) return true; if (sub != null) { if (sub == "appearance") appearance.saveScroll(); showTab("settings"); return true }; if (chatFp != null) { closeChat(); return true }; if (tab != "friends") { showTab("friends"); return true }; return false }

    private fun syncBanner() {
        val show = host.inRoom && tab != "call" && chatFp == null
        banner.visibility = if (show) View.VISIBLE else View.GONE
        if (show) bannerText.text = "Em chamada · ${host.roomName}"
    }

    // ----- avisos vindos do MainActivity
    fun onGroups() { groups.refresh() }
    fun onFriends() { if (tab == "groups") groups.refresh(); friends.refresh(); if (chatFp != null) host.friends.firstOrNull { it.fp == chatFp }?.let { chat.open(it) } }
    fun onMessages(fp: String) { if (chatFp == fp) chat.refreshMessages() }
    fun onCall() { call.refresh(); syncBanner(); if (tab == "settings") settings.refresh() }
    private var pip = false
    /** Janela flutuante (PiP): só a sala de voz, sem barra de navegação nem faixa "Voltar à chamada". */
    fun setPip(on: Boolean) {
        pip = on
        if (on) { showTab("call"); nav.visibility = View.GONE; banner.visibility = View.GONE; rail.visibility = View.GONE }
        else { nav.visibility = View.VISIBLE; applyLandscape(land); syncBanner() }
    }
    fun onPeers() { if (host.inRoom) call.refreshPeers() }
    fun onLevels() { if (tab == "call" && host.inRoom) call.refreshLevels() }
    fun onStatus() { friends.refresh(); if (tab == "call" && !host.inRoom) call.refresh(); if (tab == "settings") settings.refresh() }
    fun onNet() { call.refresh(); if (tab == "settings") settings.refresh() }
}
