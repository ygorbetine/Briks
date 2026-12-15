package app.briks.mobile.ui

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canais de voz de um grupo: quem está em cada sala (presença do grupo, `group.roster` do core, a mesma do PC) e o botão Entrar/Sair.
 * A sala de um canal é a mesma do desktop: namespace "room", nome "g-<voiceRoomId>" (ui_groups.c `select_channel`), em P2P e em SFU.
 */
object GroupVoice {
    class Who(val fp: String, val name: String, val live: Boolean)

    private val roster = HashMap<String, List<Who>>()            // sala (voiceRoomId) -> quem está nela
    private val watched = HashMap<String, String>()               // grupo -> assinatura da lista de membros já enviada
    private var hereGroup = ""; private var hereRoom = ""

    fun roomKey(ch: JSONObject): String = ch.optString("voiceRoomId").ifEmpty { ch.optString("id") }
    fun roomName(ch: JSONObject) = "g-" + roomKey(ch)
    fun who(room: String): List<Who> = synchronized(this) { roster[room] ?: emptyList() }

    /** Começa a observar a presença de voz do grupo (uma vez por lista de membros; o core aceita até 4 grupos). */
    fun watch(g: GroupStore.Group) {
        if (GroupStore.myFp.isEmpty() || g.voiceChannels.isEmpty()) return
        val ms = g.members.filter { it.optString("fp").isNotEmpty() }
        val sig = ms.joinToString(",") { it.optString("fp") + it.optString("name") }
        if (watched[g.id] == sig) return
        if (watched.size >= 4 && !watched.containsKey(g.id)) return
        watched[g.id] = sig
        GroupStore.sender("group.roster.watch", JSONObject().put("group", g.id).put("members", JSONArray(ms.map { JSONObject().put("fp", it.optString("fp")).put("name", it.optString("name")) })))
        if (hereGroup == g.id && hereRoom.isNotEmpty()) here(g.id, hereRoom)
    }
    // ---- ligação com a tela de Grupos (GroupVoiceBridge) ----
    private var pend: Triple<String, String, String>? = null   // (grupo, chave da sala, nome da sala) à espera da permissão do microfone
    private var hostRef: UiHost? = null

    /** Liga os ganchos da [GroupVoiceBridge]: toque na sala entra/sai, ocupantes vêm da presença do core. */
    fun install(host: UiHost) {
        hostRef = host
        GroupVoiceBridge.occupants = { _, ch -> occupantsOf(ch) }
        GroupVoiceBridge.currentChannel = { currentChannelId() }
        GroupVoiceBridge.onVoiceChannelTap = { g, ch -> tap(g, ch) }
        GroupVoiceBridge.connected = true
    }

    private fun chanById(id: String): Pair<GroupStore.Group, JSONObject>? {
        for (g in GroupStore.all()) for (ch in g.voiceChannels) if (ch.optString("id") == id) return g to ch
        return null
    }
    private fun occupantsOf(chId: String): List<String> {
        val (_, ch) = chanById(chId) ?: return emptyList()
        val me = hostRef?.myFp ?: ""
        return who(roomKey(ch)).filter { it.fp != me }.map { it.name }
    }
    private fun currentChannelId(): String? {
        val h = hostRef ?: return null
        if (!h.inRoom) return null
        for (g in GroupStore.all()) for (ch in g.voiceChannels) if (roomName(ch) == h.roomName) return ch.optString("id")
        return null
    }

    /** Toque na sala: entra (pede o microfone se faltar); se já está nela, leva à aba Chamada (mutar, ensurdecer, sair). */
    fun tap(g: GroupStore.Group, ch: JSONObject) {
        val h = hostRef ?: return
        val rn = roomName(ch)
        if (h.inRoom && h.roomName == rn) { h.showCall(); return }
        if (h.inRoom) { h.toast("Você já está em outra sala. Saia dela antes."); return }
        pend = Triple(g.id, roomKey(ch), rn)
        h.joinRoom(rn)
        commitPending()
    }
    /** Se a entrada aconteceu, anuncia a presença e abre a aba Chamada; senão (sem permissão) mantém pendente. */
    private fun commitPending() {
        val h = hostRef ?: return; val p = pend ?: return
        if (!h.inRoom || h.roomName != p.third) return
        pend = null; here(p.first, p.second); h.showCall(); GroupStore.onChange()
    }
    /** O Android respondeu ao pedido do microfone: se foi concedido e havia uma sala esperando, entra agora. */
    fun permissionResult(granted: Boolean) {
        val h = hostRef ?: return; val p = pend ?: return
        if (!granted) { pend = null; h.toast("Sem o microfone não dá para entrar na sala de voz."); return }
        h.joinRoom(p.third); commitPending()
    }
    fun leaveCurrent() { val h = hostRef ?: return; if (h.inRoom) { h.leaveRoom(); GroupStore.onChange() } }

