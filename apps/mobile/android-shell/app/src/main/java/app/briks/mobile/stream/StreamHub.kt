package app.briks.mobile.stream

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.briks.mobile.Core
import org.json.JSONObject

/** Transmissão que alguém faz na sala (evento "share.remote" do core). */
class RemoteShare(val peer: String, val slot: Int) {
    var label = ""; var w = 0; var h = 0; var audio = false
    var watching = false; var path = ""
    var stalled = false; var fps = 0; var kbps = 0
    var volume = 1.0f
    /** chave do core para este emissor/slot ("peer" ou "peer#2") */
    val key get() = if (slot == 1) "$peer#2" else peer
}

/**
 * Estado da transmissão de tela na sala, igual ao desktop: a chamada abre em modo [MODE_CALL] (sem exibir transmissões) e só no modo
 * [MODE_STREAM] dá para assistir. Vale para P2P e SFU: os eventos e comandos são os mesmos nos dois modos de rede.
 */
object StreamHub {
    const val MODE_CALL = "call"; const val MODE_STREAM = "stream"
    private val main = Handler(Looper.getMainLooper())
    val remotes = LinkedHashMap<String, RemoteShare>()
    @Volatile var mode = MODE_CALL; private set
    @Volatile var inRoom = false; private set
    // minha transmissão
    @Volatile var sharing = false; @Volatile var sharingPending = false
    var localW = 0; var localH = 0; var localFps = 0; var localKbps = 0; var localError = ""
    @Volatile var sharingSince = 0L; @Volatile var sharingAudio = false
    private val listeners = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    /** uma assinatura por tag ("painel", "tela"): trocar a tag substitui, null remove */
    fun listen(tag: String, f: (() -> Unit)?) { if (f == null) listeners.remove(tag) else listeners[tag] = f }
    /** nome amigável de um peer (a tela da chamada preenche) */
    @Volatile var nameOf: (String) -> String = { it }
    @Volatile var onWatchFailed: (RemoteShare, String) -> Unit = { _, _ -> }

    private fun changed() { main.post { listeners.values.forEach { it() } } }

    fun onRoom(joined: Boolean) {
        inRoom = joined
        // sair da sala ou entrar numa nova sempre começa SEM transmitir: derruba serviço/projeção/encoder, zera a UI e manda o core parar
        if (sharing || sharingPending || ScreenShareService.running || !joined) {
            sharing = false; sharingPending = false; localError = ""
            try { ScreenShareService.stop(appCtx) } catch (_: Exception) {}
        }
        Core.send("share.stop")
        if (!joined) { stopAllWatching(); remotes.clear(); mode = MODE_CALL }
        else mode = MODE_CALL   // a chamada sempre abre sem exibir transmissões
        changed()
    }

    fun setMode(m: String) {
        if (m == mode) return
        mode = m
        if (m == MODE_CALL) stopAllWatching()
        changed()
    }

    fun watching(): RemoteShare? = remotes.values.firstOrNull { it.watching }

    fun watch(r: RemoteShare) {
        if (mode != MODE_STREAM) return   // assistir exige o modo Transmissão
        watching()?.let { if (it !== r) unwatch(it) }
        r.watching = true; r.stalled = false
        StreamPlayer.resetFallback()
        StreamPlayer.binPath = ""
        StreamPlayer.begin(r.key)
        Core.send("share.watch", JSONObject().put("peer", r.peer).put("slot", r.slot).put("on", true))
        Core.send("share.volume", JSONObject().put("peer", r.peer).put("volume", r.volume.toDouble()))
        changed()
    }

    fun unwatch(r: RemoteShare) {
        if (!r.watching) return
        r.watching = false
        Core.send("share.watch", JSONObject().put("peer", r.peer).put("slot", r.slot).put("on", false))
        StreamPlayer.end()
        changed()
    }

    private fun stopAllWatching() { remotes.values.filter { it.watching }.forEach { unwatch(it) } }

    /** Volume só da transmissão (a voz da chamada tem o seu). 0..2 (200%). */
    fun setVolume(r: RemoteShare, v: Float) { r.volume = v.coerceIn(0f, 2f); Core.send("share.volume", JSONObject().put("peer", r.peer).put("volume", r.volume.toDouble())) }

