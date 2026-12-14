package app.briks.mobile.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.briks.mobile.R
import app.briks.mobile.stream.*

/**
 * Painel de transmissão dentro da sala (acima dos participantes). Segue o desktop:
 *  - modo Chamada (padrão ao entrar): NADA de transmissão é exibida; só o aviso "N ao vivo" e o botão de compartilhar;
 *  - modo Transmissão: lista as transmissões da sala (olhinho/Assistir por transmissão) e mostra a sua, com Parar.
 * Vale igual para P2P e SFU (os eventos do core são os mesmos).
 */
class StreamPanel(private val host: UiHost) {
    private val c = host.activity
    val view = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val prefs = c.getSharedPreferences("briks_ui", android.content.Context.MODE_PRIVATE)
    private var quality: String get() = prefs.getString("share_q", "auto") ?: "auto"; set(v) { prefs.edit().putString("share_q", v).apply() }
    private var sysAudio: Boolean get() = prefs.getBoolean("share_audio", true); set(v) { prefs.edit().putBoolean("share_audio", v).apply() }

    init {
        StreamHub.appCtx = c.applicationContext
        StreamHub.nameOf = { id -> host.peers.firstOrNull { it.id == id }?.name?.ifEmpty { null } ?: host.peers.firstOrNull { it.id == id }?.fp?.take(6)?.ifEmpty { null } ?: "Participante" }
        StreamHub.listen("painel") { refresh() }
        refresh()
    }

    fun refresh() {
        view.removeAllViews()
        if (!host.inRoom) { view.visibility = View.GONE; return }
        view.visibility = View.VISIBLE
        val card = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); background = c.glass(20f) }
        val modes = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        modes.addView(c.chip("Chamada", StreamHub.mode == StreamHub.MODE_CALL) { StreamHub.setMode(StreamHub.MODE_CALL) }, LinearLayout.LayoutParams(0, -2, 1f))
        val live = StreamHub.remotes.size
        modes.addView(c.chip(if (live > 0) "Transmissão ($live)" else "Transmissão", StreamHub.mode == StreamHub.MODE_STREAM) { StreamHub.setMode(StreamHub.MODE_STREAM) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(8) })
        card.addView(modes, LinearLayout.LayoutParams(-1, -2)); card.addView(c.space(10))
        if (StreamHub.mode == StreamHub.MODE_CALL) {
            card.addView(c.label(if (live > 0) "$live ${if (live == 1) "transmissão ao vivo" else "transmissões ao vivo"} na sala. Entre no modo Transmissão para assistir." else "Nenhuma transmissão na sala.", 13f, Brand.DIM).apply { setLineSpacing(0f, 1.1f) })
        } else {
            if (live == 0) card.addView(c.label("Ninguém está transmitindo agora.", 13f, Brand.DIM))
            StreamHub.remotes.values.forEach { r -> card.addView(remoteRow(r)); card.addView(c.space(6)) }
        }
        card.addView(c.space(10)); card.addView(mine())
        view.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(12) })
    }

    private fun remoteRow(r: RemoteShare): View {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(10), c.dp(8), c.dp(10), c.dp(8)); background = c.rounded(Brand.FIELD, 14f, Brand.FIELD_STROKE) }
        val txt = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(c.label(StreamHub.nameOf(r.peer) + if (r.slot == 1) " (2ª tela)" else "", 15f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val det = listOfNotNull(r.label.ifEmpty { null }, if (r.w > 0) "${r.w}x${r.h}" else null, if (r.audio) "com áudio" else null, if (r.stalled) "reconectando…" else null).joinToString(" · ")
        if (det.isNotEmpty()) txt.addView(c.label(det, 12f, Brand.DIM))
        row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        if (r.watching) {
            row.addView(c.glassButton("Abrir") { WatchActivity.open(c, r) }, LinearLayout.LayoutParams(-2, c.dp(40)))
            row.addView(c.glassButton("Parar", Brand.DANGER) { StreamHub.unwatch(r) }, LinearLayout.LayoutParams(-2, c.dp(40)).apply { marginStart = c.dp(6) })
        } else row.addView(c.primaryButton("Assistir", iconRes = R.drawable.ic_headset) { StreamHub.watch(r); WatchActivity.open(c, r) }, LinearLayout.LayoutParams(-2, c.dp(40)))
        return row
    }

    private fun mine(): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        if (StreamHub.sharing || StreamHub.sharingPending) {
            box.addView(c.label(if (StreamHub.sharing) "Você está transmitindo sua tela · ${StreamHub.localW}x${StreamHub.localH} · ${StreamHub.localFps} fps · ${StreamHub.localKbps} kbps" else "Iniciando a transmissão…", 13f, Brand.ONLINE, medium = true))
            box.addView(c.space(8)); box.addView(c.primaryButton("Parar transmissão", color = intArrayOf(Brand.DANGER, Brand.DANGER)) { StreamHub.sharingPending = false; app.briks.mobile.stream.ScreenShareService.stop(c) }, LinearLayout.LayoutParams(-1, c.dp(46)))
        } else {
            val q = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            fun add(label: String, v: String) = q.addView(c.chip(label, quality == v) { quality = v; refresh() }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (v != "auto") marginStart = c.dp(6) })
            add("Auto", "auto"); add("720p", "720"); add("480p", "480")
            box.addView(c.label("Qualidade da sua transmissão" + if (app.briks.mobile.Core.lowEnd) " (aparelho econômico: até 480p)" else "", 12f, Brand.DIM)); box.addView(c.space(6)); box.addView(q, LinearLayout.LayoutParams(-1, -2))
            if (android.os.Build.VERSION.SDK_INT >= 29) { box.addView(c.space(8)); box.addView(c.chip(if (sysAudio) "Áudio do sistema: ligado" else "Áudio do sistema: desligado", sysAudio) { sysAudio = !sysAudio; refresh() }, LinearLayout.LayoutParams(-1, -2)) }
            box.addView(c.space(10))
            box.addView(c.primaryButton("Compartilhar minha tela") { StreamHub.sharingPending = true; StreamHub.localError = ""; refresh(); ShareRequestActivity.launch(c, quality, sysAudio && android.os.Build.VERSION.SDK_INT >= 29) }, LinearLayout.LayoutParams(-1, c.dp(48)))
            if (StreamHub.localError.isNotEmpty()) { box.addView(c.space(6)); box.addView(c.label(StreamHub.localError, 12f, Brand.WARN)) }
        }
        return box
    }
}
