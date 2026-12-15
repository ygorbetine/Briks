package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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

/** Canais de voz do grupo: sala igual à do PC ("g-<voiceRoomId>"), presença de voz (group.roster) e botões Entrar/Sair. Saída: pc-render/voz-grupo */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class GroupVoiceTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/voz-grupo").apply { mkdirs() }

    class Host(override val activity: Activity) : UiHost {
        var joined: String? = null; var left = 0; var allow = true; var calls = 0; var room = ""
        override val myName = "Ygor Betine"; override val myFp = "fp-eu"; override val myNick = "ygor"; override val myStatus = ""; override val myAvatarUrl = ""
        override val friends = emptyList<Friend>()
        override fun messages(fp: String) = emptyList<Msg>()
        override val status = "ok"; override val netMode = "p2p"; override val sfuConfigured = true
        override val inRoom get() = room.isNotEmpty(); override val activeMode = ""; override val roomName get() = room
        override val peers = emptyList<Peer>(); override val myLevel = 0f; override var micOn = true; override val deaf = false; override val log = emptyList<String>(); override val versionName = "t"
        override fun openChat(f: Friend) {}; override fun closeChat() {}; override fun sendMessage(fp: String, text: String) {}; override fun setNetMode(mode: String) {}
        override fun joinRoom(room: String) { if (!allow) return; joined = room; this.room = room }; override fun leaveRoom() { left++; room = "" }; override fun showCall() { calls++ }
        override fun setMic(on: Boolean) { micOn = on }; override fun setDeaf(on: Boolean) {}; override fun logout() {}
        override fun saveName(name: String) {}; override fun saveNick(nick: String) {}; override fun pickPhoto(camera: Boolean) {}; override fun resetPhoto() {}
        override fun saveStatus(text: String) {}; override fun toast(msg: String) {}; override fun themeChanged() {}
    }

    private fun texts(v: View, acc: MutableList<String> = ArrayList()): List<String> { if (v is TextView) acc.add(v.text.toString()); if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), acc); return acc }
    private fun click(v: View, label: String): Boolean { if (v is TextView && v.text.toString() == label) { var p: View? = v; while (p != null && !p.isClickable) p = p.parent as? View; (p ?: v).performClick(); return true }; if (v is ViewGroup) for (i in 0 until v.childCount) if (click(v.getChildAt(i), label)) return true; return false }
    private fun shot(name: String, view: View, w: Int, h: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(bmp).also { it.drawColor(Brand.NIGHT); view.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun voiceChannelsJoinLeaveAndRoster() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "becine"; mode = "dark" }; Themes.apply(act)
        val sent = ArrayList<Pair<String, JSONObject>>()
        GroupStore.sender = { c, j -> sent.add(c to j) }
        GroupStore.clear(); GroupStore.init(act); GroupStore.myFp = "fp-eu"
        val snap = JSONObject().put("group_id", "g1").put("name", "UFFCraft").put("owner_fp", "fp1")
            .put("members", JSONArray().put(JSONObject().put("fp", "fp1").put("name", "Caroline")).put(JSONObject().put("fp", "fp-eu").put("name", "Ygor")).put(JSONObject().put("fp", "fp2").put("name", "Enzo")))
            .put("channels", JSONArray().put(JSONObject().put("id", "t1").put("name", "geral").put("kind", "text"))
                .put(JSONObject().put("id", "c-voz").put("name", "Sala de voz").put("kind", "voice").put("voiceRoomId", "vr-123"))
                .put(JSONObject().put("id", "c-jogo").put("name", "Jogos").put("kind", "voice")))
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", snap))
        val g = GroupStore.get("g1")!!
        assertEquals("g-vr-123", GroupVoice.roomName(g.voiceChannels[0])); assertEquals("g-c-jogo", GroupVoice.roomName(g.voiceChannels[1]))

        val host = Host(act); val screen = GroupsScreen(host); screen.open(g)
        val fl = android.widget.FrameLayout(act).apply { addView(screen.view) }
        val w = (411 * act.resources.displayMetrics.density).toInt(); val h = (891 * act.resources.displayMetrics.density).toInt()
        screen.tab = "voice"; screen.refresh(); shot("canais-vazio", fl, w, h)
        // observa a presença de voz do grupo com a lista de membros
        val watch = sent.first { it.first == "group.roster.watch" }.second
        assertEquals("g1", watch.getString("group")); assertEquals(3, watch.getJSONArray("members").length())
        assertTrue(texts(fl).contains("Ninguém na sala")); assertFalse(texts(fl).any { it.contains("chega em breve") })

        // o PC mostra quem está na sala; o celular lista
        assertTrue(GroupVoice.onEvent(JSONObject().put("ev", "group.roster").put("group", "g1").put("room", "vr-123").put("total", 2)
            .put("members", JSONArray().put(JSONObject().put("fp", "fp1").put("name", "Caroline").put("live", false)).put(JSONObject().put("fp", "fp2").put("name", "Enzo")))))
        screen.refresh(); assertTrue(texts(fl).any { it.contains("Caroline") && it.contains("Enzo") }); shot("canais-com-gente", fl, w, h)

        // sem permissão de microfone: não entra; ao conceder, entra sozinho na sala tocada
        host.allow = false; sent.clear(); assertTrue(click(fl, "Sala de voz")); assertNull(host.joined); assertEquals(0, host.calls)
        host.allow = true; GroupVoice.permissionResult(true)
        assertEquals("g-vr-123", host.joined); assertEquals(1, host.calls)
        val here = sent.first { it.first == "group.roster.here" }.second
        assertEquals("vr-123", here.getString("room")); assertEquals("g1", here.getString("group"))
        screen.refresh(); assertTrue(texts(fl).any { it.contains("Você está aqui") }); assertTrue(texts(fl).contains("Mutar")); assertTrue(texts(fl).contains("Sair")); shot("canais-na-sala", fl, w, h)

        // mutar pelo botão da linha
        assertTrue(click(fl, "Mutar")); assertFalse(host.micOn); screen.refresh(); assertTrue(texts(fl).contains("Ativar mic"))
        // tocar de novo na sala em que já está leva à aba Chamada; tocar em outra avisa
        val calls0 = host.calls; assertTrue(click(fl, "Sala de voz")); assertEquals(calls0 + 1, host.calls)
        assertTrue(click(fl, "Jogos")); assertEquals("g-vr-123", host.joined)

        // sair pelo botão da linha; o app avisa o GroupVoice (MainActivity.leaveRoom -> leftRoom)
        sent.clear(); assertTrue(click(fl, "Sair")); assertEquals(1, host.left)
        GroupVoice.leftRoom(); assertEquals("", sent.first { it.first == "group.roster.here" }.second.getString("room"))
        GroupVoice.onEvent(JSONObject().put("ev", "group.roster").put("group", "g1").put("room", "vr-123").put("members", JSONArray()))
        assertTrue(GroupVoice.who("vr-123").isEmpty())
        GroupVoice.forget(); GroupStore.clear()
    }

    private fun setup(act: Activity): GroupStore.Group {
        GroupStore.sender = { _, _ -> }
        GroupStore.clear(); GroupStore.init(act); GroupStore.myFp = "fp-eu"; GroupVoice.forget()
        val snap = JSONObject().put("group_id", "g1").put("name", "UFFCraft").put("owner_fp", "fp1")
            .put("members", JSONArray().put(JSONObject().put("fp", "fp-eu").put("name", "Ygor")).put(JSONObject().put("fp", "fp1").put("name", "Caroline")))
            .put("channels", JSONArray().put(JSONObject().put("id", "c-voz").put("name", "Sala de voz").put("kind", "voice").put("voiceRoomId", "vr-123")))
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", snap))
        return GroupStore.get("g1")!!
    }
    private fun roster(vararg fps: String) = JSONObject().put("ev", "group.roster").put("group", "g1").put("room", "vr-123").put("total", fps.size)
        .put("members", JSONArray().also { a -> fps.forEach { a.put(JSONObject().put("fp", it).put("name", if (it == "fp-eu") "Ygor" else "Caroline").put("live", false)) } })

    /** Mesma conta em outro aparelho que entra depois: o celular sai assim que a presenÃ§a do grupo mostra o meu fp (sem esperar o P2P). */
    @Test fun sameAccountLaterDeviceMakesThisOneLeaveFast() {
        val act = Robolectric.buildActivity(Activity::class.java).create().get(); val g = setup(act)
        var clock = 1_000L; GroupVoice.now = { clock }
        val host = Host(act); GroupsScreen(host)   // instala a ponte
        GroupVoice.tap(g, g.voiceChannels[0]); assertEquals("g-vr-123", host.room)
        clock += 500; GroupVoice.onEvent(roster("fp1")); assertEquals("outro membro nÃ£o derruba", 0, host.left)
        val t0 = clock; clock += 5_000      // o PC da mesma conta entra 5 s depois
        GroupVoice.onEvent(roster("fp1", "fp-eu"))
        assertEquals(1, host.left); assertEquals("", host.room)
        // medido: o tempo entre o PC aparecer na presenÃ§a e a saÃ­da Ã© sÃ³ o do evento (a saÃ­da Ã© imediata), nÃ£o o do handshake P2P
        println("saida ${clock - t0 - 5_000} ms apos o evento de presenca")
        GroupVoice.forget(); GroupStore.clear()
    }

    /** Se o outro aparelho jÃ¡ estava na sala quando entrei, eu fico (quem entra depois vence). */
    @Test fun sameAccountAlreadyThereMeansIStay() {
        val act = Robolectric.buildActivity(Activity::class.java).create().get(); val g = setup(act)
        var clock = 1_000L; GroupVoice.now = { clock }
        GroupVoice.onEvent(roster("fp1", "fp-eu"))   // o PC jÃ¡ estava na sala
        val host = Host(act); GroupsScreen(host)
        GroupVoice.tap(g, g.voiceChannels[0]); clock += 10_000
        GroupVoice.onEvent(roster("fp1", "fp-eu")); assertEquals(0, host.left); assertEquals("g-vr-123", host.room)
        GroupVoice.forget(); GroupStore.clear()
    }}
