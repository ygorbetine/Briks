package app.briks.mobile.ui

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL

// ------------------------------------------------------------------ texto
fun Context.label(text: String, size: Float = 15f, color: Int = Brand.INK, medium: Boolean = false, black: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text; textSize = sp(size); setTextColor(color)
        typeface = Typeface.create(if (black) "sans-serif-black" else if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        includeFontPadding = false
    }

fun Context.space(h: Int = 0, w: Int = 0) = View(this).apply { layoutParams = LinearLayout.LayoutParams(if (w > 0) dp(w) else 1, if (h > 0) dp(h) else 1) }
fun Context.filler() = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

fun Context.icon(res: Int, color: Int = Brand.INK, sizeDp: Int = 24) = ImageView(this).apply {
    setImageResource(res); setColorFilter(color); scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

/** Campo de texto em vidro, com realce azul no foco. */
fun Context.textField(hint: String, type: Int = InputType.TYPE_CLASS_TEXT, radius: Float = 16f): EditText {
    val normal = rounded(Brand.FIELD, radius, Brand.FIELD_STROKE)
    val focus = rounded(Brand.FIELD, radius, Brand.ACCENT_LINE)
    return EditText(this).apply {
        this.hint = hint; setHintTextColor(Brand.FAINT); setTextColor(Brand.INK); textSize = sp(16f)
        setPadding(dp(16), dp(13), dp(16), dp(13)); background = normal; inputType = type; setSingleLine()
        setOnFocusChangeListener { _, f -> background = if (f) focus else normal }
    }
}

// ------------------------------------------------------------------ botões
/** Botão principal: gradiente azul → violeta (ou cor lisa), ondulação recortada pelo raio. */
fun Context.primaryButton(text: String, color: IntArray? = null, iconRes: Int = 0, radius: Float = 18f, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text; textSize = sp(16f); setTextColor(Brand.ON_ACCENT); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(52); setPadding(dp(18), 0, dp(18), 0)
        val fill = if (color == null) gradientFill(radius) else gradientFill(radius, color)
        background = ripple(fill, radius, color = 0x44FFFFFF)
        if (iconRes != 0) {
            val d = resources.getDrawable(iconRes, theme).mutate(); d.setTint(Brand.ON_ACCENT); d.setBounds(0, 0, dp(22), dp(22))
            setCompoundDrawables(d, null, null, null); compoundDrawablePadding = dp(10)
        }
        tap(onClick)
    }

/** Botão secundário de vidro (contorno translúcido). */
fun Context.glassButton(text: String, textColor: Int = Brand.INK, radius: Float = 18f, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text; textSize = sp(15f); setTextColor(textColor); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(48); setPadding(dp(18), 0, dp(18), 0)
        background = ripple(glass(radius), radius); tap(onClick)
    }

/** Botão redondo de ícone (barra de chamada, enviar, voltar). `fill` pode ser trocado depois com [CircleButton.set]. */
class CircleButton(c: Context, private val sizeDp: Int, private val iconRes: Int, private val iconTint: Int = Color.WHITE) : FrameLayout(c) {
    private val img = ImageView(c).apply { setImageResource(iconRes); setColorFilter(iconTint); scaleType = ImageView.ScaleType.FIT_CENTER }
    init {
        addView(img, LayoutParams(c.dp(sizeDp * 5 / 12), c.dp(sizeDp * 5 / 12), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(c.dp(sizeDp), c.dp(sizeDp))
        isClickable = true; isFocusable = true
    }
    fun set(fill: Int, iconRes: Int = this.iconRes, tint: Int = iconTint, stroke: Int = 0) {
        val bg = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(fill); if (stroke != 0) setStroke(context.dp(1), stroke) }
        background = context.ripple(bg, 0f, oval = true)
        img.setImageResource(iconRes); img.setColorFilter(tint)
    }
    fun onTap(f: () -> Unit) = apply { setOnClickListener { f() } }
}

/** Chip selecionável (modo de rede Direto/Servidor): preenchido com gradiente quando ativo, vidro quando não. */
fun Context.chip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text; textSize = sp(14f); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(44); setPadding(dp(8), 0, dp(8), 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(if (selected) Brand.ON_ACCENT else Brand.DIM)
        background = ripple(if (selected) gradientFill(22f) else glass(22f), 22f)
        tap(onClick)
    }

// ------------------------------------------------------------------ avatar
object Photos {
    private val cache = object : LruCache<String, Bitmap>(40) {}
    private val failed = HashSet<String>()
    private val ui = Handler(Looper.getMainLooper())
    fun get(url: String, done: () -> Unit): Bitmap? {
        if (url.startsWith("/")) {   // arquivo do cache do core (foto do Briks); a chave inclui a data, então foto nova aparece na hora
            val f = java.io.File(url); if (!f.exists()) return null
            val key = url + "@" + f.lastModified()
            cache.get(key)?.let { return it }
            return try { BitmapFactory.decodeFile(url)?.also { cache.put(key, it) } } catch (_: Exception) { null }
        }
        if (!url.startsWith("https://")) return null
        cache.get(url)?.let { return it }
        if (!failed.add(url)) return null   // uma tentativa por endereço por sessão
        Thread {
            try {
                val c = URL(url).openConnection() as HttpURLConnection; c.connectTimeout = 6000; c.readTimeout = 8000
                val bmp = c.inputStream.use { BitmapFactory.decodeStream(it) }
                if (bmp != null) { cache.put(url, bmp); ui.post { done() } }
            } catch (_: Exception) {}
        }.start()
        return null
    }
}

/**
 * Avatar circular: foto de perfil quando houver; senão iniciais sobre gradiente (cor estável pelo nome).
 * Opcionais: bolinha de presença (verde/cinza) com anel na cor do fundo e anel verde de "falando".
 * Tudo é desenhado dentro dos limites da view: nada vaza.
 */
class AvatarView(c: Context) : View(c) {
    var name = ""; set(v) { field = v; invalidate() }
    var photoUrl = ""; set(v) { field = v; bmp = null; invalidate() }
    var presence: Int = 0; set(v) { field = v; invalidate() }   // 0 = sem bolinha, 1 = online, 2 = offline
    var speaking = false; set(v) { if (field != v) { field = v; invalidate() } }
    var dimmed = false; set(v) { field = v; invalidate() }
    var mobile = false; set(v) { if (field != v) { field = v; invalidate() } }   // só com presence == 1: ícone de celular junto à bolinha
    private var bmp: Bitmap? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    private fun initials(): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when { parts.isEmpty() -> "?"; parts.size == 1 -> parts[0].take(1).uppercase(); else -> (parts.first().take(1) + parts.last().take(1)).uppercase() }
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val s = minOf(w, h)
        val cx = w / 2; val cy = h / 2
        val ring = if (speaking) s * 0.05f else 0f
        val r = s / 2f - ring - (if (speaking) s * 0.03f else 0f)
        if (bmp == null && photoUrl.isNotEmpty()) bmp = Photos.get(photoUrl) { invalidate() }
        p.alpha = if (dimmed) 150 else 255
        val b = bmp
        if (b != null) {
            val sh = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix(); val sc = (2 * r) / minOf(b.width, b.height)
            m.setScale(sc, sc); m.postTranslate(cx - b.width * sc / 2, cy - b.height * sc / 2); sh.setLocalMatrix(m)
            p.shader = sh; cv.drawCircle(cx, cy, r, p); p.shader = null
        } else {
            val col = Brand.avatarColors(name)
            p.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, col[0], col[1], Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, r, p); p.shader = null
            tp.textSize = r * 0.82f; tp.alpha = if (dimmed) 170 else 255
            cv.drawText(initials(), cx, cy - (tp.descent() + tp.ascent()) / 2, tp)
        }
        p.alpha = 255
        if (speaking) {
            p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.05f; p.color = Brand.ONLINE
            cv.drawCircle(cx, cy, s / 2f - s * 0.025f, p); p.style = Paint.Style.FILL
        }
        if (presence != 0) {
            val dr = s * 0.125f; val dx = s * 0.79f; val dy = s * 0.79f
            p.color = Brand.INDIGO; cv.drawCircle(dx, dy, dr + s * 0.04f, p)
            p.color = if (presence == 1) Brand.ONLINE else 0xFF6B7299.toInt(); cv.drawCircle(dx, dy, dr, p)
            if (presence == 1 && mobile) {   // celular: corpo arredondado com tela e botão, à esquerda da bolinha; tudo dentro da view
                val pw = s * 0.15f; val ph = s * 0.25f; val pcx = dx - dr - s * 0.12f; val pcy = dy
                val body = RectF(pcx - pw / 2, pcy - ph / 2, pcx + pw / 2, pcy + ph / 2); val bd = s * 0.035f
                p.color = Brand.INDIGO; cv.drawRoundRect(RectF(body.left - bd, body.top - bd, body.right + bd, body.bottom + bd), pw * 0.3f, pw * 0.3f, p)
                p.color = Brand.ONLINE; cv.drawRoundRect(body, pw * 0.25f, pw * 0.25f, p)
                p.color = Brand.INDIGO; cv.drawRoundRect(RectF(body.left + pw * 0.14f, body.top + ph * 0.1f, body.right - pw * 0.14f, body.bottom - ph * 0.2f), pw * 0.1f, pw * 0.1f, p)
                cv.drawCircle(pcx, body.bottom - ph * 0.1f, pw * 0.07f, p.also { it.color = Brand.INDIGO })
            }
        }
    }
}

fun Context.avatar(sizeDp: Int, name: String, url: String = "", presence: Int = 0, mobile: Boolean = false) = AvatarView(this).apply {
    this.name = name; photoUrl = url; this.presence = presence; this.mobile = mobile
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

// ------------------------------------------------------------------ blocos
/** Título de seção pequeno, em frase (sem caixa-alta). */
fun Context.sectionTitle(text: String) = label(text, 13f, Brand.DIM, medium = true).apply { setPadding(dp(4), dp(14), dp(4), dp(8)) }

/** Estado vazio: ícone suave + título + dica do que fazer. */
fun Context.emptyState(iconRes: Int, title: String, hint: String): View = EmptyState(this, iconRes, title, hint)

/** Num espaço baixo (bloco pequeno do dock) encolhe: some o ícone e, se ainda não couber, a dica. Nada aparece cortado. */
class EmptyState(c: Context, iconRes: Int, title: String, hint: String) : LinearLayout(c) {
    private val disc = FrameLayout(c).apply { background = c.rounded(Brand.GLASS, 36f, Brand.GLASS_STROKE) }
    private val gap = c.space(16)
    private val tip = c.label(hint, 14f, Brand.DIM).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val tipGap = c.space(6)
    init {
        orientation = VERTICAL; gravity = Gravity.CENTER
        disc.addView(ImageView(c).apply { setImageResource(iconRes); setColorFilter(Brand.DIM); alpha = 0.9f }, FrameLayout.LayoutParams(c.dp(32), c.dp(32), Gravity.CENTER))
        addView(disc, LayoutParams(c.dp(72), c.dp(72)))
        addView(gap)
        addView(c.label(title, 17f, Brand.INK, medium = true).apply { gravity = Gravity.CENTER })
        addView(tipGap)
        addView(tip)
    }
    override fun onMeasure(w: Int, h: Int) {
        val avail = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(h)
        val low = avail < context.dp(250)
        disc.visibility = if (low) GONE else VISIBLE; gap.visibility = disc.visibility
        tip.visibility = if (avail < context.dp(96)) GONE else VISIBLE; tipGap.visibility = tip.visibility
        val narrow = MeasureSpec.getSize(w) < context.dp(220)
        val side = context.dp(if (low || narrow) 12 else 32); val edge = context.dp(if (low) 6 else 40)
        setPadding(side, edge, side, edge)
        super.onMeasure(w, h)
    }
}

fun ViewGroup.addTo(v: View, lp: ViewGroup.LayoutParams) { addView(v, lp) }

/** Moldura que limita a largura do conteúdo (tablets e paisagem) e o centraliza; mede o filho já com a largura final. */
class MaxWidthFrame(c: Context) : FrameLayout(c) {
    var maxDp = 560
    override fun onMeasure(w: Int, h: Int) {
        val max = (maxDp * resources.displayMetrics.density).toInt()
        val size = MeasureSpec.getSize(w)
        super.onMeasure(if (size > max) MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY) else w, h)
    }
}

/** Texto de estado para o usuário: esconde versão do core e mensagens técnicas (o original fica em Ajustes > Diagnóstico). */
fun friendlyStatus(raw: String): String = when {
    raw.isEmpty() || raw.startsWith("Iniciando") -> "Conectando ao Briks…"
    raw.startsWith("Core ") && raw.endsWith("pronto") -> "Pronto para entrar numa sala"
    raw.startsWith("Core desconectado") -> "Sem conexão com o Briks. Reabra o app."
    else -> raw
}
