package app.briks.mobile.ui

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import app.briks.mobile.Core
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
        Core.send("group.roster.watch", JSONObject().put("group", g.id).put("members", JSONArray(ms.map { JSONObject().put("fp", it.optString("fp")).put("name", it.optString("name")) })))
        if (hereGroup == g.id && hereRoom.isNotEmpty()) here(g.id, hereRoom)
    }
    fun leftRoom() { if (hereGroup.isNotEmpty()) here(hereGroup, "") }
    fun forget() { synchronized(this) { roster.clear() }; watched.clear(); hereGroup = ""; hereRoom = "" }

    /** Anuncia (ou tira, com sala vazia) a minha presença na sala de voz do grupo. */
    fun here(group: String, room: String) {
        hereGroup = if (room.isEmpty()) "" else group; hereRoom = room
        Core.send("group.roster.here", JSONObject().put("group", group).put("room", room).put("live", false))
    }

    /** Eventos do core; true se era do assunto. */
    fun onEvent(e: JSONObject): Boolean {
        if (e.optString("ev") != "group.roster") return false
        val room = e.optString("room"); if (room.isEmpty()) return true
        val a = e.optJSONArray("members")
        val l = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.filter { it.optString("name").isNotEmpty() }.map { Who(it.optString("fp"), it.optString("name"), it.optBoolean("live")) }
        synchronized(this) { if (l.isEmpty()) roster.remove(room) else roster[room] = l }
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
