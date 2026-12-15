package app.briks.mobile.overlay

import android.app.Activity
import android.graphics.*
import android.view.View
import android.widget.FrameLayout
import app.briks.mobile.ui.*
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renderiza o overlay em PNG no PC. Saída: A:\BRiskCall\downloads-samsung\pc-render\overlay\ (RENDER_OUT muda). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class OverlayRenderTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/overlay").apply { mkdirs() }

    class FakeHost(override val activity: Activity, micV: Boolean = true, deafV: Boolean = false, var many: Boolean = false) : UiHost {
        private var m = micV; private var dv = deafV
        override val micOn get() = m; override val deaf get() = dv
        override val myName = "Ygor Betine"; override val myFp = "ab12"; override val myNick = "ygor"; override val myStatus = ""; override val myAvatarUrl = ""
        override val friends = emptyList<Friend>()
        override fun messages(fp: String) = emptyList<Msg>()
        override val status = "ok"; override val netMode = "sfu"; override val sfuConfigured = true
        override val inRoom = true; override val activeMode = "sfu"; override val roomName = "sala-teste"
        override val peers get() = (listOf(
            Peer("p1").apply { name = "Caroline Pereira"; fp = "fp1"; level = 0.5f },
            Peer("p2").apply { name = "Enzo Benvengo"; fp = "fp2"; micOff = true },
            Peer("p3").apply { name = "João Courty"; fp = "fp3"; deaf = true }) + if (many) (4..8).map { Peer("p$it").apply { name = "Amigo $it" } } else emptyList())
        override val myLevel = 0.3f; override val log = emptyList<String>(); override val versionName = "0.1.0"
        override fun openChat(f: Friend) {}; override fun closeChat() {}; override fun sendMessage(fp: String, text: String) {}
        override fun setNetMode(mode: String) {}; override fun joinRoom(room: String) {}; override fun leaveRoom() {}
        override fun setMic(on: Boolean) { m = on }; override fun setDeaf(on: Boolean) { dv = on }; override fun logout() {}
        override fun saveName(name: String) {}; override fun saveNick(nick: String) {}; override fun pickPhoto(camera: Boolean) {}
        override fun resetPhoto() {}; override fun saveStatus(text: String) {}; override fun toast(msg: String) {}; override fun themeChanged() {}
    }

    private fun act(w: Int, h: Int): Activity {
        RuntimeEnvironment.setQualifiers("+w${w}dp-h${h}dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark"; textStep = 1; radius = 1; density = 1; accent = 0 }
        Themes.apply(a); return a
    }
    private fun save(name: String, v: View, w: Int, h: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shot(name: String, f: () -> Unit) { try { f() } catch (e: Throwable) { File(out, "$name.ERRO.txt").writeText(e.stackTraceToString()) } }

    /** "Tela de outro app" falsa, com o overlay desenhado por cima, como o usuário vê. */
    private fun scene(a: Activity, w: Int, h: Int, build: (FrameLayout) -> Unit): View {
        val root = FrameLayout(a)
        root.addView(object : View(a) { override fun onDraw(c: Canvas) {
            val p = Paint(); p.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), 0xFF2B6A3A.toInt(), 0xFF173D24.toInt(), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            p.shader = null; p.color = 0x55FFFFFF; p.textSize = 48f; c.drawText("(app ou jogo por baixo)", 40f, height / 2f, p) } }, FrameLayout.LayoutParams(-1, -1))
        build(root); return root
    }

    @Test fun controlsCollapsedAndOpen() {
        val (w, h) = 360 to 720
        for ((name, collapsed, many, mic) in listOf(Quad("bolha", true, false, true), Quad("controles", false, false, true), Quad("controles-mudo-muitos", false, true, false))) shot(name) {
            val a = act(w, h); val host = FakeHost(a, micV = mic, many = many)
            val d = a.resources.displayMetrics.density
            val v = scene(a, (w * d).toInt(), (h * d).toInt()) { r ->
                val (built, _) = OverlayViews.controls(a, host, collapsed, {}, {}, {})
                r.addView(built.view, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = (16 * d).toInt(); topMargin = (140 * d).toInt() })
            }
            save(name, v, (w * d).toInt(), (h * d).toInt())
            fun dump(x: View, i: String): String = "$i${x.javaClass.simpleName} ${x.width}x${x.height}\n" + ((x as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).joinToString("") { dump(g.getChildAt(it), i + "  ") } } ?: "")
            File(out, "$name.dump.txt").writeText(dump(v, ""))
        }
    }
    data class Quad(val a: String, val b: Boolean, val c: Boolean, val d: Boolean)

    @Test fun streamWindow() = shot("transmissao") {
        val (w, h) = 360 to 720
        val a = act(w, h); val d = a.resources.displayMetrics.density; val sw = (w * d).toInt(); val sh = (h * d).toInt()
        val v = scene(a, sw, sh) { r ->
            val ww = OverlayGeometry.streamWidth(sw, 70, (120 * d).toInt()); val hh = OverlayGeometry.streamHeight(ww, 16f / 9f)
            val win = FrameLayout(a).apply { setBackgroundColor(0xFF10143A.toInt()); clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 16 * d) } } }
            win.addView(object : View(a) { override fun onDraw(c: Canvas) { val p = Paint(Paint.ANTI_ALIAS_FLAG); p.color = 0xFF3B82F6.toInt(); c.drawRect(0f, 0f, width * .6f, height * .12f, p)
                p.color = Color.WHITE; p.textSize = height * .14f; p.textAlign = Paint.Align.CENTER; c.drawText("Briks · overlay", width / 2f, height / 2f, p) } }, FrameLayout.LayoutParams(-1, -1))
            win.addView(OverlayViews.streamBar(a, "Caroline · Tela", {}, {}), FrameLayout.LayoutParams(-1, -2, android.view.Gravity.TOP))
            win.alpha = OverlayGeometry.effectiveAlpha(90, false)
            r.addView(win, FrameLayout.LayoutParams(ww, hh).apply { leftMargin = OverlayGeometry.restore(-1, (12 * d).toInt(), ww, sw); topMargin = (80 * d).toInt() })
            val (built, _) = OverlayViews.controls(a, FakeHost(a), true, {}, {}, {})
            r.addView(built.view, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = (300 * d).toInt(); topMargin = (320 * d).toInt() })
        }
        save("transmissao", v, sw, sh)
    }

    @Test fun settingsSection() {
        for ((name, granted) in listOf("config-overlay-ativo" to true, "config-overlay-desligado" to false)) shot(name) {
            val a = act(360, 1400)
            org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(granted)
            OverlayPrefs(a).enabled = granted
            val s = SettingsScreen(FakeHost(a), {}, {})
            s.view.setBackgroundColor(Brand.NIGHT); a.setContentView(s.view)
            val d = a.resources.displayMetrics.density
            save(name, s.view, (360 * d).toInt(), (1400 * d).toInt())
        }
    }
}
