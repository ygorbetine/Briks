package app.briks.mobile.ui

import org.json.JSONObject

/**
 * Ponto de integração da VOZ dos canais do grupo (a mobile-sfu liga aqui, em ui/GroupVoicePanel.kt).
 * A tela de Grupos lista os canais de voz do snapshot (id + nome) e chama estes ganchos; sem ninguém ligado, só avisa.
 */
object GroupVoiceBridge {
    /** Toque em um canal de voz: entrar/sair. `channel` é o objeto do snapshot (id, name, kind="voice", voiceRoomId se houver). */
    @Volatile var onVoiceChannelTap: (GroupStore.Group, JSONObject) -> Unit = { _, _ -> }
    /** Quem está dentro do canal agora (nomes), para mostrar na lista. */
    @Volatile var occupants: (groupId: String, channelId: String) -> List<String> = { _, _ -> emptyList() }
    /** Canal de voz em que o usuário está, se houver (id do canal). */
    @Volatile var currentChannel: () -> String? = { null }
    /** Se alguém ligou a voz, a tela deixa de avisar "em breve". */
    @Volatile var connected = false

    /** Canais de voz do grupo como (id, nome), na mesma ordem do desktop. */
    fun voiceChannels(g: GroupStore.Group): List<Pair<String, String>> = g.voiceChannels.map { it.optString("id") to it.optString("name") }
}
