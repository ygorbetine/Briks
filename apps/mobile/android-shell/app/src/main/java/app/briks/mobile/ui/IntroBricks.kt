package app.briks.mobile.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Abertura leve: os tijolos do logo entram, se encaixam num pequeno muro, brilham e se dissolvem sobre a própria tela do app.
 * Dura ~0,9 s, NÃO é uma tela à parte e não segura nada: não recebe toque (o app já aceita toque por baixo) e some sozinha.
 * Sem tijolos "de verdade" do ícone para não pesar: 14 retângulos arredondados com o degradê de acento do tema.
 */
class IntroBricks(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var progress = 0f
    private class Brick(val col: Int, val row: Int, val wUnits: Float, val sx: Float, val sy: Float, val rot: Float, val delay: Float)
    private val bricks: List<Brick>

    init {
        isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val rnd = java.util.Random(7)
        val list = ArrayList<Brick>()
        var n = 0
        for (row in 0 until 4) {
            val perRow = if (row % 2 == 0) 3 else 4          // fiada: linhas alternadas, como num muro de tijolos
            for (col in 0 until perRow) {
                val ang = rnd.nextDouble() * Math.PI * 2
                list += Brick(col, row, if (perRow == 4) 1f else 1.33f, Math.cos(ang).toFloat(), Math.sin(ang).toFloat(), (rnd.nextFloat() - 0.5f) * 220f, n * 0.016f)
                n++
            }
        }
        bricks = list
    }

    /** 0 a 1; público para renderizar quadros em teste. */
    fun setProgress(p: Float) { progress = p.coerceIn(0f, 1f); invalidate() }

    override fun onTouchEvent(event: android.view.MotionEvent?) = false

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        val unit = min(w, h) * 0.055f                // altura de um tijolo
        val bw = unit * 2.3f; val gap = unit * 0.14f
        val cx = w / 2f; val cy = h * 0.34f
        val p = progress
        val assemble = (p / 0.58f).coerceIn(0f, 1f)
        val dissolve = ((p - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val glow = (sin(((p - 0.45f) / 0.35f).coerceIn(0f, 1f) * Math.PI)).toFloat()
        // brilho atrás do muro
        if (glow > 0f) {
            val r = unit * 9f
            paint.shader = RadialGradient(cx, cy, r, intArrayOf(withAlpha(Brand.BLUE, (150 * glow).toInt()), withAlpha(Brand.VIOLET, (70 * glow).toInt()), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, r, paint); paint.shader = null
        }
        val rowsH = 4 * (unit + gap) - gap
        for (b in bricks) {
            val t = ((assemble - b.delay) / (1f - 0.22f)).coerceIn(0f, 1f)
            val e = easeOutBack(t)
            val perRow = if (b.row % 2 == 0) 3 else 4
            val rowW = perRow * (bw * (if (perRow == 4) 1f else 1.33f) / (if (perRow == 4) 1f else 1.33f)) + (perRow - 1) * gap
            val brickW = if (perRow == 3) bw * 1.33f else bw
            val totalW = perRow * brickW + (perRow - 1) * gap
            val tx = cx - totalW / 2f + b.col * (brickW + gap) + brickW / 2f
            val ty = cy - rowsH / 2f + (3 - b.row) * (unit + gap) + unit / 2f
            val fly = (1f - e) * max(w, h) * 0.55f
            val x = tx + b.sx * fly; val y = ty + b.sy * fly - dissolve * unit * 1.6f
            val s = 1f + dissolve * 0.22f
            val alpha = (min(1f, t * 2.2f) * (1f - dissolve)).coerceIn(0f, 1f)
            if (alpha <= 0.01f) continue
            cv.save()
            cv.translate(x, y); cv.rotate(b.rot * (1f - e)); cv.scale(s, s)
            rect.set(-brickW / 2f, -unit / 2f, brickW / 2f, unit / 2f)
            val mixT = (b.row * 3 + b.col) / 12f
            paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, withAlpha(Brand.BLUE, (255 * alpha).toInt()), withAlpha(Brand.VIOLET, (255 * alpha).toInt()), Shader.TileMode.CLAMP)
            paint.alpha = 255
            cv.drawRoundRect(rect, unit * 0.22f, unit * 0.22f, paint); paint.shader = null
            // reflexo no topo do tijolo, como o brilho do ícone
            paint.color = withAlpha(0xFFFFFF, (70 * alpha * (1f - mixT * 0.4f)).toInt())
            rect.set(rect.left + unit * 0.12f, rect.top + unit * 0.1f, rect.right - unit * 0.12f, rect.top + unit * 0.34f)
            cv.drawRoundRect(rect, unit * 0.12f, unit * 0.12f, paint)
            cv.restore()
        }
    }
    private fun easeOutBack(t: Float): Float { val c1 = 1.4f; val c3 = c1 + 1f; val u = t - 1f; return 1f + c3 * u * u * u + c1 * u * u }
    private fun withAlpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a.coerceIn(0, 255) shl 24)

    companion object {
        const val DURATION_MS = 900L
        /** Roda a abertura por cima de [root] e se remove sozinha. Sem animação (escala 0 nas opções do sistema), não faz nada. */
        fun run(c: Context, root: ViewGroup) {
            if (android.provider.Settings.Global.getFloat(c.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return
            val v = IntroBricks(c)
            root.addView(v, ViewGroup.LayoutParams(-1, -1))
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DURATION_MS; interpolator = DecelerateInterpolator(0.35f)
                addUpdateListener { v.setProgress(it.animatedValue as Float) }
                addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { (v.parent as? ViewGroup)?.removeView(v) } })
                start()
            }
        }
    }
}
