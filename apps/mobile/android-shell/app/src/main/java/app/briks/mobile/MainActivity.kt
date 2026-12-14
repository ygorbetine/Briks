package app.briks.mobile

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** App mínimo: login, amigos, chat direto (DM) e sala de voz, tudo pelo briks-core via IPC JSON. */
class MainActivity : Activity() {
    private val bg = Color.parseColor("#14161c")
    private val panel = Color.parseColor("#1e212b")
    private val accent = Color.parseColor("#6d5ef0")
    private val ink = Color.parseColor("#e8eaf2")
    private val dim = Color.parseColor("#9096a8")

    private lateinit var root: FrameLayout
    private var myName = "Você"
    private var myFp = ""
    private var signedIn = false
    private var friends = listOf<JSONObject>()
    private var chatWith: JSONObject? = null
    private val chats = HashMap<String, MutableList<String>>()
    private var chatView: TextView? = null
    private var statusView: TextView? = null
    private var friendsBox: LinearLayout? = null
    private var inRoom = false
    private var status = "Iniciando o core…"
    private val log = ArrayDeque<String>()
    private var screen = "login"
    private var loginMsg = ""
    private var sessionSent = false
    // Modo de rede da chamada: "p2p" (Direto) ou "sfu" (Servidor). Padrão P2P; o core guarda a escolha em net-mode.json.
    private var netMode = "p2p"
    private var sfuConfigured = true
    private var joinRoomName: String? = null
    private var joinRetried = false
    private var activeMode = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = bg; window.navigationBarColor = bg
        root = FrameLayout(this).apply { setBackgroundColor(bg) }
        setContentView(root)
        show("login")
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        Core.onEvent = { e -> runOnUiThread { handle(e) } }
        Thread {
            val err = Core.start(this)
            runOnUiThread {
                if (err != null) { status = err; refreshStatus() } else { status = "Core ${Core.nativeVersion()} pronto"; refreshStatus(); Core.send("account.status"); Core.send("net.status") }
            }
        }.start()
    }

    // ---------------------------------------------------------------- eventos do core
    private fun note(s: String) { log.addLast(s); while (log.size > 40) log.removeFirst() }

    private fun handle(e: JSONObject) {
        when (e.optString("ev")) {
            "account.state" -> {
                val st = e.optString("state")
                when (st) {
                    "signed_in" -> {
                        signedIn = true
                        myName = e.optJSONObject("user")?.optString("display_name")?.ifEmpty { null } ?: myName
                        loginMsg = ""
                        Core.send("friends.list")
                        if (!sessionSent) { sessionSent = true; Core.send("session.start", JSONObject().put("display_name", myName)) }
                        if (screen == "login") show("home")
                    }
                    "signed_out" -> { signedIn = false; if (screen != "login") show("login") else refreshStatus() }
                    "email_sent" -> { loginMsg = "Confirme o e-mail enviado para continuar."; show("login") }
                    else -> { loginMsg = e.optString("message").ifEmpty { st }; if (screen == "login") show("login") }
                }
                if (e.has("message") && st != "signed_in" && e.optString("message").isNotEmpty()) { loginMsg = e.optString("message"); if (screen == "login") show("login") }
            }
            "account.profile" -> { myName = e.optString("display_name").ifEmpty { myName }; sessionSent = true; Core.send("session.start", JSONObject().put("display_name", myName)) }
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
            "account.notice" -> { loginMsg = e.optString("message"); note("aviso: ${loginMsg}"); if (screen == "login") show("login") }
            "session.ready" -> { myFp = e.optString("fingerprint"); note("sessão pronta") ; refreshStatus() }
            "friends.list" -> {
                val a = e.optJSONArray("friends") ?: JSONArray()
                friends = (0 until a.length()).map { a.getJSONObject(it) }
                if (screen == "home") fillFriends()
            }
            "chat.message" -> {
                val fp = e.optString("from_fp")
                val who = e.optString("author").ifEmpty { fp.take(6) }
                chats.getOrPut(fp) { mutableListOf() }.add("$who: ${e.optString("content")}")
                if (screen == "chat" && chatWith?.optString("fingerprint") == fp) fillChat()
            }
            "dm.state" -> note("DM ${e.optString("fp").take(6)}: ${e.optString("state")}")
            "net.config" -> {
                netMode = if (e.optString("mode") == "sfu") "sfu" else "p2p"   // "auto" do core vira o padrão P2P do app
                sfuConfigured = e.optBoolean("configured", false)
                if (e.optString("error").isNotEmpty()) note("rede: ${e.optString("error")}")
                if (screen == "home") show("home")
            }
            "net.auto" -> {
                val to = if (e.optString("to") == "sfu") "Servidor" else "Direto (P2P)"
                note("a sala já estava no modo $to: entrando nele"); status = "A sala já usa o modo $to; entrando nele…"; refreshStatus()
            }
            "net.mode" -> {
                val m = e.optString("mode")
                if (m == "sfu") { activeMode = "sfu"; status = "Em chamada pelo servidor (SFU): ${joinRoomName ?: ""}" }
                else if (m == "p2p") {
                    activeMode = "p2p"
                    status = if (e.optBoolean("fallback", false)) "Servidor de chamadas indisponível: em chamada no modo Direto (P2P)" else "Em chamada no modo Direto (P2P): ${joinRoomName ?: ""}"
                } else activeMode = ""
                note("modo de rede: $m — ${e.optString("reason")}${e.optString("error").let { if (it.isEmpty()) "" else " ($it)" }}")
                refreshStatus()
            }
            "room.joining" -> { status = "Entrando na sala…"; refreshStatus() }
            "peer", "peer.state" -> note("par: ${e.optString("name", e.optString("display_name"))} ${e.optString("state")}")
            "speaking" -> {}
            "signaling.status" -> note("sinalização: ${e.optString("state", e.toString().take(60))}")
            "error" -> {
                note("erro ${e.optString("where")}: ${e.optString("message")}"); status = "Erro: ${e.optString("message")}"
                val r = joinRoomName
                if (e.optString("where") == "room.join" && inRoom && netMode == "sfu" && !joinRetried && r != null) {
                    // SFU indisponível (não configurado, token recusado, servidor fora do ar): cai para P2P e diz o motivo, em vez de ficar mudo
                    joinRetried = true
                    val why = if (!sfuConfigured) "o servidor de chamadas não está configurado neste app" else e.optString("message").removePrefix("Não foi possível entrar pelo servidor de chamadas: ")
                    status = "Servidor de chamadas indisponível ($why). Entrando no modo Direto (P2P)…"
                    Core.send("room.join", JSONObject().put("namespace", "room").put("room", r).put("net", "p2p").put("keep", true).put("pref", 0))
                } else if (e.optString("where") == "room.join") { inRoom = false }
                refreshStatus(); if (screen == "home") show("home")
            }
            "core.closed" -> { status = "Core desconectado"; refreshStatus() }
            "hello.ok", "pong" -> {}
            else -> {}
        }
        if (screen == "home") refreshLog()
    }

    // ---------------------------------------------------------------- telas
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float = 15f, c: Int = ink, bold: Boolean = false) = TextView(this).apply { this.text = s; textSize = size; setTextColor(c); if (bold) setTypeface(null, Typeface.BOLD) }
    private fun field(hint: String, pw: Boolean = false) = EditText(this).apply {
        this.hint = hint; setHintTextColor(dim); setTextColor(ink); setBackgroundColor(panel); setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = if (pw) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setSingleLine()
    }
    private fun button(s: String, bgc: Int = accent, onClick: () -> Unit) = Button(this).apply { text = s; setTextColor(Color.WHITE); setBackgroundColor(bgc); isAllCaps = false; setOnClickListener { onClick() } }
    private fun col(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(24), dp(18), dp(18)) }
    private fun gap(h: Int = 10) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    private fun show(name: String) {
        screen = name; root.removeAllViews(); statusView = null; friendsBox = null; chatView = null
        when (name) { "login" -> loginScreen(); "home" -> homeScreen(); "chat" -> chatScreen() }
    }

    private fun refreshStatus() { statusView?.text = status }
    private fun refreshLog() { (root.findViewWithTag<TextView>("log"))?.text = log.joinToString("\n") }

    private var emailOpen = false
    private var signupMode = false

    private fun validEmail(e: String): Boolean {
        val t = e.trim(); val at = t.indexOf('@')
        return at > 0 && t.indexOf('.', at) > at + 1 && !t.endsWith(".") && !t.contains(' ') && t.length <= 254
    }

    private fun loginScreen() {
        val c = col(); c.gravity = Gravity.CENTER_HORIZONTAL
        c.addView(text("Briks", 34f, accent, true)); c.addView(text("chamadas, chat e transmissão", 14f, dim)); c.addView(gap(28))
        c.addView(button("Continuar com Google", Color.parseColor("#3b4cca")) { startOAuth("google") }, LinearLayout.LayoutParams(-1, dp(54)))
        c.addView(gap(8))
        c.addView(button("Continuar com Discord", Color.parseColor("#5865f2")) { startOAuth("discord") }, LinearLayout.LayoutParams(-1, dp(54)))
        c.addView(gap(18))
        val toggle = TextView(this).apply { text = if (emailOpen) "Ocultar e-mail e senha" else "Entrar com e-mail e senha"; textSize = 13f; setTextColor(dim); gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }
        c.addView(toggle, LinearLayout.LayoutParams(-1, -2))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (emailOpen) View.VISIBLE else View.GONE }
        val name = field("Seu nome"); name.visibility = if (signupMode) View.VISIBLE else View.GONE
        val email = field("E-mail"); email.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val pw = field("Senha", true)
        box.addView(name, LinearLayout.LayoutParams(-1, -2)); box.addView(gap(8))
        box.addView(email, LinearLayout.LayoutParams(-1, -2)); box.addView(gap(8)); box.addView(pw, LinearLayout.LayoutParams(-1, -2)); box.addView(gap(12))
        val go = button(if (signupMode) "Criar conta" else "Entrar", panel) {}
        go.setOnClickListener {
            val em = email.text.toString().trim(); val p = pw.text.toString(); val nm = name.text.toString().trim()
            val err = when {
                !validEmail(em) -> "Digite um e-mail válido, como voce@exemplo.com."
                signupMode && nm.isEmpty() -> "Diga como devemos chamar você."
                signupMode && p.length < 8 -> "A senha precisa ter pelo menos 8 caracteres."
                !signupMode && p.isEmpty() -> "Digite sua senha."
                else -> null
            }
            if (err != null) { loginMsg = err; refreshLoginMsg(); return@setOnClickListener }
            if (signupMode) { loginMsg = "Criando conta…"; refreshLoginMsg(); Core.send("account.signup", JSONObject().put("email", em).put("password", p).put("name", nm)) }
            else { loginMsg = "Entrando…"; refreshLoginMsg(); Core.send("account.login", JSONObject().put("email", em).put("password", p)) }
        }
        box.addView(go, LinearLayout.LayoutParams(-1, -2))
        val sw = TextView(this).apply { text = if (signupMode) "Já tenho conta" else "Criar conta com e-mail"; textSize = 13f; setTextColor(accent); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(4)) }
        sw.setOnClickListener { signupMode = !signupMode; loginMsg = ""; show("login") }
        box.addView(sw, LinearLayout.LayoutParams(-1, -2))
        c.addView(box, LinearLayout.LayoutParams(-1, -2))
        toggle.setOnClickListener { emailOpen = !emailOpen; show("login") }
        c.addView(gap(12))
        val m = text(loginMsg, 13f, Color.parseColor("#ffb86b")); m.tag = "loginmsg"; c.addView(m)
        c.addView(gap(8)); statusView = text(status, 12f, dim); c.addView(statusView)
        root.addView(c, FrameLayout.LayoutParams(-1, -1))
    }

    private fun startOAuth(provider: String) {
        loginMsg = "Abrindo o navegador… volte ao Briks depois de entrar."; refreshLoginMsg()
        Core.send("account.oauth", JSONObject().put("provider", provider))
    }
    private fun refreshLoginMsg() { root.findViewWithTag<TextView>("loginmsg")?.text = loginMsg }

    private fun homeScreen() {
        val c = col()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("Olá, $myName", 20f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("Sair", panel) { Core.send("account.logout"); signedIn = false; sessionSent = false; show("login") })
        c.addView(top); c.addView(gap(6))
        statusView = text(status, 12f, dim); c.addView(statusView); c.addView(gap(10))

        c.addView(text("Sala de voz", 16f, ink, true))
        // Modo de rede: Direto (P2P) ou Servidor (SFU). Vale para a próxima entrada; a escolha fica gravada no core.
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun modeBtn(label: String, m: String) = button(label, if (netMode == m) accent else panel) {
            if (inRoom) { status = "Saia da sala para trocar o modo de rede"; refreshStatus(); return@button }
            netMode = m; Core.send("net.mode.set", JSONObject().put("mode", m))
            status = if (m == "sfu" && !sfuConfigured) "Servidor de chamadas não configurado neste app: a chamada cairá para o modo Direto (P2P)" else "Modo de rede: $label"
            show("home")
        }
        modeRow.addView(modeBtn("Direto (P2P)", "p2p"), LinearLayout.LayoutParams(0, -2, 1f)); modeRow.addView(modeBtn("Servidor (SFU)", "sfu"), LinearLayout.LayoutParams(0, -2, 1f))
        c.addView(modeRow, LinearLayout.LayoutParams(-1, -2)); c.addView(gap(4))
        val room = field("Nome da sala (ex.: sala-teste)"); room.setText("sala-teste")
        c.addView(room, LinearLayout.LayoutParams(-1, -2)); c.addView(gap(6))
        val callBtn = button(if (inRoom) "Sair da sala" else "Entrar na sala de voz") {}
        callBtn.setOnClickListener {
            if (!inRoom) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return@setOnClickListener }
                joinRoomName = room.text.toString().trim(); joinRetried = false
                Core.send("room.join", JSONObject().put("namespace", "room").put("room", joinRoomName).put("net", netMode).put("pref", 0))
                inRoom = true; status = "Entrando na sala ${joinRoomName} (${if (netMode == "sfu") "Servidor" else "Direto"})…"
            } else { Core.send("room.leave"); inRoom = false; activeMode = ""; status = "Fora da chamada" }
            callBtn.text = if (inRoom) "Sair da sala" else "Entrar na sala de voz"; refreshStatus()
        }
        c.addView(callBtn, LinearLayout.LayoutParams(-1, -2))
        c.addView(gap(14)); c.addView(text("Amigos", 16f, ink, true)); c.addView(gap(4))
        val sv = ScrollView(this); val fb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; sv.addView(fb); friendsBox = fb
        c.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        val lg = text(log.joinToString("\n"), 10f, dim); lg.tag = "log"; lg.maxLines = 4; c.addView(lg)
        root.addView(c, FrameLayout.LayoutParams(-1, -1)); fillFriends()
    }

    private fun fillFriends() {
        val fb = friendsBox ?: return; fb.removeAllViews()
        if (friends.isEmpty()) fb.addView(text("Nenhum amigo ainda (adicione pelo desktop).", 13f, dim))
        for (f in friends) {
            val name = f.optString("display_name").ifEmpty { f.optString("nick") }
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(panel); setPadding(dp(14), dp(10), dp(14), dp(10)) }
            row.addView(text(name, 16f, ink, true)); row.addView(text("@${f.optString("nick")}  ${f.optString("status")}", 12f, dim))
            row.setOnClickListener { chatWith = f; val fp = f.optString("fingerprint"); if (fp.isNotEmpty()) Core.send("dm.open", JSONObject().put("fp", fp).put("user_id", f.optString("user_id"))); show("chat") }
            fb.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
    }

    private fun chatScreen() {
        val f = chatWith ?: return show("home")
        val fp = f.optString("fingerprint")
        val c = col()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("‹", panel) { Core.send("dm.close", JSONObject().put("fp", fp)); show("home") })
        top.addView(text(" " + f.optString("display_name").ifEmpty { f.optString("nick") }, 20f, ink, true))
        c.addView(top); c.addView(gap(8))
        val sv = ScrollView(this); sv.tag = "sv"; val tv = text("", 15f); chatView = tv; sv.addView(tv)
        c.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        val inp = field("Mensagem"); val send = button("Enviar") {}
        send.setOnClickListener {
            val t = inp.text.toString().trim(); if (t.isEmpty() || fp.isEmpty()) return@setOnClickListener
            Core.send("chat.send", JSONObject().put("to_fp", fp).put("text", t).put("id", UUID.randomUUID().toString()))
            chats.getOrPut(fp) { mutableListOf() }.add("$myName: $t"); inp.setText(""); fillChat()
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(inp, LinearLayout.LayoutParams(0, -2, 1f)); bar.addView(send)
        c.addView(bar)
        root.addView(c, FrameLayout.LayoutParams(-1, -1)); fillChat()
    }

    private fun fillChat() {
        val fp = chatWith?.optString("fingerprint") ?: return
        chatView?.text = (chats[fp] ?: emptyList<String>()).joinToString("\n\n")
        root.findViewWithTag<ScrollView>("sv")?.post { root.findViewWithTag<ScrollView>("sv")?.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onBackPressed() { if (screen == "chat") { chatWith?.let { Core.send("dm.close", JSONObject().put("fp", it.optString("fingerprint"))) }; show("home") } else super.onBackPressed() }
}
