package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renderiza as telas em PNG no PC (Robolectric com gráficos nativos), com dados falsos.
 * Rodar: gradle :app:testDebugUnitTest --tests "*RenderTest*"   Saída: A:\BRiskCall\downloads-samsung\pc-render\ui-app\
 * Variáveis: RENDER_OUT (pasta), RENDER_SET = quick | themes | sizes | all
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RenderTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/ui-app").apply { mkdirs() }

    class FakeHost(override val activity: Activity, var room: Boolean = false) : UiHost {
        private fun fr(id: String, nick: String, name: String, on: Boolean, fp: String) =
            Friend(JSONObject().put("user_id", id).put("nick", nick).put("display_name", name).put("fingerprint", fp), on)
        override val myName = "Ygor Betine"; override val myFp = "ab12cd34ef56"; override val myNick = "ygor"; override val myStatus = "Jogando com a galera"
        override val myAvatarUrl = ""
        override val friends = listOf(
            fr("1", "luchiin", "Caroline Pereira", true, "fp1"), fr("2", "diozne", "Enzo Benvengo", true, "fp2"),
            fr("3", "jvcourty", "João Victor Courty", true, "fp3"), fr("4", "faustini", "Rafael", false, "fp4"),
            fr("5", "stickerjoy99", "Stickerjoy99", false, "fp5"), fr("6", "vinicin", "Vinicius Soares Gallier", true, "fp6"))
        private val t0 = System.currentTimeMillis() - 12 * 60_000
        private val chat = listOf(
            Msg(false, "Caroline", "E aí! Vai entrar na call hoje à noite?", t0), Msg(true, "Você", "Vou sim, só terminar uma coisa aqui", t0 + 60_000),
            Msg(true, "Você", "Cria a sala e me manda o nome", t0 + 75_000), Msg(false, "Caroline", "sala-teste, igual da última vez", t0 + 5 * 60_000),
            Msg(false, "Caroline", "Traz o João também 😄", t0 + 5 * 60_000 + 20_000), Msg(true, "Você", "Fechado, já chamo ele.", t0 + 10 * 60_000))
        override fun messages(fp: String) = if (fp == "fp1") chat else emptyList()
        override val status = "Core pronto"; override val netMode = "p2p"; override val sfuConfigured = true
        override val inRoom get() = room; override val activeMode = "p2p"; override val roomName = "sala-teste"
        override val peers = listOf(
            Peer("p1").apply { name = "Caroline Pereira"; fp = "fp1"; state = "autenticado"; level = 0.4f },
            Peer("p2").apply { name = "Enzo Benvengo"; fp = "fp2"; state = "autenticado"; micOff = true },
            Peer("p3").apply { name = "João Victor Courty"; fp = "fp3"; state = "autenticado"; deaf = true; micOff = true })
        override val myLevel = 0.3f; override val micOn = true; override val deaf = false
        override val log = listOf("sessão pronta", "rede: p2p"); override val versionName = "0.1.0"
        override fun openChat(f: Friend) {}; override fun closeChat() {}; override fun sendMessage(fp: String, text: String) {}
        override fun setNetMode(mode: String) {}; override fun joinRoom(room: String) {}; override fun leaveRoom() {}
        override fun setMic(on: Boolean) {}; override fun setDeaf(on: Boolean) {}; override fun logout() {}
        override fun saveName(name: String) {}; override fun saveNick(nick: String) {}; override fun pickPhoto(camera: Boolean) {}
        override fun resetPhoto() {}; override fun saveStatus(text: String) {}; override fun toast(msg: String) {}; override fun themeChanged() {}
    }

    private fun render(name: String, wDp: Int, hDp: Int, theme: String, mode: String, screen: String, room: Boolean = false, textStep: Int = 1, radius: Int = 1, density: Int = 1) {
        RuntimeEnvironment.setQualifiers("+w${wDp}dp-h${hDp}dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = theme; this.mode = mode; this.textStep = textStep; this.radius = radius; this.density = density; accent = 0 }
        Themes.apply(act)
        val host = FakeHost(act, room)
        val shell = AppShell(host, if (screen == "chat") "friends" else screen)
        if (screen == "chat") shell.openChat(host.friends[0])
        act.setContentView(shell.view)
        val d = act.resources.displayMetrics.density
        val w = (wDp * d).toInt(); val h = (hDp * d).toInt()
        shell.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        shell.view.layout(0, 0, w, h)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()   // o trilho lateral (paisagem) é aplicado num post
        shell.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        shell.view.layout(0, 0, w, h)
        repeat(2) {   // o recuo sob a barra é calculado depois do layout: repete até estabilizar
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            fun force(v: View) { v.forceLayout(); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) force(v.getChildAt(i)) }
            force(shell.view)
            shell.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            shell.view.layout(0, 0, w, h)
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        shell.view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val screens = listOf("friends", "chat", "call", "room", "settings", "profile", "appearance")
    private fun shot(name: String, w: Int, h: Int, theme: String, mode: String, s: String, ts: Int = 1, radius: Int = 1) {
        try { render(name, w, h, theme, mode, if (s == "room") "call" else s, s == "room", ts, radius) } catch (e: Throwable) { File(out, "$name.ERRO.txt").writeText(e.stackTraceToString()) }
    }

    @Test fun phone() { for (s in screens) shot("phone-violeta-$s", 411, 891, "violeta", "dark", s) }

    @Test fun temas() {
        val set = System.getenv("RENDER_SET") ?: "quick"
        val ids = Themes.PRESETS.map { it.id }
        for (t in (if (set == "quick") listOf("becine") else ids)) for (m in listOf("dark", "light")) for (s in screens) shot("tema-$t-$m-$s", 411, 891, t, m, s)
    }

    @Test fun comparacao() {
        for (t in listOf("violeta", "aurora", "por-do-sol", "oceano", "floresta", "grafite", "unreal5", "unity", "becine")) for (sc in listOf("friends", "chat")) shot("app-$t-$sc", 411, 891, t, "dark", sc)
    }

    @Test fun tamanhos() {
        for (s in listOf("friends", "chat", "room", "settings", "profile", "appearance")) {
            shot("pequena-320-$s", 320, 568, "becine", "dark", s)
            shot("tablet-800x1280-$s", 800, 1280, "becine", "dark", s)
            shot("paisagem-891x411-$s", 891, 411, "becine", "dark", s)
            shot("texto-maior-$s", 411, 891, "violeta", "dark", s, ts = 3)
            shot("reto-$s", 411, 891, "violeta", "dark", s, radius = 0)
            shot("redondo-$s", 411, 891, "violeta", "dark", s, radius = 2)
        }
    }

    private fun login(name: String, wDp: Int, hDp: Int, theme: String, mode: String, email: Boolean) {
        RuntimeEnvironment.setQualifiers("+w${wDp}dp-h${hDp}dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = theme; this.mode = mode; accent = 0; textStep = 1; density = 1; radius = 1 }
        Themes.apply(act)
        val ui = app.briks.mobile.LoginScreen(act, email, false, "", "Core pronto", {}, {}, {}, { _, _, _, _ -> })
        act.setContentView(ui.view)
        val d = act.resources.displayMetrics.density; val w = (wDp * d).toInt(); val h = (hDp * d).toInt()
        ui.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        ui.view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); ui.view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun logins() {
        for (t in Themes.PRESETS.map { it.id }) for (m in listOf("dark", "light")) {
            try { login("login-$t-$m", 411, 891, t, m, false) } catch (e: Throwable) { File(out, "login-$t-$m.ERRO.txt").writeText(e.stackTraceToString()) }
        }
        try { login("login-pequena-320-email", 320, 568, "becine", "dark", true) } catch (e: Throwable) { File(out, "login-pequena.ERRO.txt").writeText(e.stackTraceToString()) }
    }
}