    /** Recomeça só o decodificador (o MediaCodec falhou: o core passa ao software). */
    fun restartWatch(r: RemoteShare) {
        Core.send("share.watch", JSONObject().put("peer", r.peer).put("slot", r.slot).put("on", false))
        Core.send("share.watch", JSONObject().put("peer", r.peer).put("slot", r.slot).put("on", true))
    }

    init {
        StreamPlayer.onFailed = { why -> main.post { watching()?.let { restartWatch(it); onWatchFailed(it, why) } } }
    }

    /** Eventos do core (chamado da thread do IPC). */
    fun onEvent(e: JSONObject) {
        when (e.optString("ev")) {
            "share.remote" -> {
                val peer = e.optString("peer_id"); val slot = e.optInt("slot", 0)
                if (peer.isEmpty()) return
                val k = if (slot == 1) "$peer#2" else peer
                when (e.optString("state")) {
                    "on" -> main.post { val r = remotes.getOrPut(k) { RemoteShare(peer, slot) }
                        r.label = e.optString("label"); r.w = e.optInt("w"); r.h = e.optInt("h"); r.audio = e.optBoolean("audio"); r.stalled = false; changed() }
                    "off" -> main.post { remotes.remove(k)?.let { if (it.watching) { it.watching = false; StreamPlayer.end() } }; changed() }
                    "watch" -> main.post { remotes[k]?.let { it.path = e.optString("path"); if (it.watching) StreamPlayer.binPath = it.path } }
                    "stalled" -> main.post { remotes[k]?.let { it.stalled = true; changed() } }
                    "resumed" -> main.post { remotes[k]?.let { it.stalled = false; changed() } }
                }
            }
            "share.rxstats" -> { val peer = e.optString("peer_id"); val slot = e.optInt("slot", 0)
                main.post { remotes[if (slot == 1) "$peer#2" else peer]?.let { it.fps = e.optInt("fps"); it.kbps = e.optInt("kbps") }; watchStats?.invoke() } }
            "share.local" -> main.post {
                when (e.optString("state")) {
                    "on" -> {
                        // só vale se NÓS iniciamos (pedido pendente ou serviço de captura rodando); senão é resto de antes: manda parar
                        if (!sharing && !sharingPending && !ScreenShareService.running) { Core.send("share.stop"); return@post }
                        if (!sharing) sharingSince = android.os.SystemClock.elapsedRealtime()
                        sharing = true; sharingPending = false; localW = e.optInt("w"); localH = e.optInt("h"); localFps = e.optInt("fps"); localKbps = e.optInt("kbps"); localError = ""
                    }
                    "off" -> { val was = sharing || sharingPending; sharing = false; sharingPending = false; localError = e.optString("reason")
                        if (was) ScreenShareService.stop(appCtx) }
                }
                changed() }
            "share.stats" -> if (e.optBoolean("external") && sharing) { localFps = e.optDouble("fps").toInt(); localKbps = e.optInt("kbps"); main.post { watchStats?.invoke() } }
        }
    }
    /** Parar de verdade: encerra o serviço de captura, manda o core parar (mesmo sem serviço) e volta ao estado inicial. */
    fun stopSharing() {
        sharing = false; sharingPending = false; localError = ""
        try { ScreenShareService.stop(appCtx) } catch (_: Exception) {}
        Core.send("share.stop")
        changed()
    }
    /** aviso ao usuário (erro/cancelamento); a tela da chamada mostra */
    fun report(msg: String) { main.post { sharingPending = false; localError = msg; changed(); try { android.widget.Toast.makeText(appCtx, msg, android.widget.Toast.LENGTH_LONG).show() } catch (_: Exception) {} } }
    @Volatile var watchStats: (() -> Unit)? = null
    lateinit var appCtx: Context
    /** aparelho econômico? (tolera a biblioteca nativa ausente: testes de render no PC) */
    val lowEnd: Boolean get() = try { Core.lowEnd } catch (_: Throwable) { false }
}
