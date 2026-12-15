package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import app.briks.mobile.ui.dock.*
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

/** Os 4 layouts prontos, em celular pequeno, Samsung e paisagem: nenhum controle da chamada pode ficar cortado. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DockLandscapeTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/janelas-celular/paisagem").apply { mkdirs() }
    private val cds = listOf("Microfone", "Ouvir", "Sair da sala")

    private fun find(v: View, cd: String, acc: MutableList<View>) { if (v.contentDescription?.toString() == cd && shownChain(v)) acc += v; if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), cd, acc) }
    private fun shownChain(v: View): Boolean { var x: View? = v; while (x != null) { if (x.visibility != View.VISIBLE) return false; x = x.parent as? View }; return true }
    /** Retângulo do controle na tela, já recortado pelos pais; o controle precisa estar 100% dentro. */
    private fun fullyVisible(v: View): Boolean {
        // coordenadas na raiz, recortando pelo retângulo de cada pai (descontando rolagem)
        var l = 0f; var t = 0f; val w = v.width.toFloat(); val h = v.height.toFloat()
        var cl = Float.NEGATIVE_INFINITY; var ct = Float.NEGATIVE_INFINITY; var cr = Float.POSITIVE_INFINITY; var cb = Float.POSITIVE_INFINITY
        var x: View = v
        while (true) {
            l += x.left + x.translationX; t += x.top + x.translationY
            val p = x.parent as? ViewGroup ?: break
            if (p.width == 0 || p.parent !is View) break
            l -= p.scrollX; t -= p.scrollY
            // pai recorta o filho (retângulo do pai, no sistema do avô — acumulado depois); guardamos como limites no sistema atual
            val pl = -p.scrollX.toFloat(); val pt = -p.scrollY.toFloat()
            // converte o retângulo do pai (0..w,0..h no seu sistema) para o sistema da raiz somando as posições dos ancestrais
            var ox = 0f; var oy = 0f; var q: View = p
            while (true) { val pp = q.parent as? ViewGroup ?: break; if (pp.width == 0) break; ox += q.left + q.translationX - pp.scrollX; oy += q.top + q.translationY - pp.scrollY; q = pp }
            if (p.clipChildren || p is android.widget.ScrollView) { cl = maxOf(cl, ox); ct = maxOf(ct, oy); cr = minOf(cr, ox + p.width); cb = minOf(cb, oy + p.height) }
            x = p
        }
        return l >= cl - 1 && t >= ct - 1 && l + w <= cr + 1 && t + h <= cb + 1
    }
    private fun run(name: String, wdp: Int, hdp: Int, preset: String) {
        RuntimeEnvironment.setQualifiers("+w${wdp}dp-h${hdp}dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark"; textStep = 1; radius = 1; density = 1; accent = 0 }; Themes.apply(a)
        val shell = AppShell(RenderTest.FakeHost(a, true), "space")
        a.setContentView(shell.view)
        val d = a.resources.displayMetrics.density; val pw = (wdp * d).toInt(); val ph = (hdp * d).toInt()
        fun pass() { repeat(3) { ShadowLooper.idleMainLooper(); fun f(v: View) { v.forceLayout(); if (v is ViewGroup) for (i in 0 until v.childCount) f(v.getChildAt(i)) }; f(shell.view)
            shell.view.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY)); shell.view.layout(0, 0, pw, ph) } }
        pass(); shell.dockScreen.layout.applyPreset(Presets.find(preset)!!); shell.dockScreen.layout.finishAnimations(); pass()
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888); shell.view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (cd in cds) {
            val l = ArrayList<View>(); find(shell.view, cd, l)
            assertTrue("$name: controle '$cd' ausente", l.isNotEmpty())
            l.forEach { assertTrue("$name: controle '$cd' cortado (${it.width}x${it.height})", fullyVisible(it)) }
        }
    }

    @Test fun todosOsPresetsEmTodosOsTamanhos() {
        val sizes = listOf("360x640" to (360 to 640), "samsung" to (411 to 891), "paisagem-640x360" to (640 to 360), "paisagem-891x411" to (891 to 411))
        for ((sn, wh) in sizes) for (p in Presets.ALL) run("${p.id}-$sn", wh.first, wh.second, p.id)
    }
}
