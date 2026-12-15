package app.briks.mobile.ui

import android.app.Activity
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import app.briks.mobile.Core
import org.json.JSONObject

/**
 * Controles de voz do celular (os mesmos do desktop): ganho do microfone, volume geral, supressão de ruído, eco, volume e silêncio por pessoa
 * e saída de áudio. Tudo vai ao core pelos comandos do IPC (audio.cfg, peer.volume, peer.mute) e fica guardado nas preferências.
 */
object VoiceCtl {
    private lateinit var prefs: android.content.SharedPreferences
    private val applied = HashSet<String>()      // "participante|volume|mudo" já enviados nesta sala
    fun init(c: Context) { if (!::prefs.isInitialized) prefs = c.applicationContext.getSharedPreferences("briks_voice", Context.MODE_PRIVATE) }

    var inPct: Int get() = prefs.getInt("in", 100); set(v) { prefs.edit().putInt("in", v.coerceIn(0, 200)).apply(); pushCfg() }
    var outPct: Int get() = prefs.getInt("out", 100); set(v) { prefs.edit().putInt("out", v.coerceIn(0, 200)).apply(); pushCfg() }
    var noise: Int get() = prefs.getInt("noise", 0).let { if (VoiceLogic.noiseValid(it)) it else 0 }; set(v) { if (VoiceLogic.noiseValid(v)) { prefs.edit().putInt("noise", v).apply(); pushCfg() } }
    var echo: Boolean get() = prefs.getBoolean("echo", true); set(v) { prefs.edit().putBoolean("echo", v).apply(); pushCfg() }
    /** "auto" (o Android decide), "speaker", "earpiece", "wired", "bluetooth". */
    var route: String get() = prefs.getString("route", "auto") ?: "auto"; set(v) { prefs.edit().putString("route", v).apply() }

    /** audio.cfg completo: o core guarda o último e o aplica quando o áudio da sala nasce, então vale enviar também fora da sala. */
    fun pushCfg() {
        Core.send("audio.cfg", JSONObject().put("in_gain", VoiceLogic.gain(inPct)).put("out_gain", VoiceLogic.gain(outPct)).put("noise", noise).put("echo", echo).put("mic", "").put("out", ""))
    }

    fun volume(key: String): Int = prefs.getInt("pv_$key", 100)
    fun muted(key: String): Boolean = prefs.getBoolean("pm_$key", false)
    fun setVolume(key: String, pct: Int) { prefs.edit().putInt("pv_$key", pct.coerceIn(0, 200)).apply(); Core.send("peer.volume", JSONObject().put("peer", key).put("volume", VoiceLogic.gain(pct))) }
    fun setMuted(key: String, m: Boolean) { prefs.edit().putBoolean("pm_$key", m).apply(); Core.send("peer.mute", JSONObject().put("peer", key).put("muted", m)) }

    /** Entrou numa sala: manda o audio.cfg e esquece o que já foi reenviado (os participantes são outros). */
    fun roomEntered() { applied.clear(); pushCfg() }

    /** Reaplica o volume/silêncio lembrados de quem acabou de aparecer (o core só conhece a pessoa depois do "peer.info"). */
    fun reapply(peers: List<Peer>) {
        for (p in peers) {
            val key = VoiceLogic.peerKey(p.fp, p.id); val v = volume(key); val m = muted(key); val tag = "${p.id}|$key|$v|$m"
            if (!applied.add(tag)) continue
            if (v != 100) Core.send("peer.volume", JSONObject().put("peer", key).put("volume", VoiceLogic.gain(v)))
            if (m) Core.send("peer.mute", JSONObject().put("peer", key).put("muted", true))
        }
    }
}

/** Saída de áudio da chamada: alto-falante, fone com fio, Bluetooth, ou automático (o Android escolhe, como hoje). */
object AudioRoute {
    private fun am(c: Context) = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    class Option(val id: String, val label: String)

