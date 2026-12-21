package app.briks.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import app.briks.mobile.R
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

/**
 * Grupos: lista (com "Entrar com convite"), e dentro do grupo os canais de texto (conversa em tempo real), os canais de voz (só a lista;
 * entrar na chamada do grupo ainda é pela aba Chamada) e os membros com foto e @, com convidar e sair.
 * Os dados vêm de [GroupStore]; esta tela só desenha.
 */
class GroupsScreen(private val host: UiHost) {
    private val c = host.activity
    val view = FrameLayout(c)
    /** A lista (título, busca e grupos) rola num ScrollView único, como Ajustes; o AppShell dá a folga da barra de abas. */
    val listScroll: ScrollView = BarScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false; isFillViewport = true }
    private val listPane = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private var gq = ""
    private lateinit var gsearch: SearchField
    private val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val detail = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private var openId: String? = null
    private var channelId: String? = null
    var tab = "text"   // text (canais de texto) | voice (canais de voz) | members
    /** Dentro de "Canais de texto": true = conversa do canal aberta; false = lista de canais. */
    var textOpen = false
    /** Perfil de um membro aberto (fp), por cima das abas. */
    var profileFp: String? = null
    private val hm = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
    private var draft = ""
    private var emojiOpen = false
    val isOpen get() = openId != null

    init {
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(20), c.dp(16), c.dp(20), c.dp(8)) }
        head.addView(c.label("Grupos", 24f, Brand.INK, medium = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(c.glassButton("Entrar com convite", radius = 16f) { askCode() }.apply { minHeight = c.dp(44) })
        listPane.addView(head)
        gsearch = SearchField(c, "Buscar grupos e canais") { q -> gq = q; showList() }
        listPane.addView(gsearch.view, LinearLayout.LayoutParams(-1, -2).apply { marginStart = c.dp(16); marginEnd = c.dp(16); bottomMargin = c.dp(8) })
        list.setPadding(c.dp(16), 0, c.dp(16), c.dp(8))
        listPane.addView(list, LinearLayout.LayoutParams(-1, -2))
        listScroll.addView(listPane, FrameLayout.LayoutParams(-1, -2))
        view.addView(listScroll, FrameLayout.LayoutParams(-1, -1)); view.addView(detail, FrameLayout.LayoutParams(-1, -1))
        GroupVoice.install(host)
        GroupStore.onChange = { c.runOnUiThread { refresh() } }
        GroupStore.onNotice = { m -> c.runOnUiThread { host.toast(m) } }
        IdentityAdopt.onNotice = { m -> c.runOnUiThread { host.toast(m) } }
        IdentityAdopt.onNeeded = { c.runOnUiThread { PairActivity.open(c) } }
        GroupStore.onCode = { gid, code -> c.runOnUiThread { shareCode(gid, code) } }
        GroupStore.onFriendInvite = { inv, code -> c.runOnUiThread { host.sendMessage(inv.fp, "Convite para o grupo " + (GroupStore.get(inv.groupId)?.name ?: "") + ": " + code + "\nNo Briks: Grupos > Entrar com convite e cole este código."); host.toast("Convite enviado para ${inv.name}.") } }
        refresh()
    }

    fun refresh() {
        val g = openId?.let { GroupStore.get(it) }
        if (openId != null && g == null) { openId = null; channelId = null }
        // chegou mensagem nova com a conversa já aberta: só refaz as bolhas (refazer a tela inteira fechava o teclado)
        if (g != null && tab == "chat" && msgsBox != null && builtKey == "${g.id}/$channelId/${g.members.size}/${g.name}") { fillMessages(g); return }
        if (g != null) showDetail(g) else showList()
    }

    private var msgsBox: LinearLayout? = null
    private var msgsSv: ScrollView? = null
    private var builtKey: String? = null

    private fun fillMessages(g: GroupStore.Group) {
        val box = msgsBox ?: return; val sv = msgsSv ?: return
        GroupStore.markRead(channelId!!)
        box.removeAllViews()
        val list = GroupStore.messages(channelId!!)
        if (list.isEmpty()) box.addView(c.emptyState(R.drawable.ic_chat, "Nada por aqui ainda", "Escreva a primeira mensagem. Os membros que estiverem com o Briks aberto recebem na hora."))
        var prev: GMsg? = null
        for (m in list) { box.addView(bubble(g, m, prev != null && prev.fp == m.fp && m.at - prev.at < 120_000)); prev = m }
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showList() {
        detail.visibility = View.GONE; listScroll.visibility = View.VISIBLE
        list.removeAllViews()
        val all = GroupStore.all()
        if (IdentityAdopt.wrongIdentity) list.addView(c.primaryButton("Ligar ao meu computador (QR)") { PairActivity.open(c) }.apply { minHeight = c.dp(48) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(10) })
        if (all.isEmpty()) { list.addView(c.emptyState(R.drawable.ic_groups, "Nenhum grupo ainda", "Seus grupos do Briks no computador aparecem aqui sozinhos, depois que você abrir o app no PC com a mesma conta. Ou toque em Entrar com convite.")); return }
        if (all.isNotEmpty()) {
            val shown = all.filter { matchesGroup(gq, it) }
            if (shown.isEmpty()) list.addView(c.noResults(gq) { gsearch.clear() }) else for (g in shown) list.addView(groupCard(g))
        }
    }
    fun matchesGroup(q: String, g: GroupStore.Group) = Search.matches(q, g.name, *g.channels.map { it.optString("name") }.toTypedArray())

    private fun groupCard(g: GroupStore.Group): View {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); background = c.ripple(c.glass(18f), 18f); tap { open(g) } }
        row.addView(c.avatar(48, g.name, GroupStore.imagePath(g.id)))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, c.dp(8), 0) }
        col.addView(c.label(g.name, 16f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val last = g.textChannels.flatMap { GroupStore.messages(it.optString("id")) }.maxByOrNull { it.at }
        val sub = if (last != null) "${nameOf(g, last).split(" ").first()}: ${last.text}" else "${g.members.size} membros"
        col.addView(c.label(sub, 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        val un = GroupStore.unread(g)
        if (un > 0) row.addView(badge(un), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = c.dp(8) })
        row.addView(c.icon(R.drawable.ic_chevron, Brand.DIM, 22))
        return row.also { it.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) } }
    }

    fun open(g: GroupStore.Group) { openId = g.id; channelId = g.textChannels.firstOrNull()?.optString("id"); tab = "text"; textOpen = g.textChannels.size <= 1; draft = ""; showDetail(g) }
    /** Botão Voltar: fecha o grupo aberto. */
    fun back(): Boolean { if (openId == null) return false; if (profileFp != null) { profileFp = null; refresh(); return true }; openId = null; channelId = null; showList(); return true }

    // ----- membros, com foto e @ quando é um amigo
    private fun friendOf(fp: String) = host.friends.firstOrNull { it.fp == fp }
    /** O próprio usuário na lista de membros. Se a chave da sessão ainda não bate com nenhum membro
     *  (identidade recém-adotada, sessão ainda subindo), cai para o nome do perfil, para a linha
     *  "eu" não ficar sem foto e sem @. */
    private fun isMe(g: GroupStore.Group, m: JSONObject): Boolean {
        val fp = m.optString("fp")
        if (host.myFp.isNotEmpty() && fp == host.myFp) return true
        if (g.members.any { it.optString("fp") == host.myFp && host.myFp.isNotEmpty() }) return false
        val mine = host.myName.trim()
        if (mine.isEmpty() || mine == "Você" || friendOf(fp) != null) return false
        val same = g.members.filter { it.optString("name").trim().equals(mine, ignoreCase = true) && friendOf(it.optString("fp")) == null }
        return same.size == 1 && same[0].optString("fp") == fp
    }
    private fun nameOf(g: GroupStore.Group, m: GMsg): String {
        if (m.fp == host.myFp) return "Você"
        return friendOf(m.fp)?.name ?: g.members.firstOrNull { it.optString("fp") == m.fp }?.optString("name")?.ifEmpty { null } ?: m.author.ifEmpty { "Membro" }
    }

    private fun showDetail(g: GroupStore.Group) {
        listScroll.visibility = View.GONE; detail.visibility = View.VISIBLE
        detail.removeAllViews(); msgsBox = null; msgsSv = null; builtKey = null
        val bar = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(10), c.dp(16), c.dp(10)) }
        val back = CircleButton(c, 44, R.drawable.ic_back, Brand.INK).onTap { back() }; back.set(Brand.GLASS, stroke = Brand.GLASS_STROKE); back.contentDescription = "Voltar"
        bar.addView(back)
        bar.addView(c.avatar(40, g.name, GroupStore.imagePath(g.id)), LinearLayout.LayoutParams(c.dp(40), c.dp(40)).apply { marginStart = c.dp(12) })
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), 0, 0, 0) }
        col.addView(c.label(g.name, 18f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        col.addView(c.label("${g.members.size} membros", 12f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0) })
        bar.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (g.canModerate) bar.addView(c.glassButton("Convidar", radius = 16f) { inviteDialog(g) }.apply { minHeight = c.dp(44) })
        detail.addView(bar)
        val pf = profileFp
        if (pf != null) { memberProfile(g, pf); return }
        // abas Canais de texto | Canais de voz | Membros
        val tabs = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(c.dp(16), 0, c.dp(16), c.dp(8)) }
        val un = GroupStore.unread(g)
        tabs.addView(c.chip(if (un > 0) "Texto · $un" else "Texto", tab == "text") { tab = "text"; textOpen = g.textChannels.size <= 1; showDetail(g) }, LinearLayout.LayoutParams(0, -2, 1f))
        tabs.addView(c.chip("Voz", tab == "voice") { tab = "voice"; showDetail(g) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(8) })
        tabs.addView(c.chip("Membros", tab == "members") { tab = "members"; showDetail(g) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(8) })
        detail.addView(tabs)
        when (tab) { "text" -> if (textOpen || g.textChannels.size <= 1) chatPane(g) else textListPane(g); "voice" -> voicePane(g); else -> membersPane(g) }
    }

    private fun chatPane(g: GroupStore.Group) {
        val texts = g.textChannels
        if (texts.isEmpty()) { detail.addView(c.emptyState(R.drawable.ic_chat, "Sem canal de texto", "Este grupo só tem canais de voz.")); return }
        if (channelId == null || texts.none { it.optString("id") == channelId }) channelId = texts.first().optString("id")
        if (texts.size > 1) {
            val h = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(2), c.dp(16), c.dp(8)); tap { textOpen = false; showDetail(g) } }
            h.addView(c.icon(R.drawable.ic_back, Brand.DIM, 18))
            val others = texts.filter { it.optString("id") != channelId }.sumOf { GroupStore.unread(it.optString("id")) }
            h.addView(c.label("# " + texts.first { it.optString("id") == channelId }.optString("name"), 16f, Brand.INK, medium = true).apply { setPadding(c.dp(8), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            h.addView(c.label(if (others > 0) "Outros canais · $others" else "Todos os canais", 12f, Brand.DIM))
            detail.addView(h)
        }
        val msgs = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), c.dp(8), c.dp(14), c.dp(8)) }
        val sv = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        sv.addView(msgs, ViewGroup.LayoutParams(-1, -2)); detail.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        GroupStore.markRead(channelId!!)
        msgsBox = msgs; msgsSv = sv; builtKey = "${g.id}/$channelId/${g.members.size}/${g.name}"; fillMessages(g)
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(10)) }
        val input = c.textField("Mensagem em #" + texts.first { it.optString("id") == channelId }.optString("name"), android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 24f).apply { imeOptions = EditorInfo.IME_ACTION_SEND; setText(draft); setSelection(draft.length) }
        val send = CircleButton(c, 48, R.drawable.ic_send); send.contentDescription = "Enviar"
        fun go() { val t = input.text.toString().trim(); if (t.isEmpty()) return; draft = ""; GroupStore.sendText(g, channelId!!, t) }
        send.set(0, tint = Brand.ON_ACCENT); send.background = c.ripple(c.gradientFill(24f).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }, 0f, oval = true)
        send.onTap { go() }
        input.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { go(); true } else false }
        input.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable?) { draft = s?.toString() ?: "" }; override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {} })
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(send, LinearLayout.LayoutParams(c.dp(48), c.dp(48)).apply { marginStart = c.dp(8) })
        val emoji = EmojiBar(c, input, emojiOpen) { emojiOpen = it }; emoji.attach(row)
        detail.addView(row); detail.addView(emoji.panel)
    }

    private fun bubble(g: GroupStore.Group, m: GMsg, joined: Boolean): View {
        val mine = m.fp == host.myFp
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = if (mine) Gravity.END else Gravity.START }
        if (!mine && !joined) box.addView(c.label(nameOf(g, m), 12f, Brand.DIM, medium = true).apply { setPadding(c.dp(6), 0, c.dp(6), c.dp(3)) })
        val tv = TextView(c).apply {
            text = m.text; textSize = sp(16f); setTextColor(if (mine) Brand.ON_ACCENT else Brand.INK); setLineSpacing(0f, 1.1f)
            setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10)); maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtMost(c.dp(420))
            background = if (mine) android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(Brand.BLUE, Brand.VIOLET)).apply {
                cornerRadii = floatArrayOf(20f, 20f, 20f, 20f, 6f, 6f, 20f, 20f).map { it * Brand.radiusK * resources.displayMetrics.density }.toFloatArray() }
            else c.roundedCorners(Brand.GLASS_STRONG, 20f, 20f, 20f, 6f, Brand.GLASS_STROKE)
        }
        box.addView(tv, LinearLayout.LayoutParams(-2, -2))
        box.addView(c.label(hm.format(Date(m.at)), 11f, Brand.FAINT).apply { setPadding(c.dp(6), c.dp(3), c.dp(6), 0) })
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(if (joined) 3 else 10) }
        return box
    }

    private fun badge(n: Int): View = TextView(c).apply {
        text = if (n > 99) "99+" else n.toString(); textSize = sp(11f); setTextColor(Brand.ON_ACCENT); gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(c.dp(7), c.dp(2), c.dp(7), c.dp(2)); minWidth = c.dp(20)
        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(Brand.BLUE, Brand.VIOLET)).apply { cornerRadius = c.dp(10).toFloat() }
    }

    /** Aba "Canais de texto": lista dos canais # com a última mensagem e as não lidas; tocar abre a conversa do canal. */
    private fun textListPane(g: GroupStore.Group) = channelsList(g, voice = false)
    /** Aba "Canais de voz": as salas de voz com quem está nelas; tocar entra na sala pelo [GroupVoiceBridge]. */
    private fun voicePane(g: GroupStore.Group) = channelsList(g, voice = true)

    private fun channelsList(g: GroupStore.Group, voice: Boolean) {
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), 0, c.dp(16), c.dp(12)) }
        val sv = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        sv.addView(col, ViewGroup.LayoutParams(-1, -2)); detail.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        fun row(icon: String, name: String, sub: String, n: Int, active: Boolean, extra: List<View> = emptyList(), tapIt: () -> Unit): View {
            val r = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); background = c.ripple(c.glass(16f), 16f); tap { tapIt() } }
            r.addView(c.label(icon, 18f, if (active) Brand.INK else Brand.DIM, medium = true), LinearLayout.LayoutParams(c.dp(26), -2))
            val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(8), 0, c.dp(8), 0) }
            t.addView(c.label(name, 16f, Brand.INK, medium = n > 0).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (sub.isNotEmpty()) t.addView(c.label(sub, 12f, Brand.DIM).apply { setPadding(0, c.dp(2), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            r.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            if (n > 0) r.addView(badge(n))
            for (v in extra) r.addView(v)
            return r.also { it.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) } }
        }
        if (!voice) {
        col.addView(c.sectionTitle("Canais de texto · ${g.textChannels.size}"))
        if (g.textChannels.isEmpty()) col.addView(c.label("Sem canais de texto.", 14f, Brand.DIM))
        for (ch in g.textChannels) {
            val id = ch.optString("id"); val last = GroupStore.messages(id).lastOrNull()
            col.addView(row("#", ch.optString("name"), last?.let { "${nameOf(g, it).split(" ").first()}: ${it.text}" } ?: "", GroupStore.unread(id), id == channelId) { channelId = id; tab = "text"; textOpen = true; showDetail(g) })
        }
        return }
        col.addView(c.sectionTitle("Canais de voz · ${g.voiceChannels.size}"))
        if (g.voiceChannels.isEmpty()) col.addView(c.label("Sem canais de voz.", 14f, Brand.DIM))
        GroupVoice.watch(g)   // presença de voz do grupo (quem está em cada sala), a mesma do PC
        for (ch in g.voiceChannels) {
            val id = ch.optString("id"); val who = GroupVoiceBridge.occupants(g.id, id)
            val here = GroupVoiceBridge.currentChannel() == id
            val sub = when { here -> "Você está aqui" + if (who.isNotEmpty()) " · " + who.joinToString(", ") else ""; who.isNotEmpty() -> who.joinToString(", "); else -> "Ninguém na sala" }
            // dentro da sala: botões de mutar e de sair direto na linha
            val extra = if (!here) emptyList() else listOf(
                c.glassButton(if (host.micOn) "Mutar" else "Ativar mic", radius = 14f) { host.setMic(!host.micOn); GroupStore.onChange() }.apply { minHeight = c.dp(40) },
                c.glassButton("Sair", radius = 14f, textColor = 0xFFFF6B6B.toInt()) { GroupVoice.leaveCurrent() }.apply { minHeight = c.dp(40) })
            col.addView(row("🔊", ch.optString("name"), sub, 0, here, extra) {
                if (!GroupVoiceBridge.connected) host.toast("A voz do grupo não está disponível.") else GroupVoiceBridge.onVoiceChannelTap(g, ch)
            })
        }
    }

    /** Perfil de um membro: foto grande, nome, @, cargo, status, presença e "Mandar mensagem" (só para amigos: a DM do app é por amigo). */
    private fun memberProfile(g: GroupStore.Group, fp: String) {
        val m = g.members.firstOrNull { it.optString("fp") == fp }
        if (m == null) { profileFp = null; showDetail(g); return }
        val me = isMe(g, m); val f = if (me) null else friendOf(fp)
        val name = if (me) host.myName.ifEmpty { m.optString("name") } else f?.name ?: m.optString("name").ifEmpty { "Membro" }
        val nick = (if (me) host.myNick else f?.nick ?: "").removePrefix("@")
        val role = when { fp == g.ownerFp -> "Dono"; m.optBoolean("admin") -> "Administrador"; else -> "Membro" }
        val status = if (me) host.myStatus else f?.statusText ?: ""
        val online = me || f?.online == true
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(c.dp(20), c.dp(8), c.dp(20), c.dp(16)) }
        val sv = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        sv.addView(col, ViewGroup.LayoutParams(-1, -2)); detail.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(c.avatar(112, name, if (me) host.myAvatarUrl else f?.avatarUrl ?: "", if (online) 1 else 0), LinearLayout.LayoutParams(c.dp(112), c.dp(112)))
        col.addView(c.label(name + if (me) " (você)" else "", 22f, Brand.INK, medium = true).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(14), 0, 0) })
        if (nick.isNotEmpty()) col.addView(c.label("@$nick", 15f, Brand.LINK, medium = true).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(4), 0, 0) })
        col.addView(c.label(role, 13f, if (role == "Membro") Brand.DIM else Brand.INK, medium = true).apply {
            setPadding(c.dp(14), c.dp(6), c.dp(14), c.dp(6)); background = c.rounded(Brand.GLASS_STRONG, 14f, Brand.GLASS_STROKE)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = c.dp(12) })
        col.addView(c.label(when { me -> "Online · você"; f == null -> "Não está na sua lista de amigos"; f.online -> if (f.mobile) "Online no celular" else "Online"; else -> "Offline" }, 14f, if (online) Brand.INK else Brand.DIM).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(12), 0, 0) })
        if (status.isNotEmpty()) col.addView(c.label(status, 15f, Brand.INK).apply {
            gravity = Gravity.CENTER; setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12)); background = c.glass(16f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(16) })
        val manage = GroupStore.get(g.id)
        if (f != null) col.addView(c.primaryButton("Mandar mensagem") { host.openChat(f) }, LinearLayout.LayoutParams(-1, c.dp(52)).apply { topMargin = c.dp(22) })
        else if (!me) col.addView(c.label("Para conversar em privado, adicione essa pessoa como amigo no Briks.", 13f, Brand.DIM).apply { gravity = Gravity.CENTER; setPadding(c.dp(8), c.dp(18), c.dp(8), 0) })
        // moderação (mesmas regras do PC): só o dono muda cargos; quem tem permissão expulsa; quem não tem, não vê nada disso
        if (manage != null && (manage.canChangeRole(fp) || manage.canKick(fp))) {
            col.addView(c.sectionTitle("Gerenciar").apply { setPadding(c.dp(4), c.dp(24), 0, c.dp(4)) }, LinearLayout.LayoutParams(-1, -2))
            if (manage.canChangeRole(fp)) {
                val isAdmin = m.optBoolean("admin")
                col.addView(c.glassButton(if (isAdmin) "Tornar membro comum" else "Promover a administrador") {
                    if (!isAdmin && f?.jwk == null) host.toast("Ainda não tenho a chave dessa pessoa. Ela precisa ser sua amiga e abrir o Briks uma vez.")
                    else GroupStore.setAdmin(manage, fp, !isAdmin, f?.jwk ?: m.optJSONObject("jwk"))
                }, LinearLayout.LayoutParams(-1, c.dp(52)).apply { topMargin = c.dp(8) })
            }
            if (manage.canKick(fp)) col.addView(c.glassButton("Expulsar do grupo", textColor = 0xFFFF6B6B.toInt()) { confirmKick(manage, fp, name) }, LinearLayout.LayoutParams(-1, c.dp(52)).apply { topMargin = c.dp(8) })
        }
    }

    private fun confirmKick(g: GroupStore.Group, fp: String, name: String) {
        android.app.AlertDialog.Builder(c).setTitle("Expulsar $name?").setMessage("${name} sai de ${g.name} em todos os aparelhos. Para voltar, alguém precisa convidar de novo.")
            .setPositiveButton("Expulsar") { _, _ -> profileFp = null; GroupStore.kick(g, fp) }.setNegativeButton("Cancelar", null).show()
    }

    /** Convidar: um amigo da lista (o convite segue pela conversa direta) ou copiar o código. */
    private fun inviteDialog(g: GroupStore.Group) {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(8), c.dp(20), 0) }
        var dlg: android.app.AlertDialog? = null
        val friends = host.friends.filter { it.fp.isNotEmpty() }.sortedBy { it.name.lowercase() }
        if (friends.isEmpty()) box.addView(c.label("Você ainda não tem amigos na lista. Use o código do convite.", 14f, Brand.DIM))
        for (f in friends.take(30)) {
            val inGroup = g.member(f.fp) != null
            val r = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(6), c.dp(8), c.dp(6), c.dp(8)); background = c.ripple(c.glass(14f), 14f)
                tap { dlg?.dismiss(); GroupStore.inviteFriend(g, f.fp, f.name, f.jwk); host.toast("Preparando o convite para ${f.name}…") } }
            r.addView(c.avatar(36, f.name, f.avatarUrl))
            r.addView(c.label(f.name + if (inGroup) "  ·  já está" else "", 15f, Brand.INK).apply { setPadding(c.dp(12), 0, 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(6) })
        }
        val sv = ScrollView(c).apply { addView(box) }
        dlg = android.app.AlertDialog.Builder(c).setTitle("Convidar para ${g.name}").setView(sv)
            .setPositiveButton("Copiar código") { _, _ -> GroupStore.requestCode(g) }.setNegativeButton("Fechar", null).show()
    }

    private fun membersPane(g: GroupStore.Group) {
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), 0, c.dp(16), c.dp(12)) }
        val sv = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        sv.addView(col, ViewGroup.LayoutParams(-1, -2)); detail.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(c.sectionTitle("Membros · ${g.members.size}"))
        val sorted = g.members.sortedWith(compareBy({ it.optString("fp") != g.ownerFp }, { !it.optBoolean("admin") }, { it.optString("name").lowercase() }))
        for (m in sorted) {
            val fp = m.optString("fp"); val me = isMe(g, m); val f = friendOf(fp)
            val name = if (me) host.myName.ifEmpty { m.optString("name") } else f?.name ?: m.optString("name").ifEmpty { "Membro" }
            val nick = if (me) host.myNick else f?.nick ?: ""
            val role = when { fp == g.ownerFp -> "Dono"; m.optBoolean("admin") -> "Administrador"; else -> "" }
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10)); background = c.ripple(c.glass(18f), 18f); tap { profileFp = fp; showDetail(g) } }
            row.addView(c.avatar(44, name, if (me) host.myAvatarUrl else f?.avatarUrl ?: "", if (f?.online == true || me) 1 else 0))
            val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, c.dp(8), 0) }
            t.addView(c.label(name + if (me) " (você)" else "", 16f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val sub = listOf(if (nick.isNotEmpty()) "@" + nick.removePrefix("@") else "", role).filter { it.isNotEmpty() }.joinToString("  ·  ")
            if (sub.isNotEmpty()) t.addView(c.label(sub, 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0) })
            val st = if (me) host.myStatus else f?.statusText ?: ""
            if (st.isNotEmpty()) t.addView(c.label(st, 12f, Brand.FAINT).apply { setPadding(0, c.dp(2), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) })
        }
        col.addView(c.space(h = 12))
        col.addView(c.primaryButton("Convidar (copiar código)") { GroupStore.requestCode(g) })
        col.addView(c.space(h = 8))
        col.addView(c.glassButton("Sair do grupo", textColor = 0xFFFF6B6B.toInt()) { confirmLeave(g) }, LinearLayout.LayoutParams(-1, c.dp(52)))
    }

    private fun shareCode(gid: String, code: String) {
        if (code.isEmpty()) return
        (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Convite do Briks", code))
        host.toast("Código do convite copiado. Cole numa mensagem; só funciona para quem está na lista de membros.")
        try { c.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, code), "Enviar convite")) } catch (_: Exception) {}
    }

    private fun confirmLeave(g: GroupStore.Group) {
        android.app.AlertDialog.Builder(c).setTitle("Sair de ${g.name}?").setMessage("O grupo some deste aparelho e dos outros da sua conta. Para voltar, alguém precisa convidar você de novo.")
            .setPositiveButton("Sair") { _, _ -> openId = null; GroupStore.leave(g) }.setNegativeButton("Cancelar", null).show()
    }

    private fun askCode() {
        val et = EditText(c).apply { hint = "briks-grp1.…"; setSingleLine() }
        android.app.AlertDialog.Builder(c).setTitle("Entrar com convite").setMessage("Cole o código de convite que você recebeu.").setView(et)
            .setPositiveButton("Entrar") { _, _ -> val t = et.text.toString().trim(); if (t.isNotEmpty()) GroupStore.join(t) }.setNegativeButton("Cancelar", null).show()
    }
}
