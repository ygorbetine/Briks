package app.briks.mobile.ui

import android.app.Activity
import org.json.JSONObject

/** Amigo como o core o entrega em "friends.list" (user_id, nick, display_name, avatar_url, fingerprint…). */
class Friend(val json: JSONObject, var online: Boolean = false) {
    private fun s(k: String) = if (json.isNull(k)) "" else json.optString(k, "")
    val userId get() = s("user_id")
    val nick get() = s("nick")
    val name get() = s("display_name").ifEmpty { nick.ifEmpty { "Amigo" } }
    val fp get() = s("fingerprint")
    val avatarUrl get() = s("avatar_url")
    val statusText get() = s("status")
}

class Msg(val mine: Boolean, val author: String, val text: String, val at: Long = System.currentTimeMillis())

/** Participante da sala de voz (eventos "peer", "peer.info", "peer.state" e "speaking" do core). */
class Peer(val id: String) {
    var name = ""; var fp = ""; var state = ""
    var micOff = false; var deaf = false; var level = 0f
}

/**
 * O que a interface precisa saber e pedir. A MainActivity implementa: o estado e os envios ao Core continuam lá;
 * as telas em ui/ só desenham e chamam estas ações.
 */
interface UiHost {
    val activity: Activity
    val myName: String
    val myFp: String
    val myAvatarUrl: String
    val friends: List<Friend>
    fun messages(fp: String): List<Msg>
    val status: String
    val netMode: String          // "p2p" ou "sfu"
    val sfuConfigured: Boolean
    val inRoom: Boolean
    val activeMode: String       // modo em uso na sala ("" até conectar)
    val roomName: String
    val peers: List<Peer>
    val myLevel: Float
    val micOn: Boolean
    val deaf: Boolean
    val log: List<String>
    val versionName: String

    fun openChat(f: Friend)
    fun closeChat()
    fun sendMessage(fp: String, text: String)
    fun setNetMode(mode: String)
    fun joinRoom(room: String)
    fun leaveRoom()
    fun setMic(on: Boolean)
    fun setDeaf(on: Boolean)
    fun logout()
    /** Aparência mudou (Themes.prefs já atualizado): salvar, sincronizar e remontar as telas. */
    fun themeChanged()
}
