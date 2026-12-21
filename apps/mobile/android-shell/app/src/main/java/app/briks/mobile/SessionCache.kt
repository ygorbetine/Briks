package app.briks.mobile

import android.content.Context
import org.json.JSONArray

/** Perfil e amigos da última sessão (armazenamento privado do app; sem token nem e-mail). Some ao sair da conta. */
object SessionCache {
    class Snapshot(val name: String, val nick: String, val avatar: String, val friends: JSONArray)
    private fun p(c: Context) = c.getSharedPreferences("briks_session", Context.MODE_PRIVATE)
    fun load(c: Context): Snapshot? {
        val s = p(c); val name = s.getString("name", null) ?: return null
        val friends = try { JSONArray(s.getString("friends", "[]")) } catch (_: Exception) { JSONArray() }
        return Snapshot(name, s.getString("nick", "").orEmpty(), s.getString("avatar", "").orEmpty(), friends)
    }
    fun saveProfile(c: Context, name: String, nick: String, avatar: String) { p(c).edit().putString("name", name).putString("nick", nick).putString("avatar", avatar).apply() }
    fun saveFriends(c: Context, friends: JSONArray) { p(c).edit().putString("friends", friends.toString()).apply() }
    fun clear(c: Context) { p(c).edit().clear().apply() }
}