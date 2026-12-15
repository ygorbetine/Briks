package app.briks.mobile.overlay

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Surface
import app.briks.mobile.ui.UiHost
import java.lang.ref.WeakReference

/** Preferências do overlay (Configurações > Overlay) e posições lembradas, como o desktop faz com as miniaturas. */
class OverlayPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("briks_overlay", Context.MODE_PRIVATE)
    var enabled get() = sp.getBoolean("enabled", false); set(v) { sp.edit().putBoolean("enabled", v).apply() }
    /** Opacidade das janelas, 30–100 %. */
    var alphaPct get() = sp.getInt("alpha", 90); set(v) { sp.edit().putInt("alpha", v.coerceIn(30, 100)).apply() }
    /** Largura da transmissão em % da largura da tela, 25–90. */
    var sizePct get() = sp.getInt("size", 50); set(v) { sp.edit().putInt("size", v.coerceIn(25, 90)).apply() }
    /** Usuário pediu para ativar e foi mandado conceder a permissão; ao voltar ao app, liga sozinho. */
    var pendingEnable get() = sp.getBoolean("pending", false); set(v) { sp.edit().putBoolean("pending", v).apply() }
    var passthrough get() = sp.getBoolean("passthrough", false); set(v) { sp.edit().putBoolean("passthrough", v).apply() }
    var showControls get() = sp.getBoolean("controls", true); set(v) { sp.edit().putBoolean("controls", v).apply() }
    var collapsed get() = sp.getBoolean("collapsed", true); set(v) { sp.edit().putBoolean("collapsed", v).apply() }
    /** -1 = ainda sem posição (usa a padrão). */
    fun pos(key: String): Pair<Int, Int> = sp.getInt("${key}_x", -1) to sp.getInt("${key}_y", -1)
    fun setPos(key: String, x: Int, y: Int) { sp.edit().putInt("${key}_x", x).putInt("${key}_y", y).apply() }
    fun clearPositions() { sp.edit().remove("stream_x").remove("stream_y").remove("ctl_x").remove("ctl_y").apply() }
}

/**
 * Fonte de vídeo da transmissão a ser exibida no overlay. A Surface é entregue pelo overlay e pode ser trocada à vontade:
 * quem decodifica (P2P ou SFU) só precisa desenhar no Surface recebido e parar em [detach].
 */
interface StreamSource {
    val title: String
    /** Proporção largura/altura do vídeo (usada para dimensionar a janela). */
    val aspect: Float
    fun attach(surface: Surface, width: Int, height: Int)
    fun detach()
}

/** Ponte entre a MainActivity (estado da chamada) e o serviço do overlay. A Activity só precisa registrar-se e avisar visibilidade. */
object OverlayHub {
    private var hostRef: WeakReference<UiHost>? = null
    val host: UiHost? get() = hostRef?.get()
    @Volatile var appVisible = false
    @Volatile var inPip = false
    /** Transmissão atual a mostrar por cima de outros apps (null = nada sendo assistido). */
    @Volatile var stream: StreamSource? = null
    @Volatile var streamClosedByUser = false
    private val h = Handler(Looper.getMainLooper())
    private var loop: Runnable? = null

    /** A sessão de transmissão chama isto ao começar a assistir (P2P ou SFU) e showStream(null) ao terminar. */
    fun showStream(src: StreamSource?) { streamClosedByUser = false; stream = src }

    fun canDraw(ctx: Context) = Settings.canDrawOverlays(ctx)

    /** Overlay ligado e permitido: é ele (e não o PiP) que cuida da chamada ao sair do app. */
    fun active(ctx: Context) = OverlayPrefs(ctx).enabled && canDraw(ctx) && host?.inRoom == true

    /** Ao voltar da tela de permissão: se foi concedida, ativa o que o usuário tinha pedido. Devolve true se mudou algo. */
    fun onReturn(ctx: Context): Boolean {
        val p = OverlayPrefs(ctx)
        if (!p.pendingEnable) return false
        p.pendingEnable = false
        if (canDraw(ctx)) { p.enabled = true; return true }
        return false
    }

    fun register(h: UiHost) {
        hostRef = WeakReference(h)
        if (loop == null) {
            val r = object : Runnable { override fun run() { host?.let { sync(it.activity) }; this@OverlayHub.h.postDelayed(this, 1000) } }
            loop = r; this.h.postDelayed(r, 1000)
        }
    }
    fun unregister(h: UiHost) { if (host === h) { hostRef = null; loop?.let { this.h.removeCallbacks(it) }; loop = null } }

    /** Liga o serviço quando há motivo (sala ativa ou transmissão); o próprio serviço se desliga quando o motivo some. */
    fun sync(ctx: Context) {
        val want = OverlayPrefs(ctx).enabled && canDraw(ctx) && (host?.inRoom == true || stream != null)
        if (want && !OverlayService.running) try {
            val i = Intent(ctx, OverlayService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        } catch (_: Exception) { /* app em segundo plano: tenta de novo quando voltar */ }
    }

    fun stop(ctx: Context) { ctx.stopService(Intent(ctx, OverlayService::class.java)) }

    /** Abre a tela de permissão "Exibir sobre outros apps" do Android, já na linha do Briks. */
    fun openPermissionScreen(ctx: Context) {
        val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))
        ctx.startActivity(i)
    }
}
