package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renderiza os avatares de presença (offline, online no PC, online só no celular) em PNG. Saída: A:\BRiskCall\downloads-samsung\pc-render\presenca\ */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PresenceRenderTest {
    @Test fun avatars() {
        RuntimeEnvironment.setQualifiers("+w360dp-h200dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Brand.INDIGO); setPadding(40, 40, 40, 40) }
        listOf(Triple("Offline", 2, false), Triple("Online no PC", 1, false), Triple("Só no celular", 1, true)).forEach { (n, st, mob) ->
            row.addView(act.avatar(72, n, "", st, mob).also { (it.layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, 60, 0) })
        }
        val w = 1080; val h = 360
        row.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        row.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        row.draw(Canvas(bmp))
        val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/presenca").apply { mkdirs() }
        File(out, "android-avatares-presenca.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