    fun leftRoom() { pend = null; if (hereGroup.isNotEmpty()) here(hereGroup, "") }
    fun forget() { synchronized(this) { roster.clear() }; watched.clear(); hereGroup = ""; hereRoom = "" }

    /** Anuncia (ou tira, com sala vazia) a minha presença na sala de voz do grupo. */
    var now: () -> Long = { System.currentTimeMillis() }   // relÃ³gio (trocÃ¡vel nos testes)
    private var hereAt = 0L; private var otherWasThere = false
    /** Mesma conta em outro aparelho que entrou DEPOIS de mim na sala: este aparelho sai (o PC publicado nÃ£o tem a regra; a presenÃ§a do grupo avisa antes do P2P conectar). */
    const val SAME_ACCOUNT_GRACE_MS = 3000L

    fun here(group: String, room: String) {
        if (room.isNotEmpty() && room != hereRoom) { hereAt = now(); otherWasThere = who(room).any { it.fp == (hostRef?.myFp ?: "") } }
        hereGroup = if (room.isEmpty()) "" else group; hereRoom = room
        GroupStore.sender("group.roster.here", JSONObject().put("group", group).put("room", room).put("live", false))
    }

    /** Eventos do core; true se era do assunto. */
    fun onEvent(e: JSONObject): Boolean {
        if (e.optString("ev") != "group.roster") return false
        val room = e.optString("room"); if (room.isEmpty()) return true
        val a = e.optJSONArray("members")
        val l = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.filter { it.optString("name").isNotEmpty() }.map { Who(it.optString("fp"), it.optString("name"), it.optBoolean("live")) }
        synchronized(this) { if (l.isEmpty()) roster.remove(room) else roster[room] = l }
        val h = hostRef
        // o core nÃ£o conta a minha prÃ³pria sessÃ£o: meu fp na sala = outro aparelho da mesma conta
        if (h != null && h.inRoom && hereRoom == room && !otherWasThere && h.myFp.isNotEmpty() && l.any { it.fp == h.myFp } && now() - hereAt > SAME_ACCOUNT_GRACE_MS) {
            h.leaveRoom(); h.toast("Sua conta entrou nesta sala em outro aparelho. VocÃª saiu daqui.")
        }
        GroupStore.onChange()
        return true
    }
}

object GroupVoicePanel {
    /** Acrescenta a seção "Canais de voz" a [col]. `host.showCall()` leva à aba Chamada depois de entrar. */
    fun addTo(col: LinearLayout, host: UiHost, g: GroupStore.Group) {
        val c = host.activity
        val vs = g.voiceChannels
        if (vs.isEmpty()) return
        GroupVoice.watch(g)
        col.addView(c.sectionTitle("Canais de voz"))
        for (ch in vs) {
            val key = GroupVoice.roomKey(ch); val rn = GroupVoice.roomName(ch)
            val here = host.inRoom && host.roomName == rn
            val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); background = c.glass(16f) }
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(c.label("🔊  " + ch.optString("name"), 16f, Brand.INK, medium = true), LinearLayout.LayoutParams(0, -2, 1f))
            val btn = if (here) c.glassButton("Sair", radius = 14f, textColor = 0xFFFF6B6B.toInt()) { host.leaveRoom(); GroupStore.onChange() }
            else c.primaryButton("Entrar") {
                if (host.inRoom && host.roomName != rn) { host.toast("Você já está em outra sala. Saia dela antes."); return@primaryButton }
                host.joinRoom(rn); if (host.inRoom) { GroupVoice.here(g.id, key); host.showCall() }
            }
            row.addView(btn, LinearLayout.LayoutParams(-2, c.dp(44)))
            box.addView(row)
            val w = GroupVoice.who(key).filter { it.fp != host.myFp }
            val names = (if (here) listOf(host.myName + " (você)") else emptyList()) + w.map { it.name }
            box.addView(c.label(if (names.isEmpty()) "Ninguém na sala" else names.joinToString(", "), 13f, if (names.isEmpty()) Brand.DIM else Brand.ONLINE).apply { setPadding(0, c.dp(6), 0, 0) })
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) })
        }
    }
}