    private fun devices(c: Context): List<AudioDeviceInfo> = am(c).getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
    private fun find(c: Context, id: String): AudioDeviceInfo? = devices(c).firstOrNull { d ->
        when (id) {
            "speaker" -> d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            "earpiece" -> d.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            "wired" -> d.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
            "bluetooth" -> d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            else -> false
        }
    }

    /** O que este aparelho tem agora (o Bluetooth e o fone só aparecem quando conectados). */
    fun options(c: Context): List<Option> {
        val l = arrayListOf(Option("auto", "Automático"))
        if (find(c, "speaker") != null) l.add(Option("speaker", "Alto-falante"))
        if (find(c, "earpiece") != null) l.add(Option("earpiece", "Fone de ouvido do celular"))
        if (find(c, "wired") != null) l.add(Option("wired", "Fone com fio"))
        if (find(c, "bluetooth") != null) l.add(Option("bluetooth", "Bluetooth"))
        return l
    }

    /** Aplica a escolha. Em "auto" devolve o controle ao sistema; nas outras, usa o modo de comunicação (necessário para o roteamento de voz). */
    fun apply(c: Context, id: String, inRoom: Boolean): Boolean {
        val a = am(c)
        if (id == "auto" || !inRoom) { release(c); return true }
        a.mode = AudioManager.MODE_IN_COMMUNICATION
        val d = find(c, id) ?: return false
        return if (Build.VERSION.SDK_INT >= 31) a.setCommunicationDevice(d)
        else { if (id == "bluetooth") { @Suppress("DEPRECATION") a.startBluetoothSco(); @Suppress("DEPRECATION") a.isBluetoothScoOn = true; true } else { @Suppress("DEPRECATION") run { a.isBluetoothScoOn = false; a.isSpeakerphoneOn = id == "speaker" }; true } }
    }

    fun release(c: Context) {
        val a = am(c)
        try {
            if (Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice() else { @Suppress("DEPRECATION") a.isSpeakerphoneOn = false; @Suppress("DEPRECATION") a.stopBluetoothSco() }
            if (a.mode == AudioManager.MODE_IN_COMMUNICATION) a.mode = AudioManager.MODE_NORMAL
        } catch (_: Throwable) {}
    }
}

/** Folha "Áudio e voz": o equivalente mobile de Configurações > Voz do desktop. */
object AudioSettings {
    fun show(a: Activity, host: UiHost) {
        VoiceCtl.init(a)
        val col = android.widget.LinearLayout(a)
        build(a, host, col); Sheets.show(a, "Áudio e voz", col, full = true)
    }

    internal fun build(a: Activity, host: UiHost, col: android.widget.LinearLayout) {
        col.removeAllViews(); col.orientation = android.widget.LinearLayout.VERTICAL
        fun slider(title: String, get: () -> Int, set: (Int) -> Unit) {
            val lab = a.label("$title: ${get()}%", 14f, Brand.INK, medium = true)
            val sb = android.widget.SeekBar(a).apply { max = 200; progress = get(); progressTintList = android.content.res.ColorStateList.valueOf(Brand.LINK); thumbTintList = android.content.res.ColorStateList.valueOf(Brand.LINK)
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, user: Boolean) { lab.text = "$title: $p%"; if (user) set(p) }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
                }) }
            col.addView(lab); col.addView(sb, android.widget.LinearLayout.LayoutParams(-1, a.dp(40)))
        }
        slider("Ganho do microfone", { VoiceCtl.inPct }) { VoiceCtl.inPct = it }
        col.addView(a.space(8))
        slider("Volume geral da chamada", { VoiceCtl.outPct }) { VoiceCtl.outPct = it }
        col.addView(a.sectionTitle("Supressão de ruído"))
        val nz = android.widget.LinearLayout(a)
        VoiceLogic.noiseNames.forEachIndexed { i, n -> nz.addView(a.chip(n, VoiceCtl.noise == i) { VoiceCtl.noise = i; build(a, host, col) }, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = a.dp(6) }) }
        col.addView(nz)
        col.addView(a.label(when (VoiceCtl.noise) { 2 -> "Alta qualidade (RNNoise, rede neural): tira ventilador, teclado e ruído de fundo mantendo a voz. Usa um pouco mais de bateria."; 1 -> "Sem filtro: a voz sai como o microfone captou."; else -> "Leve (filtro): corta ronco grave e abaixa chiado constante." }, 12f, Brand.DIM).apply { setPadding(0, a.dp(8), 0, 0) })
        col.addView(a.sectionTitle("Eco"))
        col.addView(a.chip(if (VoiceCtl.echo) "Cancelamento de eco ligado" else "Cancelamento de eco desligado", VoiceCtl.echo) { VoiceCtl.echo = !VoiceCtl.echo; build(a, host, col) })
        col.addView(a.sectionTitle("Saída de áudio"))
        val opts = AudioRoute.options(a)
        for (o in opts) col.addView(a.chip(o.label, VoiceCtl.route == o.id) { VoiceCtl.route = o.id; if (!AudioRoute.apply(a, o.id, host.inRoom)) host.toast("Esse dispositivo não está disponível agora."); build(a, host, col) }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(6) })
        col.addView(a.label(if (host.inRoom) "Vale já para a chamada em andamento." else "Vale quando você entrar na próxima chamada.", 12f, Brand.DIM))
    }
}

