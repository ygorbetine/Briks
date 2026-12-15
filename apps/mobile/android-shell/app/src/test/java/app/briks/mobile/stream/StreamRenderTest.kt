package app.briks.mobile.stream

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import app.briks.mobile.ui.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renderiza em PNG no PC as telas da transmissão (painel da sala nos dois modos, compartilhando, assistir em tela cheia).
 * Rodar: gradle :app:testDebugUnitTest --tests "*StreamRenderTest*"   Saída: A:\BRiskCall\downloads-samsung\pc-render\stream\
 * Só desenho com dados falsos: nada de MediaProjection/MediaCodec (isso depende de aparelho: docs/plans/mobile-teste-celular.md).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StreamRenderTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/stream").apply { mkdirs() }

    class FakeHost(override val activity: Activity) : UiHost {
        override val myName = "Ygor Betine"; override val myFp = "ab12"; override val myNick = "ygor"; override val myStatus = ""; override val myAvatarUrl = ""
        override val friends = emptyList<Friend>()
        override fun messages(fp: String) = emptyList<Msg>()
        override val status = ""; override val netMode = "sfu"; override val sfuConfigured = true
        override val inRoom = true; override val activeMode = "sfu"; override val roomName = "sala-teste"
        override val peers = listOf(Peer("p1").apply { name = "Caroline Pereira"; fp = "fp1"; level = 0.4f }, Peer("p2").apply { name = "Enzo Benvengo"; fp = "fp2" })
        override val myLevel = 0f; override val micOn = true; override val deaf = false
        override val log = emptyList<String>(); override val versionName = "0.1.0"
        override fun openChat(f: Friend) {}; override fun closeChat() {}; override fun sendMessage(fp: String, text: String) {}
        override fun setNetMode(mode: String) {}; override fun joinRoom(room: String) {}; override fun leaveRoom() {}
        override fun setMic(on: Boolean) {}; override fun setDeaf(on: Boolean) {}; override fun logout() {}
        override fun saveName(name: String) {}; override fun saveNick(nick: String) {}; override fun pickPhoto(camera: Boolean) {}
        override fun resetPhoto() {}; override fun saveStatus(text: String) {}; override fun toast(msg: String) {}; override fun themeChanged() {}
    }

    private fun shoot(v: View, name: String, wDp: Int, hDp: Int) {
        val d = v.resources.displayMetrics.density; val w = (wDp * d).toInt(); val h = (hDp * d).toInt()
        fun lay() { v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(0, 0, w, h) }
        lay(); org.robolectric.shadows.ShadowLooper.idleMainLooper(); lay()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun remote(peer: String, label: String, w: Int, h: Int, audio: Boolean, slot: Int = 0) = RemoteShare(peer, slot).apply { this.label = label; this.w = w; this.h = h; this.audio = audio }

    private fun panel(name: String, mode: String, sharing: Boolean, watching: Boolean = false) {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.apply(act)
        StreamHub.remotes.clear()
        StreamHub.remotes["p1"] = remote("p1", "Valorant", 1920, 1080, true).also { it.watching = watching; it.fps = 30; it.kbps = 2400 }
        StreamHub.remotes["p2"] = remote("p2", "Tela do celular", 720, 1600, false)
        StreamHub.sharing = sharing; StreamHub.sharingPending = false; StreamHub.localW = 576; StreamHub.localH = 1280; StreamHub.localFps = 30; StreamHub.localKbps = 2300
        StreamHub.appCtx = act.applicationContext
        val host = FakeHost(act)
        val p = StreamPanel(host)
        StreamHub.setMode(mode)
        p.refresh()
        val frame = android.widget.FrameLayout(act).apply { setBackgroundColor(Brand.NIGHT); setPadding(act.dp(16), act.dp(24), act.dp(16), 0); addView(p.view) }
        act.setContentView(frame)
        shoot(frame, name, 411, 520)
    }

    @Test fun painelModoChamada() = panel("painel-modo-chamada", StreamHub.MODE_CALL, false)
    @Test fun painelModoTransmissao() = panel("painel-modo-transmissao", StreamHub.MODE_STREAM, false)
    @Test fun painelCompartilhando() = panel("painel-compartilhando", StreamHub.MODE_STREAM, true, watching = true)

    @Test fun assistirTelaCheia() {
        RuntimeEnvironment.setQualifiers("+w891dp-h411dp-xxhdpi")
        StreamHub.remotes.clear()
        StreamHub.remotes["p1"] = remote("p1", "Valorant", 1920, 1080, true).also { it.watching = true; it.fps = 30; it.kbps = 2400 }
        StreamHub.nameOf = { "Caroline Pereira" }
        val act = Robolectric.buildActivity(WatchActivity::class.java, Intent().putExtra("key", "p1")).create().get()
        shoot(act.window.decorView, "assistir-tela-cheia", 891, 411)
    }
}
