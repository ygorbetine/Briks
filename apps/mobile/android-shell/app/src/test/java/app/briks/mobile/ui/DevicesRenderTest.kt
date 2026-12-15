package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renderiza o cartão "Aparelhos ligados à sua conta" (PC, este celular, outro celular) em PNG. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DevicesRenderTest {
    @Test fun card() {
        RuntimeEnvironment.setQualifiers("+w360dp-h420dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        DevicesState.fromEvent(JSONObject("""{"remote":true,"current":"ph1","devices":[
            {"peer_id":"ph1","device_name":"Samsung SM-S731B","device_kind":"mobile","last_used_at":"2026-12-15T10:20:30Z"},
            {"peer_id":"pc1","device_name":"BECINE_ATLAS_23","device_kind":"desktop","last_used_at":"2026-12-15T09:00:00Z"},
            {"peer_id":"ph2","device_name":"Pixel 8","device_kind":"mobile","last_used_at":"2026-12-14T22:10:00Z"},
            {"peer_id":"pc2","device_name":"","last_used_at":"2026-12-10T08:00:00Z"}]}"""))
        DevicesState.confirm = "ph2"
        val card = devicesCard(act, {}, {})!!
        val root = LinearLayout(act).apply { setBackgroundColor(Brand.INDIGO); setPadding(40, 40, 40, 40); addView(card, LinearLayout.LayoutParams(-1, -2)) }
        val w = 1080; val h = 1300
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, w, root.measuredHeight)
        val bmp = Bitmap.createBitmap(w, root.measuredHeight, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File(System.getenv("RENDER_OUT") ?: "A:/BRiskCall/downloads-samsung/pc-render/presenca").apply { mkdirs() }
        File(out, "android-aparelhos-conta.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // sem a 0009/0016 no servidor o cartão some
        DevicesState.remote = false
        assert(devicesCard(act, {}, {}) == null)
    }
}
