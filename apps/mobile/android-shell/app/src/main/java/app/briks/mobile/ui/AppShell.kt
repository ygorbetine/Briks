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
    private val content = FadeFrame(c)
    private val column = FrameLayout(c)
    /** Faixa "Em chamada" + barra de navegação: flutua sobre o conteúdo, que passa por baixo com fade. */
    private val overlay = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val scrollBase = java.util.WeakHashMap<View, Int>()
    private var inset = 0
    private val frame = MaxWidthFrame(c)
    private val outer = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
    private val rail = FrameLayout(c)
    private var land = false
    private val friends = FriendsScreen(host, { f -> openChat(f) }, { q -> GroupStore.all().filter { groups.matchesGroup(q, it) } }, { g -> showTab("groups"); groups.open(g) })
    private val groups = GroupsScreen(host)
    private val call = CallScreen(host)
    private val space = app.briks.mobile.ui.dock.DockScreen(host) { f -> openChat(f) }
    private val settings = SettingsScreen(host, { showAppearance() }, { showProfile() })
    private val profile: ProfileScreen = ProfileScreen(host) { showTab("settings") }
    private val appearance: AppearanceScreen = AppearanceScreen(host) { leaveAppearance() }
    var sub: String? = null; private set
    /** Aba Espaço (blocos): exposta para renders e testes. */
    val dockScreen get() = space
    private val chat = ChatScreen(host) { closeChat() }
    private val banner = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
    private val bannerText = c.label("", 14f, Brand.INK, medium = true)
    private val nav = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = c.rounded(Brand.NAV_BG, 30f, Brand.GLASS_STROKE); setPadding(c.dp(6), c.dp(6), c.dp(6), c.dp(6)) }
    private val items = LinkedHashMap<String, LinearLayout>()
    var tab = "friends"; private set
    var chatFp: String? = null; private set

    init {
                view.addView(Backdrop(c), FrameLayout.LayoutParams(-1, -1))
        for (v in listOf(friends.view, groups.view, call.view, space.view, settings.view, appearance.view, profile.view, chat.view)) content.addView(v, FrameLayout.LayoutParams(-1, -1))
        column.addView(content, FrameLayout.LayoutParams(-1, -1))
        column.addView(overlay, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> content.invalidate() }
        overlay.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) updateInsets() }

        banner.background = c.ripple(c.rounded(0x3357D28B, 22f, 0x8857D28B.toInt()), 22f); banner.setPadding(c.dp(16), 0, c.dp(16), 0)
        banner.addView(View(c).apply { background = c.rounded(Brand.ONLINE, 5f) }, LinearLayout.LayoutParams(c.dp(10), c.dp(10)))
        banner.addView(bannerText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(10) })
        banner.addView(c.label("Voltar à chamada", 13f, Brand.ONLINE, medium = true))
        banner.tap { showTab("call") }
        overlay.addView(banner, LinearLayout.LayoutParams(-1, c.dp(44)).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(8) })

        addItem("friends", "Amigos", R.drawable.ic_people); addItem("groups", "Grupos", R.drawable.ic_groups); addItem("call", "Chamada", R.drawable.ic_headset); addItem("space", "Espaço", R.drawable.ic_grid); addItem("settings", "Ajustes", R.drawable.ic_tune)
        overlay.addView(nav, LinearLayout.LayoutParams(-1, c.dp(64)).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(10) })
        outer.addView(rail, LinearLayout.LayoutParams(-2, -1)); rail.visibility = View.GONE
        outer.addView(column, LinearLayout.LayoutParams(0, -1, 1f))
        frame.addView(outer, FrameLayout.LayoutParams(-1, -1))
        view.addView(frame, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        // paisagem: a barra vira um trilho à esquerda (sobra altura para o conteúdo); tablets/paisagem: largura máxima centralizada
        view.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> val nl = (r - l) > (b - t); if (nl != land) view.post { applyLandscape(nl) } }
        applyLandscape(c.resources.displayMetrics.widthPixels > c.resources.displayMetrics.heightPixels)
        if (restore == "appearance") { showTab("settings"); showAppearance() } else if (restore == "profile") { showTab("settings"); showProfile() } else showTab(restore ?: "friends")
    }

    /** Deixa o fim das listas rolar acima da barra flutuante e liga o fade; a aba Chamada só ganha margem (o dock fica acima da barra). */
    private fun updateInsets() {
        val h = overlay.height.let { if (overlay.visibility == View.GONE) 0 else it }
        inset = h
        val pad = if (h > 0) h + c.dp(32) else 0
        for (v in listOf(friends.view, groups.listScroll, settings.view, appearance.view, profile.view)) applyScrollPad(v, pad)
        for (cv in listOf(call.view, space.view)) (cv.layoutParams as? FrameLayout.LayoutParams)?.let { lp -> val m = if (h > 0) h else 0; if (lp.bottomMargin != m) { lp.bottomMargin = m; cv.layoutParams = lp } }
        content.fadeOn = h > 0 && tab != "call" && tab != "space"
        content.erasePx = if (h > 0) h - c.dp(4) else 0
        content.fadePx = c.dp(36)
        content.glass.clear(); content.glass.add(nav to c.dp(30).toFloat()); content.glass.add(banner to c.dp(22).toFloat())
        content.invalidate()
    }
    private fun applyScrollPad(v: View, pad: Int) {
        if (v is ScrollView) {
            val base = scrollBase.getOrPut(v) { v.paddingBottom }
            v.clipToPadding = false
            val want = base + pad
            if (v.paddingBottom != want) v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, want)
        } else if (v is ViewGroup && v !is HorizontalScrollView) for (i in 0 until v.childCount) applyScrollPad(v.getChildAt(i), pad)
    }

    private fun leaveAppearance() { appearance.saveScroll(); showTab("settings") }
    fun showProfile() { showTab("settings"); sub = "profile"; settings.view.visibility = View.GONE; profile.view.visibility = View.VISIBLE }
    fun onProfile() { profile.refresh(); settings.refresh() }
    fun showAppearance() { showTab("settings"); sub = "appearance"; settings.view.visibility = View.GONE; appearance.view.visibility = View.VISIBLE }

    private fun addItem(id: String, text: String, icon: Int) {
        val it = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; tap { showTab(id) } }
        it.addView(c.icon(icon, Brand.DIM, 22)); it.addView(c.label(text, 14f, Brand.DIM, medium = true).apply { setPadding(c.dp(6), 0, 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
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
            overlay.addView(nav, LinearLayout.LayoutParams(-1, c.dp(64)).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(10) })
        }
        for ((id, it) in items) it.layoutParams = if (l) LinearLayout.LayoutParams(c.dp(56), c.dp(56)).apply { topMargin = c.dp(2); bottomMargin = c.dp(2) } else LinearLayout.LayoutParams(0, -1, 1f).apply { if (id != "friends") marginStart = c.dp(4) }
        call.setLandscape(l); paintNav(); content.requestLayout()
    }

    private fun paintNav() {
        for ((id, it) in items) {
            val sel = id == tab
            // pronta para 4+ abas em 320dp: a aba ativa (ícone + nome) ganha mais largura e as outras ficam só no ícone
            if (!land) (it.layoutParams as? LinearLayout.LayoutParams)?.let { lp -> val w = if (sel) 1.7f else 1f; if (lp.weight != w) { lp.weight = w; it.layoutParams = lp } }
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
        space.view.visibility = if (t == "space") View.VISIBLE else View.GONE
        settings.view.visibility = if (t == "settings") View.VISIBLE else View.GONE
        chat.view.visibility = View.GONE
        nav.visibility = View.VISIBLE
        if (t == "call") call.refresh(); if (t == "settings") settings.refresh(); if (t == "friends") friends.refresh(); if (t == "groups") groups.refresh(); if (t == "space") space.refresh()
        paintNav(); syncBanner(); content.post { updateInsets() }
    }

    fun openChat(f: Friend) {
        host.openChat(f); chatFp = f.fp
        chat.open(f)
        friends.view.visibility = View.GONE; chat.view.visibility = View.VISIBLE
        nav.visibility = View.GONE; banner.visibility = View.GONE; content.post { updateInsets() }
    }

    fun closeChat() { if (chatFp == null) return; host.closeChat(); showTab("friends") }

    /** Botão Voltar do sistema: fecha a conversa; nas abas Chamada/Ajustes volta para Amigos. Devolve false para sair do app. */
    fun back(): Boolean { if (tab == "groups" && groups.back()) return true; if (sub != null) { if (sub == "appearance") appearance.saveScroll(); showTab("settings"); return true }; if (chatFp != null) { closeChat(); return true }; if (tab != "friends") { showTab("friends"); return true }; return false }

    private fun syncBanner() {
        val show = host.inRoom && tab != "call" && chatFp == null
        banner.visibility = if (show) View.VISIBLE else View.GONE
        if (show) bannerText.text = "Em chamada · ${host.roomLabel}"
    }

    // ----- avisos vindos do MainActivity
    fun onGroups() { groups.refresh() }
    fun onFriends() { if (tab == "groups") groups.refresh(); friends.refresh(); space.refresh(); if (chatFp != null) host.friends.firstOrNull { it.fp == chatFp }?.let { chat.open(it) } }
    fun onMessages(fp: String) { if (chatFp == fp) chat.refreshMessages(); space.onMessages(fp) }
    fun onCall() { call.refresh(); space.refresh(); syncBanner(); if (tab == "settings") settings.refresh() }
    private var pip = false
    /** Janela flutuante (PiP): só a sala de voz, sem barra de navegação nem faixa "Voltar à chamada". */
    fun setPip(on: Boolean) {
        pip = on
        if (on) { showTab("call"); nav.visibility = View.GONE; banner.visibility = View.GONE; rail.visibility = View.GONE }
        else { nav.visibility = View.VISIBLE; applyLandscape(land); syncBanner() }
    }
    fun onPeers() { if (host.inRoom) call.refreshPeers(); space.refresh() }
    fun onLevels() { if (tab == "call" && host.inRoom) call.refreshLevels() }
    fun onStatus() { friends.refresh(); if (tab == "call" && !host.inRoom) call.refresh(); if (tab == "settings") settings.refresh() }
    fun onNet() { call.refresh(); if (tab == "settings") settings.refresh() }
}

