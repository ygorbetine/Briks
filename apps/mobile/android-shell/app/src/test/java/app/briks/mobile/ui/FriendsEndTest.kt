package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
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

/** No AppShell real: rolando até o fim, o último amigo fica inteiro acima da barra de abas. Também renderiza a busca. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class FriendsEndTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/busca-celular").apply { mkdirs() }
    private fun host(a: Activity, n: Int): UiHost = object : UiHost by RenderTest.FakeHost(a) {
        override val friends: List<Friend> get() = List(n) { i -> Friend(JSONObject().put("user_id", "$i").put("nick", "n$i").put("display_name", if (i == 0) "João Ávila" else "Amigo $i").put("fingerprint", "fp$i"), i % 3 == 0) }
    }
    private fun top(v: View): Float { var t = 0f; var x: View = v; while (true) { t += x.top + x.translationY; val p = x.parent as? ViewGroup ?: break; if (p.width == 0) break; t -= p.scrollY; x = p }; return t }
    private fun find(v: View, pred: (View) -> Boolean): View? { if (pred(v)) return v; if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }; return null }
    private fun lay(root: View, w: Int, h: Int) { repeat(4) { ShadowLooper.idleMainLooper(); fun f(v: View) { v.forceLayout(); if (v is ViewGroup) for (i in 0 until v.childCount) f(v.getChildAt(i)) }; f(root)
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); root.layout(0, 0, w, h) } }

    private fun setup(n: Int): Triple<AppShell, Activity, IntArray> {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark" }; Themes.apply(a)
        val shell = AppShell(host(a, n), "friends"); a.setContentView(shell.view)
        val d = a.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        lay(shell.view, w, h); return Triple(shell, a, intArrayOf(w, h))
    }

    @Test fun ultimoAmigoFicaAcimaDaBarra() {
        val (shell, _, wh) = setup(14)
        val sv = find(shell.view) { it is ScrollView && it.visibility == View.VISIBLE && it.height > 0 } as ScrollView
        sv.scrollTo(0, 100000); lay(shell.view, wh[0], wh[1])
        val navItem = find(shell.view) { it.contentDescription?.toString() == "Ajustes" }!!
        val navTop = top(navItem.parent as View)
        val list = (sv.getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup
        val last = list.getChildAt(list.childCount - 1)
        val lastBottom = top(last) + last.height
        assertTrue("último amigo (fim ${lastBottom}) atrás da barra (topo ${navTop})", lastBottom <= navTop + 1)
    }

    /** Lista só um pouco mais baixa que a tela: o dedo arrastando em cima de um cartão precisa rolar. */
    @Test fun arrastarRolaQuandoAListaQuaseCabe() {
        var testados = 0
        for (n in 5..11) {
            val (shell, _, wh) = setup(n)
            val sv = find(shell.view) { it is ScrollView && it.visibility == View.VISIBLE && it.height > 0 } as ScrollView
            val navTop = top(find(shell.view) { it.contentDescription?.toString() == "Ajustes" }!!.parent as View)
            val list = (sv.getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup
            val last = list.getChildAt(list.childCount - 1)
            if (top(last) + last.height <= navTop) continue      // cabe inteira acima da barra: não precisa rolar
            testados++
            val x = wh[0] / 2f; val t0 = android.os.SystemClock.uptimeMillis()
            fun ev(a: Int, y: Float, dt: Long) { val e = android.view.MotionEvent.obtain(t0, t0 + dt, a, x, y, 0); sv.dispatchTouchEvent(e); e.recycle() }
            ev(android.view.MotionEvent.ACTION_DOWN, wh[1] * 0.6f, 0)
            for (i in 1..10) ev(android.view.MotionEvent.ACTION_MOVE, wh[1] * (0.6f - 0.03f * i), i * 16L)
            ev(android.view.MotionEvent.ACTION_UP, wh[1] * 0.3f, 180)
            assertTrue("com $n amigos o arrasto não rolou", sv.scrollY > 0)
        }
        assertTrue("nenhum caso precisou rolar", testados > 0)
    }

    @Test fun buscaFiltraEMostraSemResultado() {
        val (shell, a, wh) = setup(14)
        val et = find(shell.view) { it is android.widget.EditText } as android.widget.EditText
        fun shot(name: String) { val b = Bitmap.createBitmap(wh[0], wh[1], Bitmap.Config.ARGB_8888); shell.view.draw(Canvas(b)); File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        fun cards() = (find(shell.view) { it is ScrollView && it.visibility == View.VISIBLE && it.height > 0 } as ScrollView).let { ((it.getChildAt(0) as ViewGroup).getChildAt(2) as ViewGroup) }
        et.setText("joao"); lay(shell.view, wh[0], wh[1])      // acento e maiúscula: "João Ávila"
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); lay(shell.view, wh[0], wh[1])
        assertEquals("só o João", 2, cards().childCount)         // título de seção + 1 cartão
        shot("busca-com-resultado")
        et.setText("zzzz"); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); lay(shell.view, wh[0], wh[1])
        assertNotNull("Nenhum resultado", find(cards()) { (it as? android.widget.TextView)?.text?.toString() == "Nenhum resultado" })
        shot("busca-sem-resultado")
        val limpar = find(cards()) { (it as? android.widget.TextView)?.text?.toString() == "Limpar busca" }!!
        limpar.performClick(); ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS); lay(shell.view, wh[0], wh[1])
        assertEquals("", et.text.toString()); assertTrue(cards().childCount > 5)
    }
}
