package app.briks.mobile.ui

import android.app.Activity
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
import java.time.Duration

/** A lista de Amigos não pode ser refeita enquanto desliza, nem perder a posição ao ser refeita. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class FriendsScrollTest {
    private var onlineFlip = false
    private fun host(a: Activity): UiHost = object : UiHost by RenderTest.FakeHost(a) {
        override val friends: List<Friend> get() = List(40) { i ->
            Friend(JSONObject().put("user_id", "$i").put("nick", "n$i").put("display_name", "Amigo $i").put("fingerprint", "fp$i"), if (i == 3) onlineFlip else i % 2 == 0)
        }
    }
    private fun scrollOf(v: View): ScrollView? = if (v is ScrollView) v else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { scrollOf(v.getChildAt(it)) } else null

    @Test fun naoRefazNemPerdePosicao() {
        RuntimeEnvironment.setQualifiers("+w411dp-h800dp-xxhdpi")
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        Themes.update { themeId = "violeta"; mode = "dark" }; Themes.apply(a)
        val h = host(a)
        val f = FriendsScreen(h) {}
        a.setContentView(f.view)
        val w = a.resources.displayMetrics.widthPixels; val hh = a.resources.displayMetrics.heightPixels
        f.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hh, View.MeasureSpec.EXACTLY)); f.view.layout(0, 0, w, hh)
        val sv = scrollOf(f.view)!!
        val list = sv.getChildAt(0) as ViewGroup
        assertTrue("a lista precisa rolar: lista=${list.height} sv=${sv.height} filhos=${list.childCount}", list.height > sv.height)
        sv.scrollTo(0, 600); ShadowLooper.idleMainLooper()
        val first = list.getChildAt(1)

        f.refresh()                                     // nada mudou: nenhum item é recriado
        assertSame(first, list.getChildAt(1))

        onlineFlip = true; f.refresh()                  // mudou DURANTE a rolagem: espera, não mexe
        assertSame(first, list.getChildAt(1)); assertEquals(600, sv.scrollY)

        ShadowLooper.idleMainLooper(900, java.util.concurrent.TimeUnit.MILLISECONDS)   // rolagem parou: agora refaz
        f.view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hh, View.MeasureSpec.EXACTLY)); f.view.layout(0, 0, w, hh)
        ShadowLooper.idleMainLooper()
        assertNotSame(first, list.getChildAt(1))
        assertTrue("posição mantida depois de refazer", sv.scrollY >= 590)
    }
}
