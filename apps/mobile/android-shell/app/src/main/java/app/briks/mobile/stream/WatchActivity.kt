package app.briks.mobile.stream

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.*
import app.briks.mobile.ui.*

/**
 * Assistir a transmissão em tela cheia (paisagem, imersivo). A tela só liga a Surface do [StreamPlayer] e desenha os controles:
 * quem decodifica é o StreamPlayer (do processo), então a janela flutuante futura pode usar a mesma Surface-ponte sem refazer nada.
 */
class WatchActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var sv: SurfaceView
    private lateinit var bar: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var info: TextView
    private lateinit var wait: TextView
    private var key = ""
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val hide = Runnable { setControls(false) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        key = intent.getStringExtra("key") ?: ""
        val r = StreamHub.remotes[key]
        if (r == null || !r.watching) { finish(); return }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        sv = SurfaceView(this); sv.holder.addCallback(this)
        root.addView(sv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        wait = label("Carregando a transmissão…", 15f, Color.WHITE); wait.gravity = Gravity.CENTER
        root.addView(wait, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        // topo: voltar + nome
        top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0x99000000.toInt()); setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val back = icon(app.briks.mobile.R.drawable.ic_back, Color.WHITE, 28); back.tap { finish() }
        top.addView(back); top.addView(space(0, 12))
        top.addView(label(StreamHub.nameOf(r.peer) + if (r.label.isNotEmpty()) " · ${r.label}" else "", 16f, Color.WHITE, medium = true))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        // base: volume da transmissão + estatísticas + parar
        bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0x99000000.toInt()); setPadding(dp(16), dp(8), dp(16), dp(8)) }
        bar.addView(icon(app.briks.mobile.R.drawable.ic_headset, Color.WHITE, 22)); bar.addView(space(0, 8))
        val seek = SeekBar(this).apply { max = 200; progress = (r.volume * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) { StreamHub.setVolume(r, p / 100f); scheduleHide() } }
                override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {} }) }
        bar.addView(seek, LinearLayout.LayoutParams(dp(180), -2)); bar.addView(label(if (r.audio) "volume da transmissão" else "sem áudio na transmissão", 12f, 0xCCFFFFFF.toInt()).apply { setPadding(dp(8), 0, dp(8), 0) })
        info = label("", 12f, 0xCCFFFFFF.toInt()); bar.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(glassButton("Parar de assistir", Color.WHITE) { StreamHub.unwatch(r); finish() })
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        root.setOnClickListener { setControls(top.visibility != View.VISIBLE) }
        sv.setOnClickListener { setControls(top.visibility != View.VISIBLE) }
        setContentView(root)
        StreamPlayer.onSize = { w, hh -> runOnUiThread { fit(w, hh); wait.visibility = View.GONE } }
        StreamHub.watchStats = { refreshInfo() }
        StreamHub.listen("tela") { val cur = StreamHub.remotes[key]; if (cur == null || !cur.watching) finish() else refreshInfo() }
        scheduleHide()
    }

    private fun fit(w: Int, hh: Int) {
        if (w <= 0 || hh <= 0) return
        val dm = resources.displayMetrics; val sw = dm.widthPixels; val sh = dm.heightPixels
        val s = minOf(sw.toFloat() / w, sh.toFloat() / hh)
        sv.layoutParams = FrameLayout.LayoutParams((w * s).toInt(), (hh * s).toInt(), Gravity.CENTER)
    }

    private fun refreshInfo() {
        val r = StreamHub.remotes[key] ?: return
        info.text = (if (r.stalled) "Reconectando… " else "") + (if (StreamPlayer.software) "software · " else "hardware · ") + "${StreamPlayer.videoW}x${StreamPlayer.videoH} · ${r.fps} fps · ${r.kbps} kbps"
        if (r.stalled) { wait.text = "Reconectando à transmissão…"; wait.visibility = View.VISIBLE } else if (StreamPlayer.frames > 0) wait.visibility = View.GONE
    }

    private fun setControls(show: Boolean) { val v = if (show) View.VISIBLE else View.GONE; top.visibility = v; bar.visibility = v
        val f = if (show) View.SYSTEM_UI_FLAG_VISIBLE else (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        @Suppress("DEPRECATION") window.decorView.systemUiVisibility = f; if (show) scheduleHide() }
    private fun scheduleHide() { h.removeCallbacks(hide); h.postDelayed(hide, 4000) }

    override fun surfaceCreated(holder: SurfaceHolder) { StreamPlayer.attach(holder.surface) }
    override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, hh: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) { StreamPlayer.detach(holder.surface) }

    override fun onDestroy() {
        h.removeCallbacks(hide); StreamHub.watchStats = null; StreamPlayer.onSize = { _, _ -> }
        StreamHub.listen("tela", null)
        super.onDestroy()
    }

    companion object { fun open(ctx: Context, r: RemoteShare) { ctx.startActivity(Intent(ctx, WatchActivity::class.java).putExtra("key", r.key)) } }
}
