package app.briks.mobile.overlay

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.*
import android.widget.*
import app.briks.mobile.MainActivity
import app.briks.mobile.R
import app.briks.mobile.ui.*

/**
 * Serviço em primeiro plano que desenha o overlay do Briks por cima de outros apps (SYSTEM_ALERT_WINDOW):
 *  - bolha/barra de controles da chamada (mutar, ensurdecer, sair, quem fala); recolhe numa bolha;
 *  - janela flutuante da transmissão (pinça, arrastar, transparência, atravessar toque, ampliar/fechar).
 * Só aparece com o app em segundo plano. Posições, tamanho e transparência vêm de [OverlayPrefs].
 */
class OverlayService : Service() {
    companion object { @Volatile var running = false; private const val CH = "briks_overlay"; private const val ID = 4107 }

    private lateinit var wm: WindowManager
    private lateinit var prefs: OverlayPrefs
    private val h = Handler(Looper.getMainLooper())
    private var ctl: FrameLayout? = null; private var ctlLp: WindowManager.LayoutParams? = null
    private var strm: FrameLayout? = null; private var strmLp: WindowManager.LayoutParams? = null
    private var tex: TextureView? = null; private var attached: StreamSource? = null
    private var sig = ""
    private val tick = object : Runnable { override fun run() { update(); h.postDelayed(this, 250) } }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = OverlayPrefs(this)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Chamada em segundo plano", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = if (android.os.Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        val n = b.setSmallIcon(R.drawable.ic_headset).setContentTitle("Briks").setContentText("Chamada ativa · toque para voltar").setContentIntent(open).setOngoing(true).build()
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(ID, n)
        } catch (_: Exception) { stopSelf(); return }
        h.post(tick)
    }

    override fun onStartCommand(i: Intent?, f: Int, s: Int) = START_NOT_STICKY

    override fun onDestroy() {
        running = false; h.removeCallbacks(tick); removeCtl(); removeStream(); super.onDestroy()
    }

    // ---------------------------------------------------------------- ciclo
    private fun update() {
        prefs = OverlayPrefs(this)
        val host = OverlayHub.host
        val inRoom = host?.inRoom == true; val src = OverlayHub.stream
        if (!prefs.enabled || !OverlayHub.canDraw(this) || (!inRoom && src == null)) { stopSelf(); return }
        val hidden = OverlayHub.appVisible || OverlayHub.inPip
        if (hidden || !prefs.showControls || !inRoom) removeCtl() else { ensureCtl(host!!) }
        if (hidden || src == null || OverlayHub.streamClosedByUser) removeStream() else ensureStream(src)
        applyLooks()
    }

    private fun typeOverlay() = if (android.os.Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
    private fun screenW() = resources.displayMetrics.widthPixels
    private fun screenH() = resources.displayMetrics.heightPixels

    private fun baseLp(w: Int, hh: Int, touch: Boolean) = WindowManager.LayoutParams(w, hh, typeOverlay(),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE), PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }

    private fun clampX(x: Int, w: Int) = OverlayGeometry.clamp(x, w, screenW())
    private fun clampY(y: Int, hh: Int) = OverlayGeometry.clamp(y, hh, screenH())

    /** Transparência e atravessar-toque valem para as janelas já abertas (mudam ao vivo em Configurações). */
    private fun applyLooks() {
        val a = prefs.alphaPct / 100f
        ctlLp?.let { lp -> if (lp.alpha != a) { lp.alpha = a; ctl?.let { runCatching { wm.updateViewLayout(it, lp) } } } }
        strmLp?.let { lp ->
            val eff = OverlayGeometry.effectiveAlpha(prefs.alphaPct, prefs.passthrough)  // Android 12+: acima de 0,8 o sistema bloqueia o toque que atravessa
            val nt = prefs.passthrough
            val has = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            var ch = false
            if (lp.alpha != eff) { lp.alpha = eff; ch = true }
            if (has != nt) { lp.flags = if (nt) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv(); ch = true }
            val w = OverlayGeometry.streamWidth(screenW(), prefs.sizePct, dp(120))
            if (!scaling && lp.width != w) { resizeStream(w); ch = false }
            if (ch) strm?.let { runCatching { wm.updateViewLayout(it, lp) } }
        }
    }

    // ---------------------------------------------------------------- controles
    private fun ensureCtl(host: UiHost) {
        if (ctl == null) {
            val root = FrameLayout(this)
            val lp = baseLp(-2, -2, true)
            val (sx, sy) = prefs.pos("ctl")
            lp.x = if (sx >= 0) sx else dp(12); lp.y = if (sy >= 0) sy else dp(120)
            lp.alpha = prefs.alphaPct / 100f
            ctl = root; ctlLp = lp; sig = ""
            wm.addView(root, lp)
        }
        // refaz o conteúdo quando muda quem está na sala / mic / ensurdecer / recolhido; o anel de fala só repinta
        val peers = host.peers
        val s = "${prefs.collapsed}|${host.micOn}|${host.deaf}|" + peers.joinToString(",") { it.id + it.name + it.micOff + it.deaf } + host.myName
        if (s != sig) { sig = s; buildCtl(host) }
        speakTick(host)
    }

    private var rings: Map<String, AvatarView> = emptyMap()
    private fun speakTick(host: UiHost) {
        rings["me"]?.speaking = host.micOn && host.myLevel > 0.06f
        for (p in host.peers) rings[p.id]?.speaking = p.level > 0.06f
        bubbleAv?.speaking = (host.micOn && host.myLevel > 0.06f) || host.peers.any { it.level > 0.06f }
    }
    private var bubbleAv: AvatarView? = null

    private fun buildCtl(host: UiHost) {
        val root = ctl ?: return
        root.removeAllViews()
        val lp = ctlLp!!
        val (built, dragHandle) = OverlayViews.controls(this, host, prefs.collapsed,
            onExpand = { prefs.collapsed = false; sig = "" }, onCollapse = { prefs.collapsed = true; sig = "" }, onChanged = { sig = "" })
        rings = built.rings; bubbleAv = built.bubble
        root.addView(built.view, FrameLayout.LayoutParams(-2, -2))
        if (prefs.collapsed) dragOrTap(dragHandle, "ctl", lp, root) { prefs.collapsed = false; sig = "" } else dragOnly(dragHandle, "ctl", lp, root)
        runCatching { wm.updateViewLayout(root, lp) }
        root.post { lp.x = OverlayGeometry.clamp(lp.x, root.width, screenW()); lp.y = OverlayGeometry.clamp(lp.y, root.height, screenH()); runCatching { wm.updateViewLayout(root, lp) } }
    }

    private fun removeCtl() { ctl?.let { runCatching { wm.removeView(it) } }; ctl = null; ctlLp = null; sig = ""; rings = emptyMap(); bubbleAv = null }

    // ---------------------------------------------------------------- arrastar
    private fun dragOrTap(v: View, key: String, lp: WindowManager.LayoutParams, win: View, onTap: () -> Unit) {
        var dx = 0f; var dy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - dx) > dp(6) || Math.abs(e.rawY - dy) > dp(6)) moved = true
                    if (moved) { lp.x = clampX(ox + (e.rawX - dx).toInt(), win.width); lp.y = clampY(oy + (e.rawY - dy).toInt(), win.height); runCatching { wm.updateViewLayout(win, lp) } }
                }
                MotionEvent.ACTION_UP -> { if (moved) prefs.setPos(key, lp.x, lp.y) else onTap() }
            }
            true
        }
    }
    private fun dragOnly(v: View, key: String, lp: WindowManager.LayoutParams, win: View) = dragOrTap(v, key, lp, win) { }

    // ---------------------------------------------------------------- transmissão
    private var scaling = false
    private fun streamH(w: Int, src: StreamSource?) = OverlayGeometry.streamHeight(w, src?.aspect ?: 0f)

    private fun ensureStream(src: StreamSource) {
        if (strm == null) {
            val w = OverlayGeometry.streamWidth(screenW(), prefs.sizePct, dp(120))
            val hh = streamH(w, src)
            val lp = baseLp(w, hh, !prefs.passthrough)
            val (sx, sy) = prefs.pos("stream")
            lp.x = if (sx >= 0) clampX(sx, w) else dp(12); lp.y = if (sy >= 0) clampY(sy, hh) else dp(80)
            lp.alpha = prefs.alphaPct / 100f
            val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); clipToOutline = true; outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(16).toFloat()) } } }
            val t = TextureView(this)
            t.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var sf: Surface? = null
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { val s = Surface(st); sf = s; attached?.detach(); attached = src; src.attach(s, w, h) }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { attached?.detach(); attached = null; sf?.release(); sf = null; return true }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
            root.addView(t, FrameLayout.LayoutParams(-1, -1))
            root.addView(OverlayViews.streamBar(this, src.title, { backToApp() }, { OverlayHub.streamClosedByUser = true; removeStream() }), FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            tex = t; strm = root; strmLp = lp
            installStreamGestures(root, lp)
            wm.addView(root, lp)
        }
    }

    private fun resizeStream(w: Int) {
        val lp = strmLp ?: return; val root = strm ?: return
        val nw = OverlayGeometry.pinch(w, 1f, dp(120), screenW()); lp.width = nw; lp.height = streamH(nw, OverlayHub.stream)
        lp.x = clampX(lp.x, nw); lp.y = clampY(lp.y, lp.height)
        runCatching { wm.updateViewLayout(root, lp) }
    }

    private fun installStreamGestures(root: View, lp: WindowManager.LayoutParams) {
        val sg = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean { scaling = true; return true }
            override fun onScale(d: ScaleGestureDetector): Boolean {
                resizeStream(OverlayGeometry.pinch(lp.width, d.scaleFactor, dp(120), screenW())); return true
            }
            override fun onScaleEnd(d: ScaleGestureDetector) { scaling = false; prefs.sizePct = OverlayGeometry.pctOf(lp.width, screenW()) }
        })
        var dx = 0f; var dy = 0f; var ox = 0; var oy = 0; var moved = false
        root.setOnTouchListener { _, e ->
            sg.onTouchEvent(e)
            if (sg.isInProgress || e.pointerCount > 1) { moved = true; return@setOnTouchListener true }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - dx) > dp(6) || Math.abs(e.rawY - dy) > dp(6)) moved = true
                    if (moved) { lp.x = clampX(ox + (e.rawX - dx).toInt(), lp.width); lp.y = clampY(oy + (e.rawY - dy).toInt(), lp.height); runCatching { wm.updateViewLayout(root, lp) } }
                }
                MotionEvent.ACTION_UP -> { if (moved) prefs.setPos("stream", lp.x, lp.y) else backToApp() }
            }
            true
        }
    }

    private fun backToApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun removeStream() {
        attached?.detach(); attached = null
        strm?.let { runCatching { wm.removeView(it) } }; strm = null; strmLp = null; tex = null
    }

    private fun dp(v: Int) = (v * Brand.spaceK * resources.displayMetrics.density + 0.5f).toInt()
}
