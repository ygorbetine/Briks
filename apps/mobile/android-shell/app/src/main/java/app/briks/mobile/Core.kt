package app.briks.mobile

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.util.UUID

/** Ponte JNI para o briks-core (Rust) + cliente do IPC local (TCP 127.0.0.1, uma linha JSON por mensagem — o mesmo protocolo do desktop). */
object Core {
    /** Em testes JVM (render no PC) não existe a biblioteca nativa: as telas só precisam de send() inofensivo. */
    init { try { System.loadLibrary("briks_core") } catch (_: UnsatisfiedLinkError) { android.util.Log.w("briks", "libbriks_core ausente (teste JVM)") } }

    @JvmStatic external fun nativeInit(context: Context)
    @JvmStatic external fun nativeSetDataKey(key: ByteArray): Boolean
    @JvmStatic external fun nativeStart(dataDir: String, token: String, url: String?, key: String?): Int
    @JvmStatic external fun nativeVersion(): String
    // transmissão de tela (docs/plans/mobile-transmissao.md)
    @JvmStatic external fun nativeSetVideoTap(on: Boolean)
    @JvmStatic external fun nativePushVideo(au: ByteArray, w: Int, h: Int): Boolean
    @JvmStatic external fun nativePollIdr(): Boolean
    @JvmStatic external fun nativePushAudio(pcm: ShortArray, n: Int)
    /** Chamado pelo core (thread de decodificação) com cada unidade de vídeo recebida: 0 = H.264, 1 = VP8, 2 = VP9. */
    @JvmStatic fun onVideoAu(peer: String, codec: Int, au: ByteArray) { app.briks.mobile.stream.StreamPlayer.onAu(peer, codec, au) }

    @Volatile var lowEnd = false
    private var socket: Socket? = null
    private var out: OutputStreamWriter? = null
    @Volatile var onEvent: (JSONObject) -> Unit = {}

    /** Sobe o core (uma vez por processo) e conecta o IPC. Chamar fora da thread de UI. */
    @Synchronized
    fun start(ctx: Context): String? {
        if (socket != null) return null
        nativeInit(ctx.applicationContext)
        val dir = ctx.filesDir.absolutePath
        // supabase.json (URL + chave pública anon) vem dos assets do APK de desenvolvimento; ver docs/plans/mobile-core-android.md
        var url: String? = null; var key: String? = null
        try {
            val txt = ctx.assets.open("supabase.json").bufferedReader().readText()
            val j = JSONObject(txt.trimStart('﻿'))
            url = j.optString("url"); key = j.optString("anon_key").ifEmpty { j.optString("key") }
        } catch (_: Exception) {}
        // livekit.json (URL pública do servidor LiveKit + serviço de tokens; sem segredo) vem dos assets e vai para a pasta de dados, onde o core o lê (sfu_cfg.rs)
        try { ctx.assets.open("livekit.json").use { i -> java.io.File(dir, "livekit.json").outputStream().use { o -> i.copyTo(o) } } } catch (_: Exception) {}
        // padrão do app mobile por enquanto: P2P (o usuário troca em "Modo de rede"); só grava se ainda não houver escolha
        try { val nm = java.io.File(dir, "net-mode.json"); if (!nm.exists()) nm.writeText("{\"mode\":\"p2p\"}") } catch (_: Exception) {}
        DataKey.get(ctx)?.let { if (!nativeSetDataKey(it)) android.util.Log.e("briks", "chave de dados recusada") }
        // Modo econômico: aparelho de pouca RAM (isLowRamDevice, ou <= 3 GB / <= 4 núcleos) -> o core usa menos bitrate/CPU/threads
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val low = am.isLowRamDevice || mi.totalMem <= 3L * 1024 * 1024 * 1024 || Runtime.getRuntime().availableProcessors() <= 4
            android.system.Os.setenv("BRIKS_LOW_END", if (low) "1" else "0", true)
            lowEnd = low
        } catch (_: Throwable) {}
        // anexos recebidos: o core usa LOCALAPPDATA (inexistente no Android) e cairia em /data/local/tmp, que não é gravável
        try { val rd = java.io.File(dir, "recebidos"); rd.mkdirs(); android.system.Os.setenv("BRIKS_RECV_DIR", rd.absolutePath, true); android.system.Os.setenv("TMPDIR", ctx.cacheDir.absolutePath, true) } catch (_: Throwable) {}
        val token = UUID.randomUUID().toString()
        val port = nativeStart(dir, token, url, key)
        if (port <= 0) return "o core não iniciou"
        val s = Socket("127.0.0.1", port)
        s.tcpNoDelay = true
        socket = s
        out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
        send("hello", JSONObject().put("token", token))
        Thread({
            try {
                val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = r.readLine() ?: break
                    try { onEvent(JSONObject(line)) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
            onEvent(JSONObject().put("ev", "core.closed"))
        }, "briks-ipc").start()
        return null
    }

    // O socket nunca pode ser escrito na thread principal (NetworkOnMainThreadException, engolida em silêncio): todo envio passa por uma thread só.
    private val sender = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "briks-ipc-out") }

    fun send(cmd: String, extra: JSONObject = JSONObject()) {
        val line = try { extra.put("cmd", cmd); extra.toString() + "\n" } catch (_: Exception) { return }
        android.util.Log.i("briks", "comando ao core: $cmd")
        sender.execute {
            val w = out ?: return@execute
            try { w.write(line); w.flush() } catch (e: Exception) { android.util.Log.e("briks", "falha ao enviar $cmd", e) }
        }
    }
}
