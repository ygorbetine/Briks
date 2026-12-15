package app.briks.mobile

import android.app.Activity
import android.os.CancellationSignal
import android.util.Base64
import android.util.Log
import androidx.credentials.*
import androidx.credentials.exceptions.*
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * "Continuar com Google" nativo: o painel do Credential Manager lista as contas Google do aparelho; o ID token volta para o
 * app, que o entrega ao core (`account.signin_idtoken`). O nonce bruto fica aqui e vai ao Supabase; o Google recebe só o SHA-256.
 */
object GoogleSignIn {
    /** ID do cliente OAuth "Web" que o Supabase usa (não é segredo). */
    const val WEB_CLIENT_ID = "313553947989-tephl0qop32vf2dpf1prong6qh3au9v3.apps.googleusercontent.com"

    fun available() = !WEB_CLIENT_ID.isEmpty()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** onToken(idToken, nonceBruto) ou onError(mensagem em português); onError("") = cancelado pelo usuário. */
    fun start(a: Activity, onToken: (String, String) -> Unit, onError: (String) -> Unit) {
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }.let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) }
        val hashed = hex(MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()))
        val option = GetSignInWithGoogleOption.Builder(WEB_CLIENT_ID).setNonce(hashed).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val cm = CredentialManager.create(a)
        cm.getCredentialAsync(a, request, CancellationSignal(), a.mainExecutor, object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
            override fun onResult(result: GetCredentialResponse) {
                val c = result.credential
                if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    try { onToken(GoogleIdTokenCredential.createFrom(c.data).idToken, raw) }
                    catch (e: GoogleIdTokenParsingException) { Log.e("briks", "google: token inválido", e); onError("A resposta do Google não pôde ser lida. Tente de novo.") }
                } else onError("O Google não devolveu uma conta. Tente de novo.")
            }
            override fun onError(e: GetCredentialException) {
                Log.e("briks", "google: ${e.type}: ${e.message}", e)
                onError(when (e) {
                    is GetCredentialCancellationException -> ""
                    is NoCredentialException -> "Nenhuma conta Google neste aparelho. Adicione uma em Configurações > Contas ou use \"Entrar pelo navegador\"."
                    is GetCredentialProviderConfigurationException -> "Os Serviços do Google Play estão indisponíveis ou desatualizados. Use \"Entrar pelo navegador\"."
                    else -> "Não foi possível entrar com o Google (${e.type.substringAfterLast('.')}). Tente de novo ou use \"Entrar pelo navegador\"."
                })
            }
        })
    }
}
