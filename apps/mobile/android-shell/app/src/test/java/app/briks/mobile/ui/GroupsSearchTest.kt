package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Busca nos Grupos (nome e canais), busca única em Amigos (seção "Grupos") e fim da rolagem acima da barra. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class GroupsSearchTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/busca-celular").apply { mkdirs() }
    private fun snap(id: String, name: String, ch: String) = JSONObject().put("v", 1).put("group_id", id).put("name", name).put("owner_fp", "fp1").put("version", 1).put("ts", 1)
        .put("members", JSONArray().put(JSONObject().put("fp", "fp1").put("name", "Caroline Pereira").put("admin", true)).put(JSONObject().put("fp", "fp-eu").put("name", "Ygor Betine")))
        .put("channels", JSONArray().put(JSONObject().put("id", "geral-$id").put("name", ch).put("kind", "text")))
    private fun find(v: View, pred: (View) -> Boolean): View? { if (pred(v)) return v; if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }; return null }
    private fun texts(v: View, out: MutableList<String>) { if (v.visibility != View.VISIBLE) return; if (v is TextView) out += v.text.toString(); if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out) }
    private fun top(v: View): Float { var t = 0f; var x: View = v; while (true) { t += x.top + x.translationY; val p = x.parent as? ViewGroup ?: break; if (p.width == 0) break; t -= p.scrollY; x = p }; return t }
    private fun lay(root: View, w: Int, h: Int) { repeat(4) { ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS); fun f(v: View) { v.forceLayout(); if (v is ViewGroup) for (i in 0 until v.childCount) f(v.getChildAt(i)) }; f(root)
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); root.layout(0, 0, w, h) } }

    @Test fun buscaDeGrupos() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark" }; Themes.apply(a)
        GroupStore.sender = { _, _ -> }; GroupStore.clear(); GroupStore.init(a)
        for (i in 1..12) GroupStore.onEvent(JSONObject().put("ev", "sync.apply").put("kind", "group").put("snapshot", snap("g$i", if (i == 1) "UFFCraft" else if (i == 2) "Churrasco de sábado" else "Grupo $i", if (i == 3) "memes" else "geral")))
        val d = a.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        val shell = AppShell(GroupsRenderTest.Host(a), "groups"); a.setContentView(shell.view); lay(shell.view, w, h)
        fun shot(n: String) { val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); shell.view.draw(Canvas(b)); File(out, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        fun cardsText(): List<String> { val l = ArrayList<String>(); texts(shell.view, l); return l }
        val et = find(shell.view) { it is android.widget.EditText && it.hint?.toString() == "Buscar grupos e canais" } as android.widget.EditText

        // fim da rolagem: o último grupo fica acima da barra
        val sv = find(shell.view) { it is ScrollView && it.visibility == View.VISIBLE && it.height > 0 } as ScrollView
        sv.scrollTo(0, 100000); lay(shell.view, w, h)
        val navTop = top(find(shell.view) { it.contentDescription?.toString() == "Ajustes" }!!.parent as View)
        val lastCard = ((sv.getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup).let { it.getChildAt(it.childCount - 1) }
        assertTrue("último grupo atrás da barra (${top(lastCard) + lastCard.height} > $navTop)", top(lastCard) + lastCard.height <= navTop + 1)
        sv.scrollTo(0, 0)

        et.setText("CHURRASCO"); lay(shell.view, w, h)
        assertTrue(cardsText().contains("Churrasco de sábado")); assertFalse(cardsText().contains("UFFCraft")); shot("grupos-busca-nome")
        et.setText("memes"); lay(shell.view, w, h)                      // pelo nome do canal
        assertTrue(cardsText().contains("Grupo 3")); assertFalse(cardsText().contains("Grupo 4"))
        et.setText("sabado"); lay(shell.view, w, h)                      // sem acento
        assertTrue(cardsText().contains("Churrasco de sábado"))
        et.setText("zzzz"); lay(shell.view, w, h)
        assertTrue(cardsText().contains("Nenhum resultado")); shot("grupos-sem-resultado")
        find(shell.view) { (it as? TextView)?.text?.toString() == "Limpar busca" }!!.performClick(); lay(shell.view, w, h)
        assertEquals("", et.text.toString()); assertTrue(cardsText().contains("UFFCraft"))

        // busca única: em Amigos, "uff" também mostra a seção Grupos
        val s2 = AppShell(GroupsRenderTest.Host(a), "friends"); a.setContentView(s2.view); lay(s2.view, w, h)
        val fe = find(s2.view) { it is android.widget.EditText } as android.widget.EditText
        fe.setText("uff"); lay(s2.view, w, h)
        val t = ArrayList<String>(); texts(s2.view, t)
        assertTrue("seção Grupos ausente: $t", t.any { it.startsWith("Grupos") }); assertTrue(t.contains("UFFCraft"))
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); s2.view.draw(Canvas(b)); File(out, "busca-unica.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
