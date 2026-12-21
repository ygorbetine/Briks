package app.briks.mobile

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import app.briks.mobile.ui.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * App: login, amigos, chat direto (DM), sala de voz e ajustes, tudo pelo briks-core via IPC JSON.
 * A aparência vive no pacote ui/ (AppShell e telas); aqui ficam o estado, os eventos do core e os envios (UiHost).
 */
class MainActivity : Activity(), UiHost {
    private lateinit var root: FrameLayout
    private var myNameV = "Você"
    private var myFpV = ""
    private var myAvatar = ""
    private var myAvatarFile = ""
    private var myNickV = ""
    private val friendPhotos = HashMap<String, String>()      // user_id -> arquivo no cache do core
    private var signedIn = false
    private var friendList = listOf<Friend>()
    private val onlineMap = HashMap<String, Boolean>()          // user_id -> online (evento presence.list)
    private val mobileMap = HashMap<String, Boolean>()          // user_id -> online só pelo celular (campo "device" do presence.list; o desktop sobrepõe)
    private val chats = HashMap<String, MutableList<Msg>>()
    private var statusView: TextView? = null
    private var inRoomV = false
    private var statusV = "Iniciando o core…"
    private val logQ = ArrayDeque<String>()
    private var shell: AppShell? = null
    private val peerMap = LinkedHashMap<String, Peer>()
    private var micV = true
    private var deafV = false
    private var myLevelV = 0f
    private var screen = "login"
    private var loginMsg = ""
    private var sessionSent = false
    // Modo de rede da chamada: "p2p" (Direto) ou "sfu" (Servidor). Padrão P2P; o core guarda a escolha em net-mode.json.
    private var netModeV = "p2p"
    private var sfuConfiguredV = true
    private var joinRoomName: String? = null
    private var joinRetried = false
    private var activeModeV = ""
    private val mainH = android.os.Handler(android.os.Looper.getMainLooper())
    private var loops = 0
    // Presença (0015): este aparelho bate como "mobile" com id próprio; o servidor soma os aparelhos (PC online vence, e cair um não derruba o outro).
    // O batimento (a cada ~60 s, TTL de 2 min no servidor) devolve a lista dos amigos. O "hello" P2P (a cada ~2 min) cobre servidor sem a 0015.
    private val presenceDeviceId: String get() {
        val p = getSharedPreferences("briks_ui", MODE_PRIVATE)
        return p.getString("presence_device_id", null) ?: ("m-" + java.util.UUID.randomUUID().toString().take(12)).also { p.edit().putString("presence_device_id", it).apply() }
    }
    /** Nome do aparelho na lista da conta: "Samsung SM-S731B" (fabricante + modelo, sem repetir o fabricante). */
    private fun deviceLabel(): String {
        val man = android.os.Build.MANUFACTURER.orEmpty().trim(); val mod = android.os.Build.MODEL.orEmpty().trim()
        val m = if (mod.startsWith(man, ignoreCase = true)) mod else "$man $mod"
        return m.trim().replaceFirstChar { it.uppercase() }
    }
    private fun presenceBeat() { if (signedIn && !demo) Core.send("presence.beat", JSONObject().put("invisible", false).put("device", "mobile").put("device_id", presenceDeviceId)) }
    private fun presenceHello(kind: String) {
        if (!signedIn || demo || friendList.isEmpty()) return
        val ids = JSONArray(); friendList.forEach { if (it.userId.isNotEmpty()) ids.put(it.userId) }
        Core.send("presence.hello", JSONObject().put("kind", kind).put("ack", false).put("device", "mobile").put("friends", ids))
    }
    private val presenceLoop = object : Runnable { override fun run() {
        if (signedIn && !demo) {
            val n = ++loops
            if (n % 3 == 1) presenceBeat() else if (screen == "home") Core.send("presence.friends")
            if (n % 3 == 0 && screen == "home") Core.send("friends.list")
            if (n % 6 == 1) presenceHello("hi")
        }
        mainH.postDelayed(this, 20000)
    } }

