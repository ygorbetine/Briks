package app.briks.mobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Chave de 32 bytes que o core usa para cifrar a sessão e os segredos em disco. Ela é sorteada uma vez e guardada
 * cifrada por uma chave AES do Android Keystore (que não sai do aparelho); o texto aberto só existe em memória.
 */
object DataKey {
    private const val ALIAS = "briks-data-wrap"
    private const val PREFS = "briks_keys"
    private const val ENTRY = "data_key"

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    /** A chave de dados (cria na primeira vez). Null se o Keystore falhar: o app segue, mas sem lembrar a sessão. */
    fun get(ctx: Context): ByteArray? = try {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = sp.getString(ENTRY, null)
        if (saved != null) {
            val raw = Base64.decode(saved, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            c.doFinal(raw, 12, raw.size - 12)
        } else {
            val k = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, wrapKey())
            sp.edit().putString(ENTRY, Base64.encodeToString(c.iv + c.doFinal(k), Base64.NO_WRAP)).apply()
            k
        }
    } catch (e: Exception) { android.util.Log.e("briks", "Keystore indisponivel", e); null }
}
