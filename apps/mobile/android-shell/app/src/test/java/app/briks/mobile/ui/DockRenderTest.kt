package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import app.briks.mobile.ui.dock.Dock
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

/** Renders dos estados da aba Espaço (blocos): padrão, redimensionando, arrastando, adicionando, fechado; retrato, 320dp e paisagem. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DockRenderTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/janelas-celular").apply { mkdirs() }

    private fun shot(name: String, wDp: Int = 411, hDp: Int = 891, theme: String = "violeta", room: Boolean = true, act: (AppShell) -> Unit = {}): AppShell {
        RuntimeEnvironment.setQualifiers("+w${wDp}dp-h${hDp}dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = theme; mode = "dark"; textStep = 1; radius = 1; density = 1; accent = 0 }
        Themes.apply(a)
        val shell = AppShell(RenderTest.FakeHost(a, room), "space")
        a.setContentView(shell.view)
        val d = a.resources.displayMetrics.density
        val w = (wDp * d).toInt(); val h = (hDp * d).toInt()
        fun pass() {
            repeat(3) {
                ShadowLooper.idleMainLooper()
                fun force(v: View) { v.forceLayout(); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) force(v.getChildAt(i)) }
                force(shell.view)
                shell.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                shell.view.layout(0, 0, w, h)
            }
        }
        pass(); act(shell); shell.dockScreen.layout.finishAnimations(); pass()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        shell.view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return shell
    }

    @Test fun estados() {
        val base = shot("1-padrao")
        val d0 = base.dockScreen.layout
        assertEquals(3, d0.count)
        shot("2-redimensionando") { it.dockScreen.layout.debugResize(0, 0.62f) }
        shot("3-arrastando") { s ->
            val l = s.dockScreen.layout
            // levanta a Conversa e leva à borda esquerda do bloco Amigos (zona esquerda da prévia)
            l.debugDrag("conversa", l.width * 0.05f, l.height * 0.15f)
        }
        shot("4-adicionando") { it.dockScreen.showMenu() }
        val fechado = shot("5-fechado") { it.dockScreen.layout.closePanel("chamada") }
        assertEquals(2, fechado.dockScreen.layout.count)
        // layout lembrado: uma tela nova abre com o mesmo arranjo (2 blocos)
        val again = shot("5b-reaberto-lembrado")
        assertEquals(2, again.dockScreen.layout.count)
        assertEquals(Dock.encode(fechado.dockScreen.layout.let { Dock.decode(it.layoutText(), setOf("amigos", "chamada", "conversa", "membros", "transmissao"))!! }), again.dockScreen.layout.layoutText())
    }

    @Test fun adicionarTodos() {
        shot("6-todos-os-blocos") { s -> val l = s.dockScreen.layout; l.addPanel("membros"); l.addPanel("transmissao") }
    }

    @Test fun tamanhos() {
        shot("7-pequena-320", 320, 568)
        shot("8-paisagem", 891, 411)
        shot("9-tablet", 800, 1280)
        shot("10-claro-fora-da-chamada", 411, 891, "becine", false)
    }
}
