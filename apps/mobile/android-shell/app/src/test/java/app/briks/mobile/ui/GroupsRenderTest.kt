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
        override val friends = listOf(fr("1", "luchiin", "Caroline Pereira", true, "fp1"), fr("2", "diozne", "Enzo Benvengo", false, "fp2").also { it.json.put("public_key", JSONObject().put("x", "xx2").put("y", "yy2")) },
            fr("3", "wesley", "Wesley", true, "fp3"))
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
        screen.profileFp = "fp1"; screen.refresh(); shot("grupo-perfil-membro", fl, w, h)
        screen.profileFp = "fp-eu"; screen.refresh(); shot("grupo-perfil-eu", fl, w, h)
        assertTrue(screen.back()); assertNull(screen.profileFp)
        GroupStore.myFp = "fp-eu"
        // canais: conversa própria por canal, não lidas por canal, lista Texto/Voz e gancho da voz
        fun liveIn(ch: String, id: String, fp: String, tx: String) = GroupStore.onEvent(JSONObject().put("ev", "group.chat").put("channel", ch).put("id", id).put("from_fp", fp).put("author", "Enzo").put("content", tx).put("ts", System.currentTimeMillis()))
        liveIn("memes-g1", "m1", "fp2", "olha esse meme"); liveIn("memes-g1", "m2", "fp1", "kkkk"); liveIn("memes-g1", "m3", "fp-eu", "minha não conta")
        assertEquals(2, GroupStore.unread("memes-g1"))
        assertEquals(2, GroupStore.unread(GroupStore.get("g1")!!) - GroupStore.unread("geral-g1"))   // geral já tinha mensagens antigas não lidas
        assertEquals(listOf("voz-g1" to "Sala de voz"), GroupVoiceBridge.voiceChannels(GroupStore.get("g1")!!))
        var tapped = ""
        GroupVoiceBridge.connected = true; GroupVoiceBridge.onVoiceChannelTap = { _, ch -> tapped = ch.optString("id") }
        GroupVoiceBridge.occupants = { _, ch -> if (ch == "voz-g1") listOf("Caroline", "Enzo") else emptyList() }
        screen.tab = "text"; screen.textOpen = false; screen.refresh(); shot("grupo-canais-texto", fl, w, h)
        screen.tab = "voice"; screen.refresh(); shot("grupo-canais", fl, w, h)
        GroupVoiceBridge.currentChannel = { "voz-g1" }; screen.refresh(); shot("grupo-canais-na-voz", fl, w, h)
        screen.tab = "text"; screen.textOpen = true; screen.refresh(); shot("grupo-conversa-canais", fl, w, h)
        assertEquals(0, GroupStore.unread("geral-g1"))   // abrir a conversa marcou o canal aberto como lido
        assertEquals(2, GroupStore.unread("memes-g1"))
        GroupVoiceBridge.currentChannel = { null }; GroupVoiceBridge.connected = false
        // identidade adotada do PC: o "eu" passa a ser a chave nova (membros e mensagens)
        IdentityAdopt.onFingerprint = {}; IdentityAdopt.sender = {}
        GroupStore.onEvent(JSONObject().put("ev", "identity.changed").put("fingerprint", "fp1"))
        assertEquals("fp1", GroupStore.myFp)
        GroupStore.myFp = "fp-eu"
        // convite que remove a pessoa e grupo removido pelo outro aparelho
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group_removed").put("group_id", "g2"))
        assertEquals(1, GroupStore.all().size)
        assertTrue(screen.back() || !screen.isOpen)
        GroupStore.clear()
    }

    @Test fun groupModerationInviteAndImage() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "becine"; mode = "dark" }; Themes.apply(act)
        val sent = mutableListOf<Pair<String, JSONObject>>()
        GroupStore.sender = { c, j -> sent.add(c to j) }
        GroupStore.clear(); GroupStore.init(act); GroupStore.myFp = "fp-eu"
        val d = act.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        val host = Host(act)
        val sn = snap("g2", "Mod").put("owner_fp", "fp-eu")
        sn.getJSONArray("members").getJSONObject(0).put("admin", true).put("jwk", JSONObject().put("kty", "EC").put("crv", "P-256").put("x", "a").put("y", "b"))
        sn.getJSONArray("members").getJSONObject(1).put("admin", true).put("jwk", JSONObject().put("kty", "EC").put("crv", "P-256").put("x", "c").put("y", "d"))
        assertTrue(GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", sn)))
        val g = GroupStore.get("g2")!!
        assertTrue(g.isOwner); assertTrue(g.canModerate)
        assertTrue(g.canChangeRole("fp2")); assertFalse(g.canChangeRole("fp-eu")); assertTrue(g.canKick("fp1")); assertFalse(g.canKick("fp-eu"))
        val screen = GroupsScreen(host); screen.open(g); val fl = android.widget.FrameLayout(act).apply { addView(screen.view) }
        screen.tab = "members"; screen.refresh(); shot("grupo-dono-membros", fl, w, h)
        screen.profileFp = "fp2"; screen.refresh(); shot("grupo-perfil-gerenciar", fl, w, h)
        // promover o Enzo: o core recebe o snapshot v2 com ele administrador e a chave pública do amigo
        GroupStore.setAdmin(g, "fp2", true, host.friends[1].jwk)
        val sign = sent.last { it.first == "group.sign" }.second.getJSONObject("snapshot")
        assertEquals(2L, sign.getLong("version"))
        val enzo = (0 until sign.getJSONArray("members").length()).map { sign.getJSONArray("members").getJSONObject(it) }.first { it.getString("fp") == "fp2" }
        assertTrue(enzo.getBoolean("admin")); assertEquals("xx2", enzo.getJSONObject("jwk").getString("x"))
        assertTrue(GroupStore.onEvent(JSONObject().put("ev", "group.result").put("op", "sign").put("ok", true).put("group_id", "g2").put("snapshot", sign).put("code", "briks-grp1.x")))
        assertTrue(GroupStore.get("g2")!!.member("fp2")!!.optBoolean("admin"))
        assertTrue(sent.any { it.first == "sync.group.put" })
        // expulsar o fp9: sai da lista
        GroupStore.kick(GroupStore.get("g2")!!, "fp9")
        val sign2 = sent.last { it.first == "group.sign" }.second.getJSONObject("snapshot")
        assertEquals(3L, sign2.getLong("version")); assertEquals(3, sign2.getJSONArray("members").length())
        GroupStore.onEvent(JSONObject().put("ev", "group.result").put("op", "sign").put("ok", true).put("group_id", "g2").put("snapshot", sign2).put("code", "briks-grp1.y"))
        assertNull(GroupStore.get("g2")!!.member("fp9"))
        // convite a um amigo que ainda não está: entra na lista, assina, pede o código curto e manda
        var got = ""
        GroupStore.onFriendInvite = { inv, code -> got = inv.fp + ":" + code }
        GroupStore.inviteFriend(GroupStore.get("g2")!!, "fp3", "Wesley", null)
        val sign3 = sent.last { it.first == "group.sign" }.second.getJSONObject("snapshot")
        assertEquals(4, sign3.getJSONArray("members").length())
        GroupStore.onEvent(JSONObject().put("ev", "group.result").put("op", "sign").put("ok", true).put("group_id", "g2").put("snapshot", sign3).put("code", "briks-grp1.z"))
        assertEquals("briks-grp1.z", sent.last { it.first == "group.invite.short" }.second.getString("package"))
        GroupStore.onEvent(JSONObject().put("ev", "group.invite.short").put("ok", true).put("code", "BRK-ABCD-EFGH"))
        assertEquals("fp3:BRK-ABCD-EFGH", got)
        // quem não é dono nem administrador não tem as ações
        val plain = snap("g3", "Comum")
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", plain))
        val p = GroupStore.get("g3")!!
        assertFalse(p.canModerate); assertFalse(p.canKick("fp2")); assertFalse(p.canChangeRole("fp2"))
        screen.profileFp = null; screen.open(p); screen.tab = "members"; screen.profileFp = "fp2"; screen.refresh(); shot("grupo-perfil-sem-permissao", fl, w, h)
        // foto do grupo vinda do PC (miniatura sincronizada)
        assertEquals("", GroupStore.imagePath("g2"))
        assertTrue(GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "state").put("key", "gimg:g2").put("value", JSONObject().put("j", "YWJj"))))
        assertTrue(GroupStore.imagePath("g2").endsWith(".jpg"))
        GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "state").put("key", "gimg:g2").put("value", JSONObject().put("j", "")))
        assertEquals("", GroupStore.imagePath("g2"))
        screen.back(); screen.open(GroupStore.get("g2")!!); screen.refresh(); shot("grupo-dono-cabecalho", fl, w, h)
    }
}