/** Folha de uma pessoa da sala: volume dela só para você (0–200%) e silenciar só para você. */
object PersonSheet {
    fun show(a: Activity, host: UiHost, p: Peer, onChange: () -> Unit) { Sheets.show(a, "Controles de voz", content(a, host, p, onChange)) }

    internal fun content(a: Activity, host: UiHost, p: Peer, onChange: () -> Unit): android.view.View {
        VoiceCtl.init(a)
        val key = VoiceLogic.peerKey(p.fp, p.id)
        val friend = host.friends.firstOrNull { p.fp.isNotEmpty() && it.fp == p.fp }
        val name = p.name.ifEmpty { friend?.name ?: "Participante" }
        val col = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val head = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(a.avatar(52, name, friend?.avatarUrl ?: ""), android.widget.LinearLayout.LayoutParams(a.dp(52), a.dp(52)))
        val tc = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(a.dp(12), 0, 0, 0) }
        tc.addView(a.label(name, 17f, Brand.INK, medium = true))
        friend?.nick?.takeIf { it.isNotEmpty() }?.let { tc.addView(a.label("@${it.removePrefix("@")}", 14f, Brand.LINK)) }
        head.addView(tc, android.widget.LinearLayout.LayoutParams(0, -2, 1f)); col.addView(head); col.addView(a.space(16))
        val lab = a.label("Volume: ${VoiceCtl.volume(key)}%", 14f, Brand.INK, medium = true)
        val sb = android.widget.SeekBar(a).apply { max = 200; progress = VoiceCtl.volume(key); progressTintList = android.content.res.ColorStateList.valueOf(Brand.LINK); thumbTintList = android.content.res.ColorStateList.valueOf(Brand.LINK)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: android.widget.SeekBar?, v: Int, user: Boolean) { lab.text = "Volume: $v%"; if (user) VoiceCtl.setVolume(key, v) }
                override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(s: android.widget.SeekBar?) { onChange() }
            }) }
        col.addView(lab); col.addView(sb, android.widget.LinearLayout.LayoutParams(-1, a.dp(40)))
        col.addView(a.label("Só você ouve a diferença; a pessoa não é avisada.", 12f, Brand.DIM))
        col.addView(a.space(14))
        val row = android.widget.LinearLayout(a)
        fun paint() {
            row.removeAllViews()
            row.addView(a.chip(if (VoiceCtl.muted(key)) "Silenciada para você" else "Silenciar só para mim", VoiceCtl.muted(key)) { VoiceCtl.setMuted(key, !VoiceCtl.muted(key)); paint(); onChange() }, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(a.chip("Voltar a 100%", false) { VoiceCtl.setVolume(key, 100); sb.progress = 100; onChange() }, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = a.dp(8) })
        }
        paint(); col.addView(row)
        return col
    }
}
