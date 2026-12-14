package app.briks.mobile.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View

/**
 * Tokens de design do app (mesma identidade do desktop e da tela de login):
 *  - fundo: gradiente noite → índigo → crepúsculo, brilho azul no alto e roxo embaixo à direita;
 *  - superfícies: "vidro" (branco 8% com contorno branco 12%), sem sombras (nada vaza em canto curvo);
 *  - destaque: gradiente azul → violeta; presença verde #57D28B; perigo/mudo vermelho #E95555;
 *  - raios: campo 16, cartão 18, bolha 20 (canto da "cauda" 6), pílula da barra 28, círculos 50%;
 *  - espaçamento em múltiplos de 4dp (4, 8, 12, 16, 24); texto: sans-serif-medium nos títulos, regular no corpo.
 */
object Brand {
    const val NIGHT = 0xFF070A1C.toInt()
    const val INDIGO = 0xFF141052.toInt()
    const val DUSK = 0xFF1F1160.toInt()
    const val BLUE = 0xFF3B82F6.toInt()
    const val VIOLET = 0xFF8B5CF6.toInt()
    const val BLURPLE = 0xFF5865F2.toInt()
    const val INK = 0xFFF2F4FF.toInt()
    const val DIM = 0xFFA4ABD6.toInt()
    const val FAINT = 0x99A4ABD6.toInt()
    const val WARN = 0xFFFFC46B.toInt()
    const val ONLINE = 0xFF57D28B.toInt()
    const val DANGER = 0xFFE95555.toInt()
    const val GLASS = 0x14FFFFFF
    const val GLASS_STRONG = 0x24FFFFFF
    const val GLASS_STROKE = 0x1FFFFFFF
    const val FIELD = 0x59060A1E
    /** Pares de cores dos avatares sem foto (gradientes do desktop: Violeta, Aurora, Pôr do sol, Oceano, Floresta). */
    val AVATARS = arrayOf(
        intArrayOf(0xFFB01FCF.toInt(), 0xFF6D5CF6.toInt()), intArrayOf(0xFF12C9A0.toInt(), 0xFF3B82F6.toInt()),
        intArrayOf(0xFFFF5E7E.toInt(), 0xFFFF8A3D.toInt()), intArrayOf(0xFF0EA5C6.toInt(), 0xFF2F6BFF.toInt()),
        intArrayOf(0xFF1FBF75.toInt(), 0xFF0E9F9A.toInt()),
    )
    fun avatarColors(seed: String) = AVATARS[(seed.lowercase().hashCode() and 0x7fffffff) % AVATARS.size]
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float) = v * resources.displayMetrics.density

/** Retângulo arredondado (raio em dp). */
fun Context.rounded(fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Int = 1): GradientDrawable =
    GradientDrawable().apply { cornerRadius = dpf(radiusDp); setColor(fill); if (stroke != 0) setStroke(dp(strokeDp), stroke) }

fun Context.roundedCorners(fill: Int, tl: Float, tr: Float, br: Float, bl: Float, stroke: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        val a = floatArrayOf(tl, tl, tr, tr, br, br, bl, bl).map { dpf(it) }.toFloatArray()
        cornerRadii = a; setColor(fill); if (stroke != 0) setStroke(dp(1), stroke)
    }

fun Context.gradientFill(radiusDp: Float, colors: IntArray = intArrayOf(Brand.BLUE, Brand.VIOLET)): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply { cornerRadius = dpf(radiusDp) }

/** Ondulação (ripple) recortada pelo mesmo raio do fundo: o brilho do toque nunca sai do canto curvo. */
fun Context.ripple(content: Drawable, radiusDp: Float, oval: Boolean = false, color: Int = 0x33FFFFFF): Drawable {
    val mask = GradientDrawable().apply { if (oval) shape = GradientDrawable.OVAL else cornerRadius = dpf(radiusDp); setColor(Color.WHITE) }
    return RippleDrawable(ColorStateList.valueOf(color), content, mask)
}

fun Context.glass(radiusDp: Float = 18f, strong: Boolean = false): GradientDrawable =
    rounded(if (strong) Brand.GLASS_STRONG else Brand.GLASS, radiusDp, Brand.GLASS_STROKE)

fun View.tap(onClick: () -> Unit) { isClickable = true; isFocusable = true; setOnClickListener { onClick() } }

/** Fundo da aplicação: gradiente vertical com brilhos azul (topo) e roxo (fundo direito), igual ao da tela de login. */
class Backdrop(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Brand.NIGHT, Brand.INDIGO, Brand.DUSK), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, p)
        p.shader = RadialGradient(w * 0.15f, h * 0.08f, w * 1.0f, intArrayOf(0x443B82F6, 0x00000000), null, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, p)
        p.shader = RadialGradient(w * 0.95f, h * 0.97f, w * 1.1f, intArrayOf(0x558B5CF6, 0x00000000), null, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, p)
    }
}
