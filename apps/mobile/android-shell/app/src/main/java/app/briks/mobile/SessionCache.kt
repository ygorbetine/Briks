package app.briks.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Perfil e amigos da última sessão (armazenamento privado do app; sem token nem e-mail). Some ao sair da conta. */
object SessionCache {
    class Snapshot(val name: String, val nick: String, val avatar: String, val friends: JSONArray, val avatarFile: String, val photos: Map<String, String>)
    private fun p(c: Context) = c.getSharedPreferences("briks_session", Context.MODE_PRIVATE)
    fun load(c: Context): Snapshot? {
        val s = p(c); val name = s.getString("name", null) ?: return null
        val friends = try { JSONArray(s.getString("friends", "[]")) } catch (_: Exception) { JSONArray() }
        // as fotos são arquivos que o core já baixou; se o sistema limpou o cache, vale o endereço da internet
        val mine = s.getString("avatar_file", "").orEmpty().takeIf { it.isNotEmpty() && File(it).exists() }.orEmpty()
        val photos = HashMap<String, String>()
        try { val j = JSONObject(s.getString("photos", "{}")!!); for (k in j.keys()) j.optString(k).let { if (it.isNotEmpty() && File(it).exists()) photos[k] = it } } catch (_: Exception) {}
        return Snapshot(name, s.getString("nick", "").orEmpty(), s.getString("avatar", "").orEmpty(), friends, mine, photos)
    }
    fun saveProfile(c: Context, name: String, nick: String, avatar: String) { p(c).edit().putString("name", name).putString("nick", nick).putString("avatar", avatar).apply() }
    fun saveFriends(c: Context, friends: JSONArray) { p(c).edit().putString("friends", friends.toString()).apply() }
    fun saveMyPhoto(c: Context, path: String) { p(c).edit().putString("avatar_file", path).apply() }
    fun savePhotos(c: Context, photos: Map<String, String>) { p(c).edit().putString("photos", JSONObject(photos).toString()).apply() }
    fun clear(c: Context) { p(c).edit().clear().apply() }
}