package app.briks.mobile.ui

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.*
import app.briks.mobile.R

/**
 * Chamada em dois estados:
 *  - fora da sala: cartão "Entrar numa sala" com modo de rede (Direto/Servidor) e nome da sala;
 *  - dentro: cabeçalho com sala + selo do modo, grade de participantes (anel verde quando falando, ícones de mudo/ensurdecido)
 *    e a barra de controles — Mudo e Ensurdecer verdes quando ligados e vermelhos quando desligados, Sair em vermelho.
 */
class CallScreen(private val host: UiHost) {
    private val c = host.activity
    val view = FrameLayout(c)
    private val lobby = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val live = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val roomField = c.textField("Nome da sala")
    private val modeBox = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
    private val modeNote = c.label("", 13f, Brand.DIM)
    private val statusLine = c.label("", 13f, Brand.DIM).apply { gravity = Gravity.CENTER }
    private val roomTitle = c.label("", 20f, Brand.INK, medium = true)
    private val modeBadge = c.label("", 12f, Brand.ONLINE, medium = true)
    private val grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val micBtn = CircleButton(c, 64, R.drawable.ic_mic)
    private val deafBtn = CircleButton(c, 64, R.drawable.ic_headset)
    private val leaveBtn = CircleButton(c, 64, R.drawable.ic_call_end)
    private val audioBtn = CircleButton(c, 64, R.drawable.ic_tune, Brand.INK)
    private val tiles = HashMap<String, AvatarView>()
    private val streams = StreamPanel(host)
    private var wasInRoom: Boolean? = null
    private val top = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(20), c.dp(20), c.dp(8)) }
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val dock = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); background = c.glass(32f, strong = true) }
    private val gsv = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(96)); clipToPadding = false }

    init {
        roomField.setText("sala-teste")
        // ---- lobby
        val sv = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(20), c.dp(20), c.dp(16)) }
        col.addView(c.label("Chamada de voz", 24f, Brand.INK, medium = true))
        col.addView(c.space(4)); col.addView(c.label("Fale com os amigos numa sala. Quem souber o nome entra.", 14f, Brand.DIM).apply { setLineSpacing(0f, 1.15f) })
        col.addView(c.space(20))
        val card = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(16), c.dp(16), c.dp(16)); background = c.glass(20f) }
        card.addView(c.label("Como conectar", 14f, Brand.DIM, medium = true)); card.addView(c.space(10))
        card.addView(modeBox, LinearLayout.LayoutParams(-1, -2)); card.addView(c.space(8)); card.addView(modeNote)
        card.addView(c.space(18)); card.addView(c.label("Sala", 14f, Brand.DIM, medium = true)); card.addView(c.space(8))
        card.addView(roomField, LinearLayout.LayoutParams(-1, -2)); card.addView(c.space(16))
        card.addView(c.primaryButton("Entrar na sala", iconRes = R.drawable.ic_headset) { join() }, LinearLayout.LayoutParams(-1, c.dp(56)))
        col.addView(card, LinearLayout.LayoutParams(-1, -2))
        col.addView(c.space(14)); col.addView(statusLine, LinearLayout.LayoutParams(-1, -2))
        sv.addView(col, android.view.ViewGroup.LayoutParams(-1, -2))
        lobby.addView(sv, LinearLayout.LayoutParams(-1, -1))
        // ---- dentro da sala
        top.addView(roomTitle)
        top.addView(c.space(8))
        modeBadge.setPadding(c.dp(12), c.dp(6), c.dp(12), c.dp(6)); modeBadge.background = c.rounded(0x2257D28B, 14f, 0x6657D28B)
        top.addView(modeBadge, LinearLayout.LayoutParams(-2, -2))
        live.addView(top)
        gsv.addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(streams.view, LinearLayout.LayoutParams(-1, -2)); addView(grid, LinearLayout.LayoutParams(-1, -2)) }, android.view.ViewGroup.LayoutParams(-1, -2))
        live.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        VoiceCtl.init(c); VoiceCtl.pushCfg()
        audioBtn.set(Brand.GLASS, stroke = Brand.GLASS_STROKE); audioBtn.contentDescription = "Áudio e voz"; audioBtn.onTap { AudioSettings.show(c, host) }
        micBtn.contentDescription = "Microfone"; deafBtn.contentDescription = "Ensurdecer"; leaveBtn.contentDescription = "Sair da sala"
        micBtn.onTap { host.setMic(!host.micOn); refreshControls() }
        deafBtn.onTap { host.setDeaf(!host.deaf); refreshControls() }
        leaveBtn.onTap { host.leaveRoom(); refresh() }
        for (b in listOf(micBtn, deafBtn, audioBtn, leaveBtn)) dock.addView(b, LinearLayout.LayoutParams(c.dp(64), c.dp(64)).apply { margin(c, 12, 12) })
        setLandscape(false)
        view.addView(lobby, FrameLayout.LayoutParams(-1, -1)); view.addView(live, FrameLayout.LayoutParams(-1, -1))
        refresh()
    }

    private fun LinearLayout.LayoutParams.margin(c: android.content.Context, h: Int, v: Int) { marginStart = c.dp(h); marginEnd = c.dp(h); topMargin = c.dp(v); bottomMargin = c.dp(v) }

    /** Paisagem: título e selo na mesma linha, grade à esquerda e controles em coluna à direita. */
    fun setLandscape(l: Boolean) {
        top.setPadding(c.dp(20), c.dp(if (l) 8 else 20), c.dp(20), c.dp(if (l) 0 else 8))
        body.removeAllViews(); dock.removeAllViews()
        body.orientation = if (l) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        dock.orientation = if (l) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        // retrato: o tamanho acompanha a largura da tela (em 320dp quatro botões de 58dp saíam cortados)
        val sz = if (l) 58 else minOf(58, (c.resources.configuration.screenWidthDp - 72) / 4 - 12)
        for (b in listOf(micBtn, deafBtn, audioBtn, leaveBtn)) dock.addView(b, LinearLayout.LayoutParams(c.dp(sz), c.dp(sz)).apply { if (l) margin(c, 0, 6) else margin(c, 6, 0) })
        if (l) {
            body.addView(gsv, LinearLayout.LayoutParams(0, -1, 1f))
            body.addView(dock, LinearLayout.LayoutParams(-2, -2, 0f).apply { gravity = Gravity.CENTER_VERTICAL; marginEnd = c.dp(14); marginStart = c.dp(4) })
        } else {
            body.addView(gsv, LinearLayout.LayoutParams(-1, 0, 1f))
            body.addView(dock, LinearLayout.LayoutParams(-1, -2).apply { marginStart = c.dp(14); marginEnd = c.dp(14); bottomMargin = c.dp(8) })
        }
        if (host.inRoom) refreshPeers()
    }

    private fun join() {
        val r = roomField.text.toString().trim()
        if (r.isEmpty()) { statusLine.text = "Digite o nome da sala para entrar."; statusLine.setTextColor(Brand.WARN); return }
        host.joinRoom(r); refresh()
    }

    private fun modeChips() {
        modeBox.removeAllViews()
        fun add(label: String, m: String) {
            val ch = c.chip(label, host.netMode == m) { if (!host.inRoom) { host.setNetMode(m); modeChips() } }
            modeBox.addView(ch, LinearLayout.LayoutParams(0, -2, 1f).apply { if (m == "sfu") marginStart = c.dp(8) })
        }
        add("Direto (P2P)", "p2p"); add("Servidor (SFU)", "sfu")
        modeNote.text = if (host.netMode == "sfu") {
            if (host.sfuConfigured) "Pelo servidor: melhor para salas maiores e transmissões." else "Servidor não configurado neste app: a chamada volta para o modo Direto."
        } else "Direto entre os celulares e computadores: menor atraso em salas pequenas."
    }

    /** Atualiza tudo (entrou/saiu, modo, participantes). */
    fun refresh() {
        val inRoom = host.inRoom
        lobby.visibility = if (inRoom) View.GONE else View.VISIBLE
        live.visibility = if (inRoom) View.VISIBLE else View.GONE
        statusLine.text = friendlyStatus(host.status); statusLine.setTextColor(Brand.DIM)
        modeChips()
        if (inRoom) {
            roomTitle.text = host.roomLabel.ifEmpty { "Sala" }
            val m = host.activeMode
            modeBadge.text = when (m) { "sfu" -> "Conectado · Servidor"; "p2p" -> "Conectado · Direto"; else -> "Conectando…" }
            val col = if (m.isEmpty()) Brand.WARN else Brand.ONLINE
            modeBadge.setTextColor(col); modeBadge.background = c.rounded((col and 0xFFFFFF) or 0x22000000, 14f, (col and 0xFFFFFF) or 0x66000000)
            refreshPeers(); refreshControls(); streams.refresh()
        }
        if (inRoom && wasInRoom != true) { VoiceCtl.roomEntered(); if (VoiceCtl.route != "auto") AudioRoute.apply(c, VoiceCtl.route, true) }
        if (!inRoom && wasInRoom == true) AudioRoute.release(c)
        wasInRoom = inRoom
    }

    fun refreshControls() {
        val on = host.micOn; val deaf = host.deaf
        micBtn.set(if (on) Brand.ONLINE else Brand.DANGER, if (on) R.drawable.ic_mic else R.drawable.ic_mic_off)
        deafBtn.set(if (!deaf) Brand.ONLINE else Brand.DANGER, if (!deaf) R.drawable.ic_headset else R.drawable.ic_headset_off)
        leaveBtn.set(0xFF3A1C3F.toInt(), tint = Brand.DANGER, stroke = Brand.DANGER)
    }

    /** Níveis de fala mudam o tempo todo: só repinta os anéis, sem remontar a grade. */
    fun refreshLevels() {
        tiles["me"]?.speaking = host.micOn && host.myLevel > 0.06f
        for (p in host.peers) tiles[p.id]?.speaking = p.level > 0.06f
    }

    fun refreshPeers() {
        val keep = gsv.scrollY
        grid.removeAllViews(); tiles.clear()
        VoiceCtl.reapply(host.peers)
        val everyone = ArrayList<Triple<String, Peer?, Boolean>>()
        everyone.add(Triple("me", null, true)); host.peers.forEach { everyone.add(Triple(it.id, it, false)) }
        var row: LinearLayout? = null
        val perRow = if (c.resources.displayMetrics.widthPixels / c.resources.displayMetrics.density >= 520) 3 else 2
        everyone.forEachIndexed { i, (id, p, mine) ->
            if (i % perRow == 0) { row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }; grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(10) }) }
            row!!.addView(tile(id, p, mine), LinearLayout.LayoutParams(0, -2, 1f).apply { if (i % perRow != 0) marginStart = c.dp(10) })
        }
        // completa a última linha para as células não esticarem
        val rest = (perRow - everyone.size % perRow) % perRow
        repeat(rest) { row?.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = c.dp(10) }) }
        if (everyone.size == 1) grid.addView(c.label("" + (if (host.roomName.startsWith("g-")) "Você é o primeiro na sala. Os membros do grupo veem que você está aqui." else "Você está sozinho na sala. Chame um amigo: é só ele entrar com o mesmo nome.") + "", 14f, Brand.DIM).apply { gravity = Gravity.CENTER; setPadding(c.dp(24), c.dp(16), c.dp(24), 0); setLineSpacing(0f, 1.15f) })
        if (keep > 0) gsv.post { gsv.scrollTo(0, keep) }
    }

    private fun tile(id: String, p: Peer?, mine: Boolean): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(c.dp(10), c.dp(16), c.dp(10), c.dp(14)); background = c.glass(20f) }
        val name = if (mine) host.myName else p!!.name.ifEmpty { p.fp.take(6).ifEmpty { "Participante" } }
        val av = c.avatar(72, name, if (mine || (p != null && p.fp.isNotEmpty() && p.fp == host.myFp)) host.myAvatarUrl else host.friends.firstOrNull { p != null && it.fp.isNotEmpty() && it.fp == p.fp }?.avatarUrl ?: "")
        tiles[id] = av
        val hold = FrameLayout(c); hold.addView(av, FrameLayout.LayoutParams(c.dp(72), c.dp(72), Gravity.CENTER))
        box.addView(hold, LinearLayout.LayoutParams(-1, c.dp(72)))
        box.addView(c.space(10))
        box.addView(c.label(if (mine) "$name (você)" else name, 15f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER })
        val micOff = if (mine) !host.micOn else p!!.micOff; val deaf = if (mine) host.deaf else p!!.deaf
        val st = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        when {
            deaf -> { st.addView(c.icon(R.drawable.ic_headset_off, Brand.DANGER, 16)); st.addView(c.label(" Ensurdecido", 12f, Brand.DANGER)) }
            micOff -> { st.addView(c.icon(R.drawable.ic_mic_off, Brand.DANGER, 16)); st.addView(c.label(" Mudo", 12f, Brand.DANGER)) }
            else -> st.addView(c.label("Conectado", 12f, Brand.ONLINE))
        }
        box.addView(st, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(4) })
        if (p != null) {
            av.speaking = p.level > 0.06f
            val key = VoiceLogic.peerKey(p.fp, p.id); val vol = VoiceCtl.volume(key)
            if (VoiceCtl.muted(key) || vol != 100) box.addView(c.label(if (VoiceCtl.muted(key)) "Silenciada por você" else "Volume $vol%", 11f, Brand.WARN).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(2) })
            box.tap { PersonSheet.show(c, host, p) { refreshPeers() } }
            box.contentDescription = "Controles de voz de $name"
        } else box.tap { AudioSettings.show(c, host) }
        return box
    }
}
