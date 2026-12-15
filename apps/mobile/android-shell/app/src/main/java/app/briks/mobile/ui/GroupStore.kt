package app.briks.mobile.ui

import android.content.Context
import app.briks.mobile.Core
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Mensagem de um canal de texto do grupo. `fp` é a impressão digital do autor (a tela decide se é "minha"). */
class GMsg(val id: String, val fp: String, val author: String, val text: String, val at: Long)

/**
 * Grupos da conta neste aparelho. Chegam do PC pela sincronização de conta (`sync.apply kind:group`, o core já conferiu assinatura e
 * autoridade) ou por convite (`group.verify`); as mensagens chegam em tempo real por `group.chat` (canal do grupo, mesmo caminho em P2P e SFU)
 * e as antigas por `sync.apply kind:message` (peer_fp "g:<grupo>"). O core guarda o espelho, mas só avisa o que é novo: por isso o app mantém a própria cópia em disco.
 */
object GroupStore {
    class Group(var snap: JSONObject) {
        val id get() = snap.optString("group_id")
        val name get() = snap.optString("name").ifEmpty { "Grupo" }
        val ownerFp get() = snap.optString("owner_fp")
        val members: List<JSONObject> get() = snap.optJSONArray("members").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) } }
        val channels: List<JSONObject> get() = snap.optJSONArray("channels").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) } }
        val textChannels get() = channels.filter { it.optString("kind") != "voice" }
        val voiceChannels get() = channels.filter { it.optString("kind") == "voice" }
        fun member(fp: String) = members.firstOrNull { it.optString("fp") == fp }
        val isOwner get() = ownerFp.isNotEmpty() && ownerFp == myFp
        /** Dono ou administrador: as mesmas permissões do PC (convidar, expulsar, mudar o grupo). */
        val canModerate get() = isOwner || (myFp.isNotEmpty() && member(myFp)?.optBoolean("admin") == true)
        /** Mesmas regras do PC: só o dono muda cargos; moderador expulsa quem não é o dono nem outro administrador (o dono expulsa administradores). */
        fun canChangeRole(fp: String) = isOwner && fp != ownerFp && fp != myFp
        fun canKick(fp: String) = canModerate && fp != ownerFp && fp != myFp && (isOwner || member(fp)?.optBoolean("admin") != true)
    }

    /** Envio ao core; os testes no PC trocam por um que não faz nada. */
    @Volatile var sender: (String, JSONObject) -> Unit = { c, j -> Core.send(c, j) }
    private fun send(cmd: String, j: JSONObject) = sender(cmd, j)

    private val groups = LinkedHashMap<String, Group>()
    private val msgs = HashMap<String, MutableList<GMsg>>()
    private var dir: File? = null
    @Volatile var myFp = ""
    var watching = false
    // ----- alterações do grupo (cargos, expulsão, convite): o core assina o novo snapshot e ele sobe pela sincronização de conta,
    // que é o mesmo caminho que o PC usa. O PC (e quem estiver online) aceita se a assinatura e a autoridade conferem.
    class Invite(val groupId: String, val fp: String, val name: String) { var longCode = "" }
    private class PendingSign(val groupId: String, val notice: String, val invite: Invite? = null)
    @Volatile private var pendingSign: PendingSign? = null
    @Volatile private var pendingInvite: Invite? = null
    /** Convite a amigo pronto: (convite, código curto ou longo). A tela manda pela conversa direta. */
    @Volatile var onFriendInvite: (Invite, String) -> Unit = { _, _ -> }
    private fun imgFile(gid: String) = File(dir ?: File("."), "grp-" + gid.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64) + ".jpg")
    /** Foto do grupo vinda do PC (miniatura sincronizada); "" se o PC não tem imagem. */
    fun imagePath(gid: String): String = imgFile(gid).takeIf { dir != null && it.exists() }?.absolutePath ?: ""
    fun editMembers(g: Group, notice: String, invite: Invite? = null, change: (MutableList<JSONObject>) -> Unit) {
        if (!g.canModerate) { onNotice("Só o dono e os administradores mudam o grupo."); return }
        val list = g.members.map { JSONObject(it.toString()) }.toMutableList()
        change(list)
        val s = JSONObject(g.snap.toString())
        s.put("members", JSONArray(list)); s.put("version", g.snap.optLong("version") + 1); s.put("signature", ""); s.put("signer_fp", "")
        pendingSign = PendingSign(g.id, notice, invite)
        send("group.sign", JSONObject().put("snapshot", s))
    }
    /** Promove ou rebaixa (só o dono). O administrador precisa da chave pública: vem do amigo; sem ela o core recusa. */
    fun setAdmin(g: Group, fp: String, on: Boolean, jwk: JSONObject?) {
        if (!g.canChangeRole(fp)) { onNotice("Só o dono muda os cargos."); return }
        if (on && jwk == null) { onNotice("Ainda não tenho a chave dessa pessoa. Ela precisa ser sua amiga e abrir o Briks uma vez."); return }
        editMembers(g, if (on) "Agora administrador." else "Não é mais administrador.") { l ->
            val i = l.indexOfFirst { it.optString("fp") == fp }; if (i < 0) return@editMembers
            l[i].put("admin", on); if (on) l[i].put("jwk", jwk) else l[i].remove("jwk")
        }
    }
    fun kick(g: Group, fp: String) {
        if (!g.canKick(fp)) { onNotice("Você não pode expulsar essa pessoa."); return }
        editMembers(g, "Membro expulso.") { l -> l.removeAll { it.optString("fp") == fp } }
    }
    /** Convida um amigo: entra na lista do grupo (se ainda não está), o core assina, e o código curto vai para ele pela conversa direta. */
    fun inviteFriend(g: Group, fp: String, name: String, jwk: JSONObject?) {
        if (!g.canModerate) { onNotice("Só o dono e os administradores podem convidar."); return }
        val inv = Invite(g.id, fp, name)
        if (g.member(fp) != null) { pendingInvite = inv; send("group.code", JSONObject().put("snapshot", g.snap)); return }
        editMembers(g, "", inv) { l -> l.add(JSONObject().put("fp", fp).put("name", name).put("admin", false)) }
    }
    private fun requestShort(inv: Invite, longCode: String) { inv.longCode = longCode; pendingInvite = inv; send("group.invite.short", JSONObject().put("package", longCode)) }
    /** A tela se registra aqui; chamado na thread do IPC (a tela passa para a thread principal). */
    @Volatile var onChange: () -> Unit = {}
    /** Aviso curto para o usuário (resultado de entrar por convite, sair...). */
    @Volatile var onNotice: (String) -> Unit = {}

    @Synchronized fun all(): List<Group> = groups.values.sortedBy { it.name.lowercase() }
    @Synchronized fun get(id: String): Group? = groups[id]
    @Synchronized fun messages(channel: String): List<GMsg> = msgs[channel]?.toList() ?: emptyList()

    // ----- não lidas por canal (mensagens de outras pessoas depois da última vez que o canal foi aberto)
    private val lastRead = HashMap<String, Long>()
    @Synchronized fun unread(channel: String): Int { val t = lastRead[channel] ?: 0L; return msgs[channel]?.count { it.at > t && it.fp != myFp } ?: 0 }
    @Synchronized fun unread(g: Group): Int = g.textChannels.sumOf { unread(it.optString("id")) }
    @Synchronized fun markRead(channel: String) {
        val last = msgs[channel]?.lastOrNull()?.at ?: return
        if ((lastRead[channel] ?: 0L) >= last) return
        lastRead[channel] = last; try { File(dir ?: return, "groups-read.json").writeText(JSONObject(lastRead as Map<*, *>).toString()) } catch (_: Exception) {}
    }

    fun init(ctx: Context) {
        if (dir != null) return
        dir = ctx.filesDir
        try { File(dir, "groups.json").takeIf { it.exists() }?.readText()?.let { t -> val a = JSONArray(t); for (i in 0 until a.length()) { val g = Group(a.getJSONObject(i)); if (g.id.isNotEmpty()) groups[g.id] = g } } } catch (_: Exception) {}
        try { File(dir, "groups-read.json").takeIf { it.exists() }?.readText()?.let { t -> val o = JSONObject(t); for (k in o.keys()) lastRead[k] = o.getLong(k) } } catch (_: Exception) {}
        try { File(dir, "groups-msgs.json").takeIf { it.exists() }?.readText()?.let { t -> val o = JSONObject(t); for (ch in o.keys()) { val a = o.getJSONArray(ch); msgs[ch] = (0 until a.length()).map { val m = a.getJSONObject(it); GMsg(m.optString("id"), m.optString("fp"), m.optString("author"), m.optString("text"), m.optLong("at")) }.toMutableList() } } } catch (_: Exception) {}
    }

    @Synchronized private fun saveGroups() { try { File(dir ?: return, "groups.json").writeText(JSONArray(groups.values.map { it.snap }).toString()) } catch (_: Exception) {} }
    @Synchronized private fun saveMsgs() { try { val o = JSONObject(); for ((k, v) in msgs) o.put(k, JSONArray(v.takeLast(300).map { JSONObject().put("id", it.id).put("fp", it.fp).put("author", it.author).put("text", it.text).put("at", it.at) })); File(dir ?: return, "groups-msgs.json").writeText(o.toString()) } catch (_: Exception) {} }

    /** Conta trocada ou saiu: nada de grupo do usuário anterior. */
    @Synchronized fun clear() { for (g in groups.values) send("group.chat.unwatch", JSONObject().put("group", g.id)); groups.clear(); msgs.clear(); lastRead.clear(); watching = false; saveGroups(); saveMsgs() }

    fun watch(g: Group) {
        if (myFp.isEmpty()) return
        send("group.chat.watch", JSONObject().put("group", g.id).put("members", JSONArray(g.members.map { it.optString("fp") })))
    }
    fun watchAll() { if (myFp.isEmpty()) return; watching = true; all().take(8).forEach { watch(it) } }

    @Synchronized fun addMessage(channel: String, m: GMsg): Boolean {
        val l = msgs.getOrPut(channel) { mutableListOf() }
        if (l.any { it.id == m.id }) return false
        l.add(m); l.sortBy { it.at }; saveMsgs(); return true
    }

    fun sendText(g: Group, channel: String, text: String) {
        val id = java.util.UUID.randomUUID().toString()
        addMessage(channel, GMsg(id, myFp, "", text, System.currentTimeMillis()))
        send("group.chat.send", JSONObject().put("group", g.id).put("channel", channel).put("id", id).put("text", text))
        onChange()
    }

    fun leave(g: Group) {
        send("sync.group.delete", JSONObject().put("group_id", g.id)); send("group.chat.unwatch", JSONObject().put("group", g.id))
        synchronized(this) { groups.remove(g.id); g.channels.forEach { msgs.remove(it.optString("id")) }; saveGroups(); saveMsgs() }
        onChange()
    }

    /** Entrar com o código de convite (`briks-grp1.…`): o core confere assinatura e se o convite é para este aparelho. */
    fun join(code: String) { send("group.verify", JSONObject().put("code", code.trim()).put("tag", "join")) }
    fun requestCode(g: Group) { send("group.code", JSONObject().put("snapshot", g.snap)) }
    @Volatile var onCode: (String, String) -> Unit = { _, _ -> }

    private fun accept(snap: JSONObject, announce: Boolean) {
        val g = Group(snap); if (g.id.isEmpty()) return
        val isNew = synchronized(this) { val n = !groups.containsKey(g.id); groups[g.id] = g; saveGroups(); n }
        if (watching || myFp.isNotEmpty()) watch(g)
        if (announce) onNotice(if (isNew) "Você entrou em ${g.name}." else "${g.name} foi atualizado.")
        onChange()
    }

    /** Devolve true se o evento era do assunto grupos. */
    fun onEvent(e: JSONObject): Boolean {
        if (IdentityAdopt.onEvent(e)) { onChange(); return true }
        when (e.optString("ev")) {
            "session.ready" -> { myFp = e.optString("fingerprint"); watchAll(); onChange(); return true }
            "sync.apply" -> when (e.optString("kind")) {
                "group" -> { e.optJSONObject("snapshot")?.let { accept(it, false) }; return true }
                "state" -> {
                    val k = e.optString("key"); if (!k.startsWith("gimg:")) return false
                    val gid = k.removePrefix("gimg:"); val b = e.optJSONObject("value")?.optString("j").orEmpty()
                    try { if (b.isEmpty()) imgFile(gid).delete() else if (dir != null) imgFile(gid).writeBytes(android.util.Base64.decode(b, android.util.Base64.DEFAULT)) } catch (_: Exception) {}
                    onChange(); return true
                }
                "group_removed" -> { val id = e.optString("group_id"); synchronized(this) { groups.remove(id); saveGroups() }; send("group.chat.unwatch", JSONObject().put("group", id)); onChange(); return true }
                "message" -> {
                    if (!e.optString("peer_fp").startsWith("g:")) return false
                    val m = e.optJSONObject("message") ?: return true
                    if (addMessage(e.optString("channel_id"), GMsg(m.optString("id"), m.optString("authorPeerId"), m.optString("author"), m.optString("content"), m.optLong("timestamp")))) onChange()
                    return true
                }
            }
            "group.chat" -> { if (addMessage(e.optString("channel"), GMsg(e.optString("id"), e.optString("from_fp"), e.optString("author"), e.optString("content"), e.optLong("ts")))) onChange(); return true }
            "group.invite.short" -> {
                val pi = pendingInvite ?: return false; pendingInvite = null
                if (e.optBoolean("ok")) onFriendInvite(pi, e.optString("code"))
                else { onNotice("Código curto indisponível agora. Copiei o convite completo: cole numa mensagem para ${pi.name}."); onCode(pi.groupId, pi.longCode) }
                return true
            }
            "group.chat.sent" -> { if (!e.optBoolean("ok", true)) onNotice("Mensagem do grupo não enviada: ${e.optString("message").ifEmpty { "sem conexão" }}"); return true }
            "group.result" -> {
                when (e.optString("op")) {
                    "verify" -> if (e.optString("tag") == "join") {
                        if (!e.optBoolean("ok")) { onNotice(e.optString("message").ifEmpty { "Convite inválido." }); return true }
                        val sn = e.optJSONObject("snapshot") ?: return true
                        if (e.optString("decision") == "removed") { onNotice("Esse convite remove você do grupo."); return true }
                        accept(sn, true); send("sync.group.put", JSONObject().put("snapshot", sn)); return true
                    }
                    "code" -> {
                        val pi = pendingInvite
                        if (pi != null && pi.groupId == e.optString("group_id")) { if (e.optBoolean("ok")) requestShort(pi, e.optString("code")) else { pendingInvite = null; onNotice(e.optString("message").ifEmpty { "Não foi possível gerar o convite." }) }; return true }
                        if (e.optBoolean("ok")) onCode(e.optString("group_id"), e.optString("code")) else onNotice(e.optString("message").ifEmpty { "Não foi possível gerar o convite." }); return true
                    }
                    "sign" -> {
                        val ps = pendingSign ?: return false
                        if (ps.groupId != e.optString("group_id")) return false
                        pendingSign = null
                        if (!e.optBoolean("ok")) { onNotice(e.optString("message").ifEmpty { "Não foi possível alterar o grupo." }); return true }
                        val sn = e.optJSONObject("snapshot") ?: return true
                        accept(sn, false); send("sync.group.put", JSONObject().put("snapshot", sn)); send("sync.run", JSONObject())
                        if (ps.notice.isNotEmpty()) onNotice(ps.notice)
                        ps.invite?.let { requestShort(it, e.optString("code")) }
                        return true
                    }
                }
            }
        }
        return false
    }
}
