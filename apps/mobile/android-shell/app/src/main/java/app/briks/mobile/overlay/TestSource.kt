package app.briks.mobile.overlay

import android.graphics.*
import android.view.Surface

/** Fonte de teste do overlay (barras de cor animadas) usada em Configurações > Overlay > "Testar janela" enquanto a transmissão real não está plugada. */
class TestSource : StreamSource {
    override val title = "Teste de transmissão"
    override val aspect = 16f / 9f
    @Volatile private var run = false
    private var th: Thread? = null
    override fun attach(surface: Surface, width: Int, height: Int) {
        detach(); run = true
        th = Thread {
            val p = Paint(Paint.ANTI_ALIAS_FLAG); var t = 0
            while (run) {
                try {
                    val cv = surface.lockCanvas(null) ?: break
                    val w = cv.width.toFloat(); val h = cv.height.toFloat()
                    cv.drawColor(0xFF10143A.toInt())
                    p.color = Color.HSVToColor(floatArrayOf((t * 3 % 360).toFloat(), 0.6f, 0.9f))
                    cv.drawRect(0f, 0f, w * ((t % 100) / 100f), h * 0.12f, p)
                    p.color = Color.WHITE; p.textSize = h * 0.14f; p.textAlign = Paint.Align.CENTER
                    cv.drawText("Briks · overlay", w / 2, h / 2, p)
                    p.textSize = h * 0.08f; cv.drawText("quadro $t", w / 2, h * 0.65f, p)
                    surface.unlockCanvasAndPost(cv)
                } catch (_: Exception) { break }
                t++; try { Thread.sleep(33) } catch (_: InterruptedException) { break }
            }
        }.also { it.isDaemon = true; it.start() }
    }
    override fun detach() { run = false; th?.interrupt(); th = null }
}
