package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Gera as propostas de arranjo de blocos (só imagens para o usuário escolher). Saída: pc-render\janelas-celular\propostas\ */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DockProposalsTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/janelas-celular/propostas").apply { mkdirs() }

    private fun shot(name: String, w: Int, h: Int, layout: String, act: (AppShell) -> Unit = {}) {
        RuntimeEnvironment.setQualifiers("+w${w}dp-h${h}dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark"; textStep = 1; radius = 1; density = 1; accent = 0 }; Themes.apply(a)
        val shell = AppShell(RenderTest.FakeHost(a, true), "space")
        a.setContentView(shell.view)
        val d = a.resources.displayMetrics.density; val pw = (w * d).toInt(); val ph = (h * d).toInt()
        fun pass() { repeat(3) { ShadowLooper.idleMainLooper(); fun f(v: View) { v.forceLayout(); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) f(v.getChildAt(i)) }; f(shell.view)
            shell.view.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY)); shell.view.layout(0, 0, pw, ph) } }
        pass(); shell.dockScreen.layout.setLayoutText(layout); pass(); act(shell); shell.dockScreen.layout.finishAnimations(); pass()
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888); shell.view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun propostas() {
        val all = listOf("amigos", "chamada", "conversa", "membros", "transmissao")
        // 1 empilhados com divisória arrastável
        shot("1-empilhados-retrato", 411, 891, "V(0.34,L(amigos),V(0.5,L(chamada),L(conversa)))") { it.dockScreen.layout.debugResize(0, 0.34f) }
        shot("1-empilhados-paisagem", 891, 411, "H(0.30,L(amigos),H(0.5,L(chamada),L(conversa)))") { it.dockScreen.layout.debugResize(0, 0.30f) }
        // 2 chamada em cima, conversa embaixo
        shot("2-chamada-e-conversa-retrato", 411, 891, "V(0.36,L(chamada),L(conversa))")
        shot("2-chamada-e-conversa-paisagem", 891, 411, "H(0.42,L(chamada),L(conversa))")
        // 3 grade 2x2
        shot("3-grade-2x2-retrato", 411, 891, "V(0.5,H(0.5,L(amigos),L(chamada)),H(0.5,L(conversa),L(membros)))")
        shot("3-grade-2x2-paisagem", 891, 411, "V(0.5,H(0.5,L(amigos),L(chamada)),H(0.5,L(conversa),L(membros)))")
        // 4 bloco principal com faixa lateral
        shot("4-principal-e-faixa-retrato", 411, 891, "H(0.30,L(amigos),V(0.45,L(chamada),L(conversa)))")
        shot("4-principal-e-faixa-paisagem", 891, 411, "H(0.22,L(amigos),V(0.5,L(chamada),L(conversa)))")
        // 5 arrastando com zona de destino em destaque
        shot("5-arrastando-retrato", 411, 891, "V(0.40,L(amigos),V(0.5,L(chamada),L(conversa)))") { s -> val l = s.dockScreen.layout; l.debugDrag("conversa", l.width * 0.06f, l.height * 0.15f) }
        shot("5-arrastando-paisagem", 891, 411, "H(0.30,L(amigos),H(0.5,L(chamada),L(conversa)))") { s -> val l = s.dockScreen.layout; l.debugDrag("conversa", l.width * 0.55f, l.height * 0.08f) }
    }
}
