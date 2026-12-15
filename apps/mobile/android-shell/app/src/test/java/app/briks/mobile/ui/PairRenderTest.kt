package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** "Ligar ao meu computador": o QR gerado pelo core em Rust é lido pelo ZXing do celular, e as telas saem em PNG (A:\BRiskCall\downloads-samsung\pc-render\ligar-celular\). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PairRenderTest {
    private val out = File(System.getenv("RENDER_OUT_PAIR") ?: "A:/BRiskCall/downloads-samsung/pc-render/ligar-celular").apply { mkdirs() }

    private fun shot(name: String, view: View, w: Int, h: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); view.layout(0, 0, w, h)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(bmp).also { it.drawColor(Brand.NIGHT); view.draw(it) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun zxingReadsTheQrMadeByTheCore() {
        val f = File(System.getenv("PAIR_QR_SAMPLE") ?: "C:/Users/YgorM/AppData/Local/Temp/claude/s/817114172816/scratchpad/qr-sample.txt")
        if (!f.exists()) return   // amostra gerada por `cargo test dump_qr_sample` (accounts/pairing.rs)
        val lines = f.readLines().filter { it.isNotBlank() }
        val text = lines[0]; val m = lines.drop(1); val n = m.size
        val mod = 8; val q = 4; val w = (n + 2 * q) * mod
        val y = ByteArray(w * w) { 0xFF.toByte() }
        for (r in 0 until n) for (c in 0 until n) if (m[r][c] == '1') for (dy in 0 until mod) for (dx in 0 until mod) y[((r + q) * mod + dy) * w + (c + q) * mod + dx] = 0
        assertEquals(text, QrDecode.decode(y, w, w, w))
        assertNull(QrDecode.decode(ByteArray(w * w) { 0x80.toByte() }, w, w, w))   // quadro sem QR
        // PNG do QR do desktop (a mesma matriz que a tela do Briks desenha)
        val bmp = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        for (i in 0 until w) for (j in 0 until w) bmp.setPixel(j, i, if (y[i * w + j].toInt() == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        File(out, "desktop-qr.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun screens() {
        RuntimeEnvironment.setQualifiers("+w411dp-h891dp-xxhdpi")
        val act = Robolectric.buildActivity(Activity::class.java).create().get()
        Themes.update { themeId = "becine"; mode = "dark" }; Themes.apply(act)
        val d = act.resources.displayMetrics.density; val w = (411 * d).toInt(); val h = (891 * d).toInt()
        val ui = PairUi(act, onCode = {}, onTwelve = {}, onClose = {})
        shot("celular-leitor", ui.root, w, h)
        ui.waiting("4821"); shot("celular-aguardando", PairUi(act, {}, {}, {}).also { it.waiting("4821") }.root, w, h)
        shot("celular-sem-camera", PairUi(act, {}, {}, {}).also { it.noCamera("Sem permissão da câmera. Digite o código de 6 dígitos abaixo.") }.root, w, h)
        shot("celular-erro", PairUi(act, {}, {}, {}).also { it.status("Pareamento não encontrado: o código está errado, venceu (5 minutos) ou já foi usado.", true) }.root, w, h)
    }
}
