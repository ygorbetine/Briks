package app.briks.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiError(message: String) : Exception(message)

data class Session(val access: String, val refresh: String, val userId: String, val name: String)
data class Friend(val userId: String, val nick: String, val name: String, val status: String, val online: Boolean)

/** Mesmo servidor de contas do app desktop: Supabase Auth (/auth/v1) e RPC (/rest/v1/rpc). */
object Api {
    private val base get() = BuildConfig.SUPABASE_URL.trimEnd('/')

    val configured get() = base.startsWith("https://") && BuildConfig.SUPABASE_KEY.isNotBlank()

    private fun call(method: String, path: String, bearer: String?, body: JSONObject?): Any? {
        if (!configured) throw ApiError("Servidor de contas não configurado neste build.")
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("apikey", BuildConfig.SUPABASE_KEY)
            c.setRequestProperty("Authorization", "Bearer ${bearer ?: BuildConfig.SUPABASE_KEY}")
            c.setRequestProperty("Accept", "application/json")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code >= 400) throw ApiError(friendly(code, text))
            val t = text.trim()
            return when {
                t.isEmpty() -> null
                t.startsWith("[") -> JSONArray(t)
                else -> JSONObject(t)
            }
        } catch (e: ApiError) {
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            throw ApiError("O servidor demorou demais para responder. Tente de novo.")
        } catch (e: Exception) {
            throw ApiError("Sem conexão com o servidor de contas.")
        } finally {
            c.disconnect()
        }
    }

    private fun friendly(code: Int, text: String): String {
        val msg = runCatching { JSONObject(text).optString("error_code").ifEmpty { JSONObject(text).optString("msg") } }.getOrDefault("")
        return when {
            msg == "invalid_credentials" || code == 400 && msg.contains("Invalid login", true) -> "E-mail ou senha incorretos."
            msg == "email_not_confirmed" -> "Confirme o e-mail antes de entrar."
            code == 429 -> "Muitas tentativas. Aguarde um pouco."
            code >= 500 -> "O servidor está com problemas. Tente de novo em instantes."
            else -> "Não foi possível concluir. Tente de novo."
        }
    }

    private fun session(o: JSONObject): Session {
        val u = o.getJSONObject("user")
        val meta = u.optJSONObject("user_metadata")
        val name = meta?.optString("display_name").orEmpty().ifBlank { meta?.optString("full_name").orEmpty() }.ifBlank { "Usuário" }
        return Session(o.getString("access_token"), o.getString("refresh_token"), u.getString("id"), name)
    }

    fun signIn(email: String, password: String): Session =
        session(call("POST", "/auth/v1/token?grant_type=password", null, JSONObject().put("email", email.trim()).put("password", password)) as JSONObject)

    fun refresh(refreshToken: String): Session =
        session(call("POST", "/auth/v1/token?grant_type=refresh_token", null, JSONObject().put("refresh_token", refreshToken)) as JSONObject)

    fun friends(s: Session): List<Friend> {
        val list = call("POST", "/rest/v1/rpc/friends_list", s.access, JSONObject()) as? JSONArray ?: JSONArray()
        val online = HashSet<String>()
        (call("POST", "/rest/v1/rpc/presence_friends", s.access, JSONObject()) as? JSONArray)?.let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.optBoolean("online")) online += it.getString("user_id") }
        }
        return (0 until list.length()).map { list.getJSONObject(it) }.map {
            Friend(it.getString("user_id"), it.optString("nick"), it.optString("display_name").ifBlank { it.optString("nick") },
                it.optString("status").takeIf { s -> s != "null" }.orEmpty(), it.getString("user_id") in online)
        }
    }

    fun beat(s: Session) { call("POST", "/rest/v1/rpc/presence_beat", s.access, JSONObject().put("p_invisible", false)) }
}