    /** Último perfil e lista de amigos guardados no aparelho: a abertura mostra isso enquanto o core restaura a sessão. */
    private fun restoreSession(): Boolean {
        val s = SessionCache.load(this) ?: return false
        myNameV = s.name; myNickV = s.nick; myAvatar = s.avatar
        myAvatarFile = s.avatarFile; friendPhotos.putAll(s.photos)
        friendList = (0 until s.friends.length()).map { Friend(s.friends.getJSONObject(it)).also { f -> f.photoPath = friendPhotos[f.userId] ?: "" } }
        return true
    }

    // ---- UiHost (leitura)
    override val activity: Activity get() = this
    override val myName get() = myNameV
    override val myFp get() = myFpV
    override val myAvatarUrl get() = myAvatarFile.ifEmpty { myAvatar }
    override val myNick get() = myNickV
    override val myStatus get() = getSharedPreferences("briks_ui", MODE_PRIVATE).getString("status", "") ?: ""
    override val friends get() = friendList
    override fun messages(fp: String): List<Msg> = chats[fp] ?: emptyList()
    override val status get() = statusV
    override val netMode get() = netModeV
    override val sfuConfigured get() = sfuConfiguredV
    override val inRoom get() = inRoomV
    override val activeMode get() = activeModeV
    override val roomName get() = joinRoomName ?: ""
    override val roomLabel get() = joinRoomName?.let { if (it.startsWith("g-")) groupRoomLabel(it) else it } ?: ""
    override val peers: List<Peer> get() = peerMap.values.toList()
    override val myLevel get() = myLevelV
    override val micOn get() = micV
    override val deaf get() = deafV
    override val log: List<String> get() = logQ.toList()
    override val versionName: String get() = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    // ---- UiHost (ações: os envios ao Core)
    override fun openChat(f: Friend) { if (f.fp.isNotEmpty()) Core.send("dm.open", JSONObject().put("fp", f.fp).put("user_id", f.userId)); screen = "chat" }
    override fun closeChat() { shell?.chatFp?.let { Core.send("dm.close", JSONObject().put("fp", it)) }; screen = "home" }
    override fun sendMessage(fp: String, text: String) {
        if (fp.isEmpty()) return
        Core.send("chat.send", JSONObject().put("to_fp", fp).put("text", text).put("id", UUID.randomUUID().toString()))
        chats.getOrPut(fp) { mutableListOf() }.add(Msg(true, myNameV, text))
    }
    override fun setNetMode(mode: String) {
        if (inRoomV) { statusV = "Saia da sala para trocar o modo de rede"; shell?.onStatus(); return }
        netModeV = mode; Core.send("net.mode.set", JSONObject().put("mode", mode))
        statusV = if (mode == "sfu" && !sfuConfiguredV) "Servidor de chamadas não configurado neste app: a chamada cairá para o modo Direto (P2P)" else "Modo de rede: ${if (mode == "sfu") "Servidor (SFU)" else "Direto (P2P)"}"
        shell?.onNet(); shell?.onStatus()
    }
    override fun joinRoom(room: String) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); statusV = "Permita o microfone para entrar na sala."; return }
        joinRoomName = room; joinRetried = false; peerMap.clear()
        Core.send("room.join", JSONObject().put("namespace", "room").put("room", room).put("net", netModeV).put("pref", 0))
        if (!micV) Core.send("mic.set", JSONObject().put("on", false))
        if (deafV) Core.send("deafen.set", JSONObject().put("on", true))
        app.briks.mobile.stream.StreamHub.onRoom(true)
        app.briks.mobile.call.CallService.start(this, if (room.startsWith("g-")) groupRoomLabel(room) else room)
        inRoomV = true; statusV = "Entrando na sala $room (${if (netModeV == "sfu") "Servidor" else "Direto"})…"
    }
    override fun showCall() { shell?.showTab("call") }
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 1) app.briks.mobile.ui.GroupVoice.permissionResult(res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED)
    }
    override fun leaveRoom() { app.briks.mobile.call.CallService.stop(this); app.briks.mobile.ui.GroupVoice.leftRoom(); app.briks.mobile.stream.ScreenShareService.stop(this); app.briks.mobile.stream.StreamHub.onRoom(false); Core.send("room.leave"); inRoomV = false; activeModeV = ""; peerMap.clear(); statusV = "Fora da chamada" }
    override fun setMic(on: Boolean) { micV = on; Core.send("mic.set", JSONObject().put("on", on)); updatePip(); app.briks.mobile.call.CallService.refresh(this) }
    /** "Grupo · canal" para a notificação da chamada. */
    private fun groupRoomLabel(room: String): String { for (g in app.briks.mobile.ui.GroupStore.all()) for (c in g.voiceChannels) if (app.briks.mobile.ui.GroupVoice.roomName(c) == room) return g.name + " · " + c.optString("name"); return room }
    override fun setDeaf(on: Boolean) { deafV = on; Core.send("deafen.set", JSONObject().put("on", on)) }
    override fun themeChanged() {
        Themes.save(this); Themes.apply(this); root.setBackgroundColor(Brand.NIGHT)
        if (signedIn) Core.send("sync.state.put", JSONObject().put("key", "theme").put("value", Themes.toJson()).put("rev", Themes.prefs.rev))
        val restore = shell?.let { it.sub ?: it.tab }
        if (screen != "login") rebuildShell(restore) else show("login")
    }

    private fun rebuildShell(restore: String?) {
        val keepChat = shell?.chatFp
        root.removeAllViews()
        val sh = AppShell(this, restore); shell = sh; root.addView(sh.view, FrameLayout.LayoutParams(-1, -1))
        if (keepChat != null) friendList.firstOrNull { it.fp == keepChat }?.let { sh.openChat(it) }
    }

    override fun onConfigurationChanged(n: android.content.res.Configuration) {
        super.onConfigurationChanged(n)
        if (Themes.prefs.mode == "auto") { Themes.apply(this); root.setBackgroundColor(Brand.NIGHT); if (screen != "login") rebuildShell(shell?.let { it.sub ?: it.tab }) else show("login") }
    }

    override fun saveName(name: String) { if (name.isNotBlank()) Core.send("account.name", JSONObject().put("name", name.trim())) }
    override fun saveNick(nick: String) { Core.send("account.nick", JSONObject().put("nick", nick.trim().removePrefix("@"))) }
    override fun resetPhoto() { Core.send("account.photo_reset") }
    override fun saveStatus(text: String) {
        val t = text.trim().take(64)
        getSharedPreferences("briks_ui", MODE_PRIVATE).edit().putString("status", t).apply()
        Core.send("profile.set", JSONObject().put("status", t).put("presence", ""))   // vai aos amigos que estiverem na sala (o desktop guarda o status só no aparelho)
    }
    override fun toast(msg: String) { android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show() }

    private var cameraUri: android.net.Uri? = null
    override fun pickPhoto(camera: Boolean) {
        try {
            if (camera && android.os.Build.VERSION.SDK_INT >= 29) {
                val cv = android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "briks-perfil.jpg"); put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg") }
                cameraUri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, cameraUri), 71)
            } else startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 70)
        } catch (e: Exception) { toast("Não consegui abrir a ${if (camera) "câmera" else "galeria"}.") }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (AttachKit.onResult(this, req, res, data)) return   // anexos da conversa (ui/Attach.kt)
        if (res != RESULT_OK || (req != 70 && req != 71)) { if (req == 71) cameraUri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) {} }; return }
        val uri = if (req == 71) cameraUri else data?.data
        if (uri == null) return
        Thread {
            try {
                val f = java.io.File(cacheDir, "perfil-novo.img")
                contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                if (req == 71) try { contentResolver.delete(uri, null, null) } catch (_: Exception) {}   // a foto da câmera não fica na galeria
                Core.send("account.photo", JSONObject().put("path", f.absolutePath))
            } catch (e: Exception) { runOnUiThread { toast("Não consegui ler a imagem.") } }
        }.start()
    }

    private fun presenceBye() { if (signedIn && !demo) { presenceHello("bye"); Core.send("presence.clear", JSONObject().put("device", "mobile").put("device_id", presenceDeviceId)) } }
    override fun loadDevices() {
        if (!signedIn || demo) return
        val now = System.currentTimeMillis()
        if (now - DevicesState.askedAt > 60000) { DevicesState.askedAt = now; Core.send("account.devices") }
    }
    override fun revokeDevice(peer: String) { Core.send("account.device_revoke", JSONObject().put("peer_id", peer)) }
    override fun logout() { GroupStore.clear(); DevicesState.have = false; DevicesState.list = emptyList(); DevicesState.askedAt = 0; presenceBye(); Core.send("account.logout"); SessionCache.clear(this); signedIn = false; sessionSent = false; show("login") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Themes.load(this); Themes.apply(this)
        root = FrameLayout(this).apply { setBackgroundColor(Brand.NIGHT) }
        setContentView(root)
        GroupStore.init(this)
        show(if (restoreSession()) "home" else "login")   // já conectado antes: abre direto nas telas, sem piscar o login
        if (b == null) { app.briks.mobile.ui.IntroSound.play(this); app.briks.mobile.ui.IntroBricks.run(this, root) }   // abertura leve: som + tijolos sobre a tela (só na criação nova, não ao girar)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        Core.onEvent = { e -> runOnUiThread { handle(e) } }
        IdentityAdopt.onFingerprint = { fp -> runOnUiThread { myFpV = fp; sessionSent = true; Core.send("session.start", JSONObject().put("display_name", myNameV)); shell?.onFriends() } }
        Thread {
            val err = Core.start(this)
            runOnUiThread {
                if (err != null) { statusV = err; refreshStatus() } else { statusV = "Core ${Core.nativeVersion()} pronto"; refreshStatus(); Core.send("account.device_info", JSONObject().put("kind", "mobile").put("name", deviceLabel())); Core.send("account.status"); Core.send("net.status") }
            }
        }.start()
        mainH.postDelayed(presenceLoop, 20000)
        app.briks.mobile.overlay.OverlayHub.register(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        DemoMode.maybeStart(this, intent)
    }

    // ---- janela flutuante (PiP) da chamada: Mutar/Sair ficam na própria janelinha
    private val pipReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            when (i?.action) { "app.briks.mobile.PIP_MIC" -> { setMic(!micV); shell?.onPeers() }; "app.briks.mobile.PIP_LEAVE" -> { leaveRoom(); shell?.onStatus(); updatePip() } }
        }
    }
    private fun pipParams(): android.app.PictureInPictureParams {
        fun act(code: Int, action: String, icon: Int, title: String): android.app.RemoteAction {
            val pi = android.app.PendingIntent.getBroadcast(this, code, Intent(action).setPackage(packageName), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            return android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), title, title, pi)
        }
        return android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational(3, 4))
            .setActions(listOf(
                act(1, "app.briks.mobile.PIP_MIC", if (micV) R.drawable.ic_mic else R.drawable.ic_mic_off, if (micV) "Mutar" else "Ativar microfone"),
                act(2, "app.briks.mobile.PIP_LEAVE", R.drawable.ic_call_end, "Sair da chamada")))
            .build()
    }
    private fun updatePip() { if (android.os.Build.VERSION.SDK_INT >= 26) try { setPictureInPictureParams(pipParams()) } catch (_: Exception) {} }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // com o overlay ligado e permitido, ele cuida da chamada por cima dos outros apps; sem isso (ou sem a permissão) cai no PiP
        if (inRoomV && screen == "home" && !app.briks.mobile.overlay.OverlayHub.active(this) && android.os.Build.VERSION.SDK_INT >= 26) try { enterPictureInPictureMode(pipParams()) } catch (_: Exception) {}
    }
    override fun onPictureInPictureModeChanged(inPip: Boolean, cfg: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPip, cfg)
        app.briks.mobile.overlay.OverlayHub.inPip = inPip
        shell?.setPip(inPip)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        DemoMode.maybeStart(this, i)
        // Retorno do navegador (app.briks.mobile://oauth-done): singleTask só traz a Activity à frente; a tela segue o estado do core.
        if (i.data?.scheme == "app.briks.mobile") { android.util.Log.i("briks", "voltou do navegador: ${i.data}"); if (screen == "login") refreshLoginMsg() }
    }
    override fun onStart() {
        super.onStart()
        app.briks.mobile.overlay.OverlayHub.appVisible = true
        if (app.briks.mobile.overlay.OverlayHub.onReturn(this)) { toast("Overlay ativado."); shell?.onStatus() }
        app.briks.mobile.overlay.OverlayHub.sync(this)
        val f = android.content.IntentFilter().apply { addAction("app.briks.mobile.PIP_MIC"); addAction("app.briks.mobile.PIP_LEAVE") }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(pipReceiver, f, RECEIVER_NOT_EXPORTED) else registerReceiver(pipReceiver, f)
    }
    override fun onStop() { app.briks.mobile.overlay.OverlayHub.appVisible = false; app.briks.mobile.overlay.OverlayHub.sync(this); try { unregisterReceiver(pipReceiver) } catch (_: Exception) {}; super.onStop() }
    override fun onDestroy() { app.briks.mobile.overlay.OverlayHub.unregister(this); mainH.removeCallbacks(presenceLoop); if (isFinishing) { presenceBye(); app.briks.mobile.ui.IntroSound.stop() }; super.onDestroy() }

    // ---------------------------------------------------------------- eventos do core
    private fun note(s: String) { logQ.addLast(s); while (logQ.size > 40) logQ.removeFirst() }
    private fun applyPresence() { friendList.forEach { it.online = onlineMap[it.userId] == true; it.mobile = it.online && mobileMap[it.userId] == true } }

    private var demo = false

    private fun handle(e: JSONObject) {
        if (demo && e.optString("ev") in setOf("account.state", "account.profile", "friends.list", "presence.list", "net.config", "chat.message")) return   // demonstração: dados de exemplo não são trocados
        android.util.Log.i("briks", "evento do core: " + e.toString().take(300))
        app.briks.mobile.stream.StreamHub.onEvent(e)
        if (app.briks.mobile.ui.GroupVoice.onEvent(e)) return
        if (GroupStore.onEvent(e)) return
        when (e.optString("ev")) {
            "account.state" -> {
                val st = e.optString("state")
                when (st) {
                    "signed_in" -> {
                        signedIn = true
                        val u = e.optJSONObject("user")
                        myNameV = u?.optString("display_name")?.ifEmpty { null } ?: myNameV
                        u?.let { if (!it.isNull("avatar_url")) myAvatar = it.optString("avatar_url") }
                        loginMsg = ""
                        Core.send("friends.list"); Core.send("sync.run"); presenceBeat(); u?.optString("nick")?.takeIf { it.isNotEmpty() }?.let { myNickV = it.removePrefix("@") }
                        if (!sessionSent) { sessionSent = true; Core.send("session.start", JSONObject().put("display_name", myNameV)); Core.send("attach.queue") }
                        SessionCache.saveProfile(this, myNameV, myNickV, myAvatar)
                        if (screen == "login") show("home") else shell?.onFriends()
                    }
                    "signed_out" -> { signedIn = false; SessionCache.clear(this); if (screen != "login") show("login") else refreshStatus() }
                    "email_sent" -> { loginMsg = "Confirme o e-mail enviado para continuar."; show("login") }
                    "busy", "working", "pending" -> { /* estado transitório do core: não é mensagem para o usuário */ }
                    else -> { loginMsg = e.optString("message"); if (screen == "login") show("login") }
                }
                if (e.has("message") && st != "signed_in" && e.optString("message").isNotEmpty()) { loginMsg = e.optString("message"); if (screen == "login") show("login") }
            }
            "account.avatar" -> { myAvatarFile = if (e.isNull("path")) "" else e.optString("path"); if (!demo) SessionCache.saveMyPhoto(this, myAvatarFile); shell?.onFriends(); shell?.onProfile() }
            "friends.photos" -> {
                val a = e.optJSONArray("photos") ?: JSONArray()
                for (i in 0 until a.length()) { val p = a.getJSONObject(i); friendPhotos[p.optString("user_id")] = p.optString("path") }
                friendList.forEach { it.photoPath = friendPhotos[it.userId] ?: "" }
                if (!demo) SessionCache.savePhotos(this, friendPhotos)
                shell?.onFriends()
            }
            "account.profile" -> {
                if (e.optString("nick").isNotEmpty()) myNickV = e.optString("nick").removePrefix("@")
                if (e.optString("message").isNotEmpty() && screen != "login") toast(e.optString("message"))
                shell?.onProfile()
                myNameV = e.optString("display_name").ifEmpty { myNameV }
                if (!e.isNull("avatar_url") && e.optString("avatar_url").isNotEmpty()) myAvatar = e.optString("avatar_url")
                sessionSent = true; Core.send("session.start", JSONObject().put("display_name", myNameV)); shell?.onFriends()
            }
            "account.open_url" -> {
                val u = e.optString("url")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addCategory(Intent.CATEGORY_BROWSABLE))
                    loginMsg = "Navegador aberto. Entre na conta e volte ao Briks."
                } catch (x: Exception) {
                    loginMsg = "Não consegui abrir o navegador: ${x.javaClass.simpleName}. Instale ou ative um navegador (ex.: Chrome)."
                    android.util.Log.e("briks", "open_url falhou", x)
                }
                android.util.Log.i("briks", "account.open_url tratado: $loginMsg")
                if (screen == "login") refreshLoginMsg()
            }
            "account.notice" -> { loginMsg = e.optString("message"); note("aviso: ${loginMsg}"); if (screen == "login") show("login") else toast(loginMsg) }
            "session.ready" -> { myFpV = e.optString("fingerprint"); note("sessão pronta") ; refreshStatus() }
            "friends.list" -> {
                val a = e.optJSONArray("friends") ?: JSONArray()
                val first = friendList.isEmpty()
                friendList = (0 until a.length()).map { Friend(a.getJSONObject(it)).also { f -> f.photoPath = friendPhotos[f.userId] ?: "" } }
                applyPresence()
                if (!demo) SessionCache.saveFriends(this, a)
                if (first && friendList.isNotEmpty()) presenceHello("hi")   // primeira lista: me anuncio aos amigos já
                if (screen != "login") { shell?.onFriends(); Core.send("presence.friends") }
            }
            "account.devices" -> { DevicesState.fromEvent(e); shell?.onStatus() }
            "account.device_result" -> { DevicesState.message = if (e.optBoolean("ok")) "Aparelho desconectado da conta." else e.optString("message"); shell?.onStatus() }
            "presence.list" -> {
                val a = e.optJSONArray("friends") ?: JSONArray()
                // quem não veio na lista (invisível, bloqueou, saiu) deixa de ser online; "device" ausente (servidor sem a 0015 ou cliente antigo) = desktop
                onlineMap.clear(); mobileMap.clear()
                for (i in 0 until a.length()) { val p = a.getJSONObject(i); val id = p.optString("user_id"); onlineMap[id] = p.optBoolean("online"); mobileMap[id] = p.optString("device") == "mobile" }
                applyPresence(); shell?.onFriends()
            }
            "chat.message" -> {
                val fp = e.optString("from_fp")
                val who = e.optString("author").ifEmpty { fp.take(6) }
                chats.getOrPut(fp) { mutableListOf() }.add(Msg(false, who, e.optString("content")))
                shell?.onMessages(fp)
            }
            "file" -> Transfers.onEvent(e)   // anexos da conversa: fila, oferta, progresso, pronto/falhou (ui/Attach.kt)
            "dm.state" -> note("DM ${e.optString("fp").take(6)}: ${e.optString("state")}")
            "net.config" -> {
                netModeV = if (e.optString("mode") == "sfu") "sfu" else "p2p"   // "auto" do core vira o padrão P2P do app
                sfuConfiguredV = e.optBoolean("configured", false)
                if (e.optString("error").isNotEmpty()) note("rede: ${e.optString("error")}")
                shell?.onNet()
            }
            "net.auto" -> {
                val to = if (e.optString("to") == "sfu") "Servidor" else "Direto (P2P)"
                note("a sala já estava no modo $to: entrando nele"); statusV = "A sala já usa o modo $to; entrando nele…"; refreshStatus()
            }
            "net.mode" -> {
                val m = e.optString("mode")
                if (m == "sfu") { activeModeV = "sfu"; statusV = "Em chamada pelo servidor (SFU): ${joinRoomName ?: ""}" }
                else if (m == "p2p") {
                    activeModeV = "p2p"
                    statusV = if (e.optBoolean("fallback", false)) "Servidor de chamadas indisponível: em chamada no modo Direto (P2P)" else "Em chamada no modo Direto (P2P): ${joinRoomName ?: ""}"
                } else activeModeV = ""
                note("modo de rede: $m — ${e.optString("reason")}${e.optString("error").let { if (it.isEmpty()) "" else " ($it)" }}")
                refreshStatus(); shell?.onCall()
            }
            "room.joining" -> { statusV = "Entrando na sala…"; refreshStatus() }
            "peer" -> {
                val id = e.optString("peer_id"); val st = e.optString("state")
                if (id.isNotEmpty()) { if (st == "fechado") peerMap.remove(id) else peerMap.getOrPut(id) { Peer(id) }.state = st }
                note("par: ${e.optString("name", e.optString("display_name"))} $st"); shell?.onPeers()
            }
            "peer.info" -> {
                peerMap[e.optString("peer_id")]?.let { it.fp = e.optString("fp"); it.name = e.optString("name"); shell?.onPeers() }
            }
            "peer.state" -> {
                peerMap[e.optString("peer_id")]?.let {
                    if (e.has("microphone")) it.micOff = !e.optBoolean("microphone", true)
                    if (e.has("deafened")) it.deaf = e.optBoolean("deafened", false)
                    shell?.onPeers()
                }
            }
            "speaking" -> {
                val l = e.optDouble("level", 0.0).toFloat(); val p = e.optString("peer")
                if (p == "me") myLevelV = l else peerMap[p]?.level = l
                shell?.onLevels()
            }
            "room.muted" -> { micV = !e.optBoolean("muted"); shell?.onCall() }
            "sync.apply" -> if (e.optString("kind") == "state" && e.optString("key") == "theme") {
                val v = e.optJSONObject("value")
                if (v != null && Themes.fromJson(v, requireNewer = true)) { Themes.save(this, touch = false); Themes.apply(this); root.setBackgroundColor(Brand.NIGHT); if (screen != "login") rebuildShell(shell?.let { it.sub ?: it.tab }) else show("login") }
            }
            "net.sfu", "net.dup" -> if ((e.optString("ev") == "net.dup" || e.optString("state") == "lost") && inRoomV && e.optString("message").contains("outro aparelho")) {
                // o servidor só aceita uma sessão por conta na sala: quem entrou depois fica, esta caiu (como no Discord)
                leaveRoom(); toast("Sua conta entrou nesta sala em outro aparelho. Você saiu daqui."); statusV = "Sua conta entrou em outro aparelho"; refreshStatus(); shell?.onCall()
            }
            "signaling.status" -> note("sinalização: ${e.optString("state", e.toString().take(60))}")
            "error" -> {
                note("erro ${e.optString("where")}: ${e.optString("message")}"); statusV = "Erro: ${e.optString("message")}"
                val r = joinRoomName
                if (e.optString("where") == "room.join" && inRoomV && netModeV == "sfu" && !joinRetried && r != null) {
                    // SFU indisponível (não configurado, token recusado, servidor fora do ar): cai para P2P e diz o motivo, em vez de ficar mudo
                    joinRetried = true
                    val why = if (!sfuConfiguredV) "o servidor de chamadas não está configurado neste app" else e.optString("message").removePrefix("Não foi possível entrar pelo servidor de chamadas: ")
                    statusV = "Servidor de chamadas indisponível ($why). Entrando no modo Direto (P2P)…"
                    Core.send("room.join", JSONObject().put("namespace", "room").put("room", r).put("net", "p2p").put("keep", true).put("pref", 0))
                } else if (e.optString("where") == "room.join") { inRoomV = false; app.briks.mobile.call.CallService.stop(this); app.briks.mobile.ui.GroupVoice.leftRoom() }
                refreshStatus(); shell?.onCall()
            }
            "core.closed" -> { statusV = "Core desconectado"; refreshStatus() }
            "hello.ok", "pong" -> {}
            else -> {}
        }
    }

    /** Só para o modo demonstração (APK de desenvolvimento): injeta dados de exemplo e abre a tela pedida. */
    fun demoApply(f: List<Friend>, msgs: Map<String, List<Msg>>, ps: List<Peer>, room: Boolean, tab: String, chatWith: Int, me: String) {
        myNameV = me; friendList = f; chats.clear(); msgs.forEach { (k, v) -> chats[k] = v.toMutableList() }
        peerMap.clear(); ps.forEach { peerMap[it.id] = it }
        inRoomV = room; joinRoomName = if (room) "sala-teste" else joinRoomName; activeModeV = if (room) netModeV else ""
        statusV = if (room) "Em chamada no modo Direto (P2P): sala-teste" else "Core pronto"
        demo = true; signedIn = true; screen = "home"; root.removeAllViews()
        val sh = AppShell(this); shell = sh; root.addView(sh.view, FrameLayout.LayoutParams(-1, -1))
        if (chatWith >= 0 && chatWith < f.size) sh.openChat(f[chatWith]) else sh.showTab(tab)
    }

    // ---------------------------------------------------------------- telas
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** "login" = tela de entrada; "home" = casca com Amigos/Chamada/Ajustes (ui/AppShell). */
    fun show(name: String) {
        screen = name; root.removeAllViews(); statusView = null
        if (name == "login") { shell = null; loginScreen() }
        else { val sh = AppShell(this); shell = sh; root.addView(sh.view, FrameLayout.LayoutParams(-1, -1)); Core.send("presence.friends") }
    }

    private fun refreshStatus() { statusView?.text = app.briks.mobile.ui.friendlyStatus(statusV); shell?.onStatus() }

    private var emailOpen = false
    private var signupMode = false

    private fun validEmail(e: String): Boolean {
        val t = e.trim(); val at = t.indexOf('@')
        return at > 0 && t.indexOf('.', at) > at + 1 && !t.endsWith(".") && !t.contains(' ') && t.length <= 254
    }

    private var loginUi: LoginScreen? = null

    // A aparência da tela vive em LoginScreen.kt; aqui ficam só a validação e os envios ao Core.
    private fun loginScreen() {
        val ui = LoginScreen(this, emailOpen, signupMode, loginMsg, app.briks.mobile.ui.friendlyStatus(statusV),
            onOAuth = { startOAuth(it) },
            onEmailOpen = { emailOpen = it },
            onSignupMode = { signupMode = it; loginMsg = "" },
            onSubmit = { em, p, nm, signup ->
                val err = when {
                    !validEmail(em) -> "Digite um e-mail válido, como voce@exemplo.com."
                    signup && nm.isEmpty() -> "Diga como devemos chamar você."
                    signup && p.length < 8 -> "A senha precisa ter pelo menos 8 caracteres."
                    !signup && p.isEmpty() -> "Digite sua senha."
                    else -> null
                }
                if (err != null) { loginMsg = err; refreshLoginMsg() }
                else if (signup) { loginMsg = "Criando conta…"; refreshLoginMsg(); Core.send("account.signup", JSONObject().put("email", em).put("password", p).put("name", nm)) }
                else { loginMsg = "Entrando…"; refreshLoginMsg(); Core.send("account.login", JSONObject().put("email", em).put("password", p)) }
            })
        loginUi = ui; statusView = ui.statusView
        root.addView(ui.view, FrameLayout.LayoutParams(-1, -1))
    }

    private fun startOAuth(provider: String) {
        if (provider == "google" && GoogleSignIn.available()) {
            loginMsg = "Escolha sua conta Google…"; refreshLoginMsg()
            GoogleSignIn.start(this,
                onToken = { tok, nonce -> loginMsg = "Entrando…"; refreshLoginMsg(); Core.send("account.signin_idtoken", JSONObject().put("provider", "google").put("id_token", tok).put("nonce", nonce)) },
                onError = { msg -> loginMsg = msg; refreshLoginMsg() })
            return
        }
        val provider = if (provider == "google-browser") "google" else provider
        loginMsg = "Abrindo o navegador… volte ao Briks depois de entrar."; refreshLoginMsg()
        Core.send("account.oauth", JSONObject().put("provider", provider))
    }
    private fun refreshLoginMsg() { root.findViewWithTag<TextView>("loginmsg")?.text = loginMsg }


    override fun onBackPressed() { if (shell?.back() != true) super.onBackPressed() }
}
