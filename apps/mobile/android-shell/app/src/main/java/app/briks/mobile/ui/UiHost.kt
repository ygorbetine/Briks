package app.briks.mobile.ui

import android.app.Activity
import org.json.JSONObject

/** Amigo como o core o entrega em "friends.list" (user_id, nick, display_name, avatar_url, fingerprint…). */
class Friend(val json: JSONObject, var online: Boolean = false) {
    /** Online só pelo celular (nenhum desktop com batimento): o app mostra o ícone de celular junto à bolinha. O desktop sempre sobrepõe o celular. */
    var mobile = false
    private fun s(k: String) = if (json.isNull(k)) "" else json.optString(k, "")
    val userId get() = s("user_id")
    val nick get() = s("nick")
    val name get() = s("display_name").ifEmpty { nick.ifEmpty { "Amigo" } }
    val fp get() = s("fingerprint")
    /** Foto do Briks (arquivo no cache do core, de "friends.photos") tem prioridade sobre a foto do provedor de login. */
    var photoPath = ""
    val avatarUrl get() = photoPath.ifEmpty { s("avatar_url") }
    val statusText get() = s("status")
    /** Chave pública (JWK P-256) como o core assina nos grupos; null se o servidor ainda não entregou. */
    val jwk: JSONObject? get() = json.optJSONObject("public_key")?.let { k ->
        val x = k.optString("x"); val y = k.optString("y")
        if (x.isNotEmpty() && y.isNotEmpty()) JSONObject().put("kty", "EC").put("crv", "P-256").put("x", x).put("y", y) else null
    }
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
    /** @usuario escolhido no Briks (sem o "@"). */
    val myNick: String
    val myStatus: String
    val myAvatarUrl: String
    val friends: List<Friend>
    fun messages(fp: String): List<Msg>
    val status: String
    val netMode: String          // "p2p" ou "sfu"
    val sfuConfigured: Boolean
    val inRoom: Boolean
    val activeMode: String       // modo em uso na sala ("" até conectar)
    val roomName: String
    /** Nome para mostrar da sala: "Grupo · Canal" nas salas de grupo, senão o próprio nome. */
    val roomLabel: String get() = roomName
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
    /** Leva à aba Chamada (depois de entrar numa sala de voz de um grupo). */
    fun showCall() {}
    fun leaveRoom()
    fun setMic(on: Boolean)
    fun setDeaf(on: Boolean)
    fun logout()
    /** Aparelhos ligados à conta (computadores e celulares): pede a lista ao core (no máximo 1 vez por minuto) e revoga um. */
    fun loadDevices() {}
    fun revokeDevice(peer: String) {}
    /** Perfil (mesmo da conta no desktop): nome e @usuario vão para a conta; foto vem da galeria/câmera; status é local + enviado aos amigos na sala. */
    fun saveName(name: String)
    fun saveNick(nick: String)
    fun pickPhoto(camera: Boolean)
    fun resetPhoto()
    fun saveStatus(text: String)
    fun toast(msg: String)
    /** Aparência mudou (Themes.prefs já atualizado): salvar, sincronizar e remontar as telas. */
    fun themeChanged()
}
