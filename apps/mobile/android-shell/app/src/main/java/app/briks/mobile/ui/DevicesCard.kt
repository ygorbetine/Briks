package app.briks.mobile.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.briks.mobile.R
import org.json.JSONObject

/** Um aparelho ligado à conta (computador ou celular), como o core devolve em `account.devices`. */
data class DeviceInfo(val peer: String, val name: String, val kind: String, val used: String)

/** Estado da lista "Aparelhos ligados à sua conta" (compartilhado entre a MainActivity, que recebe o evento, e a tela de Ajustes). */
object DevicesState {
    var have = false
    var remote = false
    var current = ""
    var list: List<DeviceInfo> = emptyList()
    var confirm = ""          // peer esperando o segundo toque em "Confirmar"
    var message = ""
    var askedAt = 0L

    fun fromEvent(e: JSONObject) {
        have = true; remote = e.optBoolean("remote"); current = e.optString("current"); confirm = ""
        val a = e.optJSONArray("devices")
        list = if (a == null) emptyList() else (0 until a.length()).map {
            val d = a.getJSONObject(it)
            val iso = d.optString("last_used_at")
            // "2026-12-15T10:20:30Z" -> "15/12/2026"; sem data válida, vazio
            val used = if (iso.length >= 10 && iso[4] == '-' && iso[7] == '-') "${iso.substring(8, 10)}/${iso.substring(5, 7)}/${iso.substring(0, 4)}" else ""
            DeviceInfo(d.optString("peer_id"), d.optString("device_name"), if (d.optString("device_kind") == "mobile") "mobile" else "desktop", used)
        }
    }
}

/** Cartão "Aparelhos ligados à sua conta": computadores (monitor) e celulares (telefone); "(este)" no atual e Revogar nos outros. */
fun devicesCard(c: android.app.Activity, revokeDevice: (String) -> Unit, onChange: () -> Unit): View? {
    if (!DevicesState.have || !DevicesState.remote) return null
    val card = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); background = c.glass(18f) }
    card.addView(c.label("Aparelhos ligados à sua conta", 13f, Brand.DIM, medium = true))
    if (DevicesState.list.isEmpty()) card.addView(c.label("Nenhum aparelho registrado ainda.", 13f, Brand.DIM).apply { setPadding(0, c.dp(8), 0, 0) })
    for (d in DevicesState.list) {
        val cur = d.peer == DevicesState.current
        val asking = !cur && d.peer == DevicesState.confirm
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, c.dp(12), 0, 0) }
        row.addView(c.icon(if (d.kind == "mobile") R.drawable.ic_phone else R.drawable.ic_monitor, if (cur) Brand.ONLINE else Brand.DIM, 22))
        val tx = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(12), 0, c.dp(8), 0) }
        val nm = d.name.ifEmpty { if (d.kind == "mobile") "Celular sem nome" else "Computador sem nome" } + if (cur) " (este)" else ""
        tx.addView(c.label(nm, 15f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        tx.addView(c.label(if (d.used.isNotEmpty()) "Último uso em ${d.used}" else "Sem uso registrado", 12f, Brand.DIM).apply { setPadding(0, c.dp(2), 0, 0) })
        row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
        if (!cur && !asking) row.addView(c.glassButton("Revogar", Brand.INK, 14f) { DevicesState.confirm = d.peer; DevicesState.message = ""; onChange() }.apply { minHeight = c.dp(40) })
        if (!cur && asking) {
            row.addView(c.glassButton("Confirmar", Brand.DANGER, 14f) { DevicesState.confirm = ""; DevicesState.message = "Desconectando…"; revokeDevice(d.peer); onChange() }.apply { minHeight = c.dp(40) })
        }
        card.addView(row)
    }
    card.addView(c.label("Revogar tira o aparelho da conta: ele perde o acesso às salas de chamada.", 12f, Brand.DIM).apply { setPadding(0, c.dp(12), 0, 0); setLineSpacing(0f, 1.1f) })
    if (DevicesState.message.isNotEmpty()) card.addView(c.label(DevicesState.message, 12f, Brand.LINK).apply { setPadding(0, c.dp(6), 0, 0) })
    return card
}
