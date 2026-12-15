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
    // Tokens vivos: Themes.apply() os troca conforme o tema/modo escolhidos. Nomes mantidos do login (NIGHT/INDIGO/DUSK = fundo; BLUE→VIOLET = gradiente de destaque).
    var NIGHT = 0xFF070A1C.toInt()
    var INDIGO = 0xFF141052.toInt()
    var DUSK = 0xFF1F1160.toInt()
    var BLUE = 0xFF3B82F6.toInt()
    var VIOLET = 0xFF8B5CF6.toInt()
    const val BLURPLE = 0xFF5865F2.toInt()
    var ON_ACCENT = Color.WHITE
    var INK = 0xFFF2F4FF.toInt()
    var DIM = 0xFFA4ABD6.toInt()
    var FAINT = 0x99A4ABD6.toInt()
    const val WARN = 0xFFFFC46B.toInt()
    const val ONLINE = 0xFF57D28B.toInt()
    const val DANGER = 0xFFE95555.toInt()
    var GLASS = 0x14FFFFFF
    var GLASS_STRONG = 0x24FFFFFF
    var GLASS_STROKE = 0x1FFFFFFF
    var FIELD = 0x59060A1E
    var FIELD_STROKE = 0x26FFFFFF
    var LINK = 0xFF9DB7FF.toInt()
    var GLOW_TOP = 0x443B82F6
    var GLOW_BOTTOM = 0x558B5CF6
    var NAV_BG = 0x33141052
    /** Manchas do fundo escuro (3 cores com a opacidade do desktop); vazio no tema claro. */
    var BLOBS = IntArray(0)
    /** Balão enviado no tema escuro (cor do tema a 74%, como no desktop); 0 = usa o degradê de acento. */
    var BUBBLE_OWN = 0
    var ACCENT_SOFT = 0x263B82F6
    var ACCENT_LINE = 0xCC3B82F6.toInt()
    var RIPPLE = 0x33FFFFFF
    var light = false
    var textScale = 1f      // 0,92 · 1 · 1,12 · 1,25 (como os 4 níveis de texto do desktop)
    var spaceK = 1f         // densidade: compacta 0,88 · confortável 1
    var radiusK = 1f        // arredondamento: reto 0,4 · padrão 1 · redondo 1,3
    /** Pares de cores dos avatares sem foto (gradientes do desktop: Violeta, Aurora, Pôr do sol, Oceano, Floresta). */
    val AVATARS = arrayOf(
        intArrayOf(0xFFB01FCF.toInt(), 0xFF6D5CF6.toInt()), intArrayOf(0xFF12C9A0.toInt(), 0xFF3B82F6.toInt()),
        intArrayOf(0xFFFF5E7E.toInt(), 0xFFFF8A3D.toInt()), intArrayOf(0xFF0EA5C6.toInt(), 0xFF2F6BFF.toInt()),
        intArrayOf(0xFF1FBF75.toInt(), 0xFF0E9F9A.toInt()),
    )
    fun avatarColors(seed: String) = AVATARS[(seed.lowercase().hashCode() and 0x7fffffff) % AVATARS.size]
}

fun Context.dp(v: Int) = (v * Brand.spaceK * resources.displayMetrics.density + 0.5f).toInt()
/** Tamanho de texto em sp com a escala escolhida em Aparência. */
fun sp(v: Float) = v * Brand.textScale
fun Context.dpf(v: Float) = v * Brand.spaceK * resources.displayMetrics.density
fun Context.rpx(r: Float) = r * Brand.radiusK * resources.displayMetrics.density

/** Retângulo arredondado (raio em dp). */
fun Context.rounded(fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Int = 1): GradientDrawable =
    GradientDrawable().apply { cornerRadius = rpx(radiusDp); setColor(fill); if (stroke != 0) setStroke(dp(strokeDp), stroke) }

fun Context.roundedCorners(fill: Int, tl: Float, tr: Float, br: Float, bl: Float, stroke: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        val a = floatArrayOf(tl, tl, tr, tr, br, br, bl, bl).map { rpx(it) }.toFloatArray()
        cornerRadii = a; setColor(fill); if (stroke != 0) setStroke(dp(1), stroke)
    }

fun Context.gradientFill(radiusDp: Float, colors: IntArray = intArrayOf(Brand.BLUE, Brand.VIOLET)): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply { cornerRadius = rpx(radiusDp) }

/** Ondulação (ripple) recortada pelo mesmo raio do fundo: o brilho do toque nunca sai do canto curvo. */
fun Context.ripple(content: Drawable, radiusDp: Float, oval: Boolean = false, color: Int = Brand.RIPPLE): Drawable {
    val mask = GradientDrawable().apply { if (oval) shape = GradientDrawable.OVAL else cornerRadius = rpx(radiusDp); setColor(Color.WHITE) }
    return RippleDrawable(ColorStateList.valueOf(color), content, mask)
}

fun Context.glass(radiusDp: Float = 18f, strong: Boolean = false): GradientDrawable =
    rounded(if (strong) Brand.GLASS_STRONG else Brand.GLASS, radiusDp, Brand.GLASS_STROKE)

fun View.tap(onClick: () -> Unit) { isClickable = true; isFocusable = true; setOnClickListener { onClick() } }

/** Fundo da aplicação: gradiente vertical com brilhos azul (topo) e roxo (fundo direito), igual ao da tela de login. */
class Backdrop(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val m = android.graphics.Matrix()
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (Brand.BLOBS.size < 3) {   // tema claro: degradê vertical suave
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Brand.NIGHT, Brand.INDIGO, Brand.DUSK), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * 0.15f, h * 0.08f, w * 1.0f, intArrayOf(Brand.GLOW_TOP, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * 0.95f, h * 0.97f, w * 1.1f, intArrayOf(Brand.GLOW_BOTTOM, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            return
        }
        // escuro: igual ao desktop (theme.c paint_ambient): fundo chapado + 3 manchas elípticas, radial-gradient(cor a%, transparente 62%)
        cv.drawColor(Brand.NIGHT)
        val vmax = w * 1.15f   // o desktop usa vmax = largura da janela; no celular a altura inflaria as manchas e clarearia o fundo
        blob(cv, w, h, vmax, 0.17f, -0.02f, 0.66f, 0.34f, Brand.BLOBS[0])
        blob(cv, w, h, vmax, 0.95f, 0.10f, 0.60f, 0.52f, Brand.BLOBS[1])
        blob(cv, w, h, vmax, 0.55f, 1.06f, 0.55f, 0.28f, Brand.BLOBS[2])
    }
    private fun blob(cv: Canvas, w: Float, h: Float, vmax: Float, fx: Float, fy: Float, rx: Float, ry: Float, color: Int) {
        val hx = rx * vmax * 0.62f; val hy = ry * vmax * 0.62f
        val a = ((color ushr 24) * 0.8f).toInt()   // no desktop os painéis de vidro cobrem parte da mancha: 80% aqui mantém o brilho médio igual
        val c0 = (color and 0xFFFFFF) or (a shl 24)
        p.shader = RadialGradient(0f, 0f, 1f, intArrayOf(c0, color and 0xFFFFFF), null, Shader.TileMode.CLAMP)
        m.reset(); m.setScale(hx, hy); m.postTranslate(w * fx, h * fy); p.shader.setLocalMatrix(m)
        cv.drawRect(0f, 0f, w, h, p)
    }
}
