package app.briks.mobile.ui

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import app.briks.mobile.Core
import org.json.JSONObject

/**
 * Adotar neste celular a identidade que o computador já usa, pela frase de 12 palavras (backup.restore do core).
 * Necessário quando a sincronização de conta responde `wrong_identity`: os dados da nuvem foram cifrados por outra identidade que não a deste aparelho.
 * A frase só passa pelo campo de texto e vai direto ao core: não é guardada, não vai para log nem para mensagem.
 */
object IdentityAdopt {
    @Volatile var wrongIdentity = false
    /** A tela registra aqui para abrir a janela sozinha na primeira vez que o erro aparece. */
    @Volatile var onNeeded: () -> Unit = {}
    @Volatile var onNotice: (String) -> Unit = {}
    /** A tela de pareamento (PairActivity) se registra aqui para receber pair.waiting / pair.result. */
    /** Envio ao core (os testes no PC trocam por um que não faz nada). */
    @Volatile var sender: (String) -> Unit = { Core.send(it) }
    @Volatile var onFingerprint: (String) -> Unit = {}
    @Volatile var pairListener: (JSONObject) -> Unit = {}
    private var told = false

    const val EXPLAIN = "Os grupos e dados do seu computador foram guardados com outra identidade do Briks que a deste celular. Para ver os grupos aqui, ligue o celular ao computador: no Briks do PC toque em Conta → Ligar um celular e leia o QR com este aparelho. (Se perdeu o PC, dá para usar as 12 palavras da frase de recuperação.)"

    fun onEvent(e: JSONObject): Boolean {
        when (e.optString("ev")) {
            "pair.waiting", "pair.result" -> { pairListener(e); return true }
            "sync.result" -> if (e.optString("error_code") == "wrong_identity") {
                wrongIdentity = true
                if (!told) { told = true; onNeeded() }
                return true
            }
            "backup.result" -> if (e.optString("op") == "restore") {
                if (e.optBoolean("ok")) onNotice("Identidade do computador adotada. Buscando seus grupos…")
                else onNotice(friendly(e.optString("error_code"), e.optString("message")))
                return true
            }
            "identity.changed" -> {
                wrongIdentity = false; told = false
                // a identidade do aparelho passou a ser a do computador: o "eu" dos grupos e a sessão P2P têm de usar a chave nova
                e.optString("fingerprint").takeIf { it.isNotEmpty() }?.let { GroupStore.myFp = it; onFingerprint(it) }
                sender("friends.list")
                sender("sync.run")
                onNotice("Pronto: este celular agora usa a identidade do seu computador. Se algo não aparecer, feche e abra o Briks de novo.")
                return true
            }
        }
        return false
    }

    private fun friendly(code: String, msg: String): String = when {
        code == "no_backup" || msg.contains("backup", true) && msg.contains("não", true) -> "Não achei o backup da identidade na sua conta. No Briks do computador, crie o backup da identidade antes."
        msg.isNotEmpty() -> "Não foi possível adotar a identidade: $msg"
        else -> "Não foi possível adotar a identidade. Confira as 12 palavras e tente de novo."
    }

    /** Abre o diálogo; as 12 palavras são digitadas só pela pessoa. */
    fun show(a: Activity) {
        val et = EditText(a).apply {
            hint = "as 12 palavras, separadas por espaço"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        android.app.AlertDialog.Builder(a).setTitle("Usar a identidade do meu computador").setMessage(EXPLAIN).setView(et)
            .setPositiveButton("Adotar") { _, _ ->
                val p = et.text.toString().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                et.setText("")
                if (p.size != 12) onNotice("A frase tem 12 palavras; você digitou ${p.size}.")
                else Core.send("backup.restore", JSONObject().put("phrase", p.joinToString(" ")))
            }.setNegativeButton("Agora não", null).show()
    }
}
