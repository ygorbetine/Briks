package app.briks.mobile.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import app.briks.mobile.MainActivity
import org.json.JSONObject

/**
 * Modo demonstração, só no APK de desenvolvimento (debuggable): serve para fotografar as telas sem depender de amigos reais.
 * Uso: adb shell am start -n app.briks.mobile/.MainActivity --ez demo true --es tab friends|call|settings --ez incall true --ei chat 0
 * No APK de lançamento (não debuggable) este código não faz nada.
 */
object DemoMode {
    fun maybeStart(a: MainActivity, i: Intent?) {
        if (a.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        if (i == null || !i.getBooleanExtra("demo", false)) return
        fun fr(id: String, nick: String, name: String, on: Boolean, fp: String) =
            Friend(JSONObject().put("user_id", id).put("nick", nick).put("display_name", name).put("fingerprint", fp), on)
        val friends = listOf(
            fr("1", "luchiin", "Caroline Pereira", true, "fp1"), fr("2", "diozne", "Enzo Benvengo", true, "fp2"),
            fr("3", "jvcourty", "João Victor Courty", true, "fp3"), fr("4", "faustini", "Rafael", false, "fp4"),
            fr("5", "stickerjoy99", "Stickerjoy99", false, "fp5"), fr("6", "vinicin", "Vinicius Soares Gallier", true, "fp6"),
        )
        val t0 = System.currentTimeMillis() - 12 * 60_000
        val chat = listOf(
            Msg(false, "Caroline", "E aí! Vai entrar na call hoje à noite?", t0), Msg(true, "Você", "Vou sim, só terminar uma coisa aqui", t0 + 60_000),
            Msg(true, "Você", "Cria a sala e me manda o nome", t0 + 75_000), Msg(false, "Caroline", "sala-teste, igual da última vez", t0 + 5 * 60_000),
            Msg(false, "Caroline", "Traz o João também 😄", t0 + 5 * 60_000 + 20_000), Msg(true, "Você", "Fechado, já chamo ele.", t0 + 10 * 60_000),
        )
        val p1 = Peer("p1").apply { name = "Caroline Pereira"; fp = "fp1"; state = "autenticado"; level = 0.4f }
        val p2 = Peer("p2").apply { name = "Enzo Benvengo"; fp = "fp2"; state = "autenticado"; micOff = true }
        val p3 = Peer("p3").apply { name = "João Victor Courty"; fp = "fp3"; state = "autenticado"; deaf = true; micOff = true }
        a.demoApply(friends, mapOf("fp1" to chat), listOf(p1, p2, p3), i.getBooleanExtra("incall", false), i.getStringExtra("tab") ?: "friends", i.getIntExtra("chat", -1), "Ygor Betine")
    }
}
