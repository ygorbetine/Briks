package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renderiza a tela de Grupos em PNG no PC (dados falsos) e confere o fluxo de eventos do GroupStore. Saída: A:\BRiskCall\downloads-samsung\pc-render\grupos\ */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class GroupsRenderTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/grupos").apply { mkdirs() }

    class Host(override val activity: Activity) : UiHost {
        private fun fr(id: String, nick: String, name: String, on: Boolean, fp: String) = Friend(JSONObject().put("user_id", id).put("nick", nick).put("display_name", name).put("fingerprint", fp), on)
        override val myName = "Ygor Betine"; override val myFp = "fp-eu"; override val myNick = "ygor"; override val myStatus = ""; override val myAvatarUrl = ""
        override val friends = listOf(fr("1", "luchiin", "Caroline Pereira", true, "fp1"), fr("2", "diozne", "Enzo Benvengo", false, "fp2"))
        override fun messages(fp: String) = emptyList<Msg>()
        override val status = "ok"; override val netMode = "p2p"; override val sfuConfigured = true; override val inRoom = false; override val activeMode = ""; override val roomName = ""
        override val peers = emptyList<Peer>(); override val myLevel = 0f; override val micOn = true; override val deaf = false; override val log = emptyList<String>(); override val versionName = "t"
        override fun openChat(f: Friend) {}; override fun closeChat() {}; override fun sendMessage(fp: String, text: String) {}; override fun setNetMode(mode: String) {}
        override fun joinRoom(room: String) {}; override fun leaveRoom() {}; override fun setMic(on: Boolean) {}; override fun setDeaf(on: Boolean) {}; override fun logout() {}
        override fun saveName(name: String) {}; override fun saveNick(nick: String) {}; override fun pickPhoto(camera: Boolean) {}; override fun resetPhoto() {}
        override fun saveStatus(text: String) {}; override fun toast(msg: String) {}; override fun themeChanged() {}
    }

    private fun snap(id: String, name: String) = JSONObject().put("v", 1).put("group_id", id).put("name", name).put("owner_fp", "fp1").put("version", 1).put("ts", 1)
        .put("members", JSONArray().put(JSONObject().put("fp", "fp1").put("name", "Caroline Pereira").put("admin", true)).put(JSONObject().put("fp", "fp-eu").put("name", "Ygor Betine"))
            .put(JSONObject().put("fp", "fp2").put("name", "Enzo Benvengo")).put(JSONObject().put("fp", "fp9").put("name", "Alguém de fora")))
        .put("channels", JSONArray().put(JSONObject().put("id", "geral-$id").put("name", "geral").put("kind", "text")).put(JSONObject().put("id", "memes-$id").put("name", "memes").put("kind", "text")).put(JSONObject().put("id", "voz-$id").put("name", "Sala de voz").put("kind", "voice")))

    private fun shot(name: String, view: View, w: Int, h: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); view.layout(0, 0, w, h)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(bmp).also { it.drawColor(Brand.NIGHT); view.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun groupsFlowAndScreens() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "becine"; mode = "dark" }; Themes.apply(act)
        GroupStore.sender = { _, _ -> }
        GroupStore.clear(); GroupStore.init(act)
        val d = act.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        val host = Host(act)
        val empty = AppShell(host, "groups"); act.setContentView(empty.view); shot("grupos-vazio", empty.view, w, h)

        // o PC semeou: sync.apply traz os grupos; mensagens chegam ao vivo (group.chat) e do histórico (sync.apply message)
        assertTrue(GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", snap("g1", "UFFCraft"))))
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", snap("g2", "Churrasco de sábado")))
        assertEquals(2, GroupStore.all().size)
        val t0 = System.currentTimeMillis() - 600_000
        fun live(id: String, fp: String, au: String, tx: String, dt: Long) = GroupStore.onEvent(JSONObject().put("ev", "group.chat").put("channel", "geral-g1").put("id", id).put("from_fp", fp).put("author", au).put("content", tx).put("ts", t0 + dt))
        live("a1", "fp1", "Caroline", "Quem vai estar na call hoje?", 0); live("a2", "fp-eu", "Ygor", "Eu entro às 21h", 60_000); live("a3", "fp2", "Enzo", "Eu também 👍", 120_000)
        live("a3", "fp2", "Enzo", "Eu também 👍", 120_000)   // duplicada: não entra
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "message").put("peer_fp", "g:g1").put("channel_id", "geral-g1")
            .put("message", JSONObject().put("id", "h1").put("authorPeerId", "fp1").put("author", "Caroline").put("content", "mensagem antiga vinda da sincronização").put("timestamp", t0 - 3_600_000)))
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "message").put("peer_fp", "fp-amigo").put("channel_id", "dm-x").put("message", JSONObject().put("id", "dm1")))   // DM não vira mensagem de grupo
        assertEquals(4, GroupStore.messages("geral-g1").size)
        assertEquals("mensagem antiga vinda da sincronização", GroupStore.messages("geral-g1").first().text)
        assertTrue(GroupStore.messages("dm-x").isEmpty())

        val list = AppShell(host, "groups"); act.setContentView(list.view); shot("grupos-lista", list.view, w, h)
        val screen = GroupsScreen(host); val g = GroupStore.get("g1")!!
        screen.open(g); val fl = android.widget.FrameLayout(act).apply { addView(screen.view) }; shot("grupo-conversa", fl, w, h)
        screen.tab = "members"; screen.refresh(); shot("grupo-membros", fl, w, h)
        // convite que remove a pessoa e grupo removido pelo outro aparelho
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group_removed").put("group_id", "g2"))
        assertEquals(1, GroupStore.all().size)
        assertTrue(screen.back() || !screen.isOpen)
        GroupStore.clear()
    }
}
