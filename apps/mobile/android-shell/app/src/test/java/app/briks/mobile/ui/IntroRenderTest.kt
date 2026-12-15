package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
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

/** Quadros da abertura leve sobre a tela de Amigos (tema atual). Saída: pc-render\abertura-celular\ */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class IntroRenderTest {
    private val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/abertura-celular").apply { mkdirs() }

    @Test fun quadros() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark"; textStep = 1; radius = 1; density = 1; accent = 0 }; Themes.apply(a)
        val shell = AppShell(RenderTest.FakeHost(a), "friends")
        val root = FrameLayout(a); root.addView(shell.view, FrameLayout.LayoutParams(-1, -1))
        val intro = IntroBricks(a); root.addView(intro, FrameLayout.LayoutParams(-1, -1))
        a.setContentView(root)
        val d = a.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        fun lay() { repeat(2) { ShadowLooper.idleMainLooper(); root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); root.layout(0, 0, w, h) } }
        lay()
        val ps = listOf(0f, 0.15f, 0.3f, 0.45f, 0.6f, 0.75f, 0.88f, 1f)
        val frames = ps.map { p ->
            intro.setProgress(p)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); root.draw(Canvas(bmp)); bmp
        }
        frames.forEachIndexed { i, b -> File(out, "quadro-${i + 1}-${(ps[i] * 100).toInt()}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        // o primeiro quadro (antes de começar) e o último (já dissolvido) são só a tela de Amigos: a abertura não deixa resíduo
        val first = frames.first(); val last = frames.last()
        var diff = 0L; for (y in 0 until h step 7) for (x in 0 until w step 7) if (first.getPixel(x, y) != last.getPixel(x, y)) diff++
        assertEquals("sem resíduo ao final", 0L, diff)
        // não recebe toque
        assertFalse(intro.isClickable); assertFalse(intro.onTouchEvent(null))
    }
}
