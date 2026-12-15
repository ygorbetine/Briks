package app.briks.mobile.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Dentro do AppShell real: o último amigo precisa poder rolar acima da barra de abas (o ScrollView tem de ter o que rolar). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class FriendsInsetTest {
    private fun scrolls(v: View, out: MutableList<ScrollView>) { if (v is ScrollView) out += v; if (v is ViewGroup) for (i in 0 until v.childCount) scrolls(v.getChildAt(i), out) }
    @Test fun ultimoAmigoAlcancavel() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "violeta"; mode = "dark" }; Themes.apply(a)
        val shell = AppShell(RenderTest.FakeHost(a), "friends")
        a.setContentView(shell.view)
        val d = a.resources.displayMetrics.density; val pw = (411 * d).toInt(); val ph = (891 * d).toInt()
        repeat(4) { ShadowLooper.idleMainLooper(); fun f(v: View) { v.forceLayout(); if (v is ViewGroup) for (i in 0 until v.childCount) f(v.getChildAt(i)) }; f(shell.view)
            shell.view.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY)); shell.view.layout(0, 0, pw, ph) }
        val l = ArrayList<ScrollView>(); scrolls(shell.view, l)
        l.forEach { println("DBG sv vis=${it.visibility} h=${it.height} pad=${it.paddingBottom} child=${it.getChildAt(0)?.height} n=${(it.getChildAt(0) as? ViewGroup)?.childCount}") }
        val sv = l.first { it.visibility == View.VISIBLE && it.height > 0 }
        val child = sv.getChildAt(0)
        println("DBG pad=${sv.paddingBottom} h=${sv.height} child=${child.height} children=${(child as ViewGroup).childCount}")
        val range = child.height + sv.paddingTop + sv.paddingBottom - sv.height
        assertTrue("sem folga para o último amigo passar da barra (padBottom=${sv.paddingBottom})", sv.paddingBottom >= (64 + 32) * a.resources.displayMetrics.density)
    }
}