/**
 * Conteúdo que se dissolve (alfa) nos últimos px acima da barra flutuante e some por completo atrás dela, e por trás
 * das "pílulas de vidro" (barra e faixa Em chamada) desenha o próprio conteúdo borrado e mais saturado: vidro líquido.
 * O fade não depende do fundo. O desfoque usa RenderEffect (Android 12+, canvas acelerado); antes disso/sem GPU a pílula
 * fica só translúcida, como antes.
 */
class FadeFrame(ctx: android.content.Context) : FrameLayout(ctx) {
    var fadeOn = false; var erasePx = 0; var fadePx = 0
    /** Pílulas de vidro: a view (barra/faixa) e o raio dos cantos em px. */
    val glass = ArrayList<Pair<View, Float>>()
    private val paint = android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT) }
    private val nodes = HashMap<View, android.graphics.RenderNode>()
    private val path = android.graphics.Path()
    private val loc = IntArray(2); private val myLoc = IntArray(2)

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (!fadeOn || erasePx <= 0 || width == 0) { super.dispatchDraw(canvas); return }
        val w = width.toFloat(); val h = height.toFloat()
        val full = h - erasePx; val start = full - fadePx
        paint.shader = android.graphics.LinearGradient(0f, start, 0f, full, 0x00000000, -0x1000000, android.graphics.Shader.TileMode.CLAMP)
        // acelerado (Android 10+): os filhos são desenhados UMA vez num RenderNode; o fade e o vidro só reaproveitam essa gravação (rolagem mais leve)
        if (android.os.Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated) {
            val src = srcNode ?: android.graphics.RenderNode("conteudo").also { srcNode = it }
            src.setPosition(0, 0, width, height)
            val rc = src.beginRecording()
            try { super.dispatchDraw(rc) } finally { src.endRecording() }
            val save = canvas.saveLayer(0f, 0f, w, h, null)
            canvas.drawRenderNode(src)
            canvas.drawRect(0f, start, w, h, paint)
            canvas.restoreToCount(save)
            drawGlass(canvas, src)
            return
        }
        val save = canvas.saveLayer(0f, 0f, w, h, null)
        super.dispatchDraw(canvas)
        canvas.drawRect(0f, start, w, h, paint)
        canvas.restoreToCount(save)
    }
    private var srcNode: android.graphics.RenderNode? = null

    private fun drawGlass(canvas: android.graphics.Canvas, src: android.graphics.RenderNode) {
        if (android.os.Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated) return
        val pills = glass.filter { it.first.visibility == View.VISIBLE && it.first.width > 0 && it.first.isAttachedToWindow }
        if (pills.isEmpty()) return
        val cm = android.graphics.ColorMatrix().apply { setSaturation(1.5f) }
        val fx = android.graphics.RenderEffect.createChainEffect(
            android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(cm)),
            android.graphics.RenderEffect.createBlurEffect(26f, 26f, android.graphics.Shader.TileMode.CLAMP))
        getLocationInWindow(myLoc)
        for ((v, r) in pills) {
            v.getLocationInWindow(loc)
            val l = loc[0] - myLoc[0]; val t = loc[1] - myLoc[1]
            // só a região da pílula (com margem para o desfoque) é gravada: barato o bastante para rolar a 60 fps
            val m = 40
            val rn = nodes.getOrPut(v) { android.graphics.RenderNode("vidro") }
            rn.setPosition(l - m, t - m, l + v.width + m, t + v.height + m)
            val rc = rn.beginRecording()
            try { rc.translate(-(l - m).toFloat(), -(t - m).toFloat()); rc.drawRenderNode(src) } finally { rn.endRecording() }
            rn.setRenderEffect(fx)
            path.reset(); path.addRoundRect(l.toFloat(), t.toFloat(), (l + v.width).toFloat(), (t + v.height).toFloat(), r, r, android.graphics.Path.Direction.CW)
            canvas.save(); canvas.clipPath(path); canvas.drawRenderNode(rn); canvas.restore()
        }
    }
}
