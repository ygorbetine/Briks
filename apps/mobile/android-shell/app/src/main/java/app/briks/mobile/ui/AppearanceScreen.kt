package app.briks.mobile.ui

import android.app.AlertDialog
import android.graphics.*
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import app.briks.mobile.R

/**
 * Ajustes > Aparência: mesmos temas prontos do desktop (themes.c) + temas intensos, gradientes próprios (3 cores),
 * claro/escuro/automático, cor de destaque, tamanho do texto, densidade e arredondamento. Tudo vale na hora para o app inteiro.
 */
class AppearanceScreen(private val host: UiHost, private val onBack: () -> Unit) {
    private val c = host.activity
    val view = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val scroll: ScrollView = BarScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
    private val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(4), c.dp(16), c.dp(20)) }

    companion object { var savedScroll = 0 }

    init {
        val bar = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(10), c.dp(16), c.dp(6)) }
        val back = CircleButton(c, 44, R.drawable.ic_back, Brand.INK).onTap { onBack() }; back.set(Brand.GLASS, stroke = Brand.GLASS_STROKE); back.contentDescription = "Voltar"
        bar.addView(back)
        bar.addView(c.label("Aparência", 22f, Brand.INK, medium = true).apply { setPadding(c.dp(12), 0, 0, 0) })
        view.addView(bar)
        scroll.addView(col, android.view.ViewGroup.LayoutParams(-1, -2))
        view.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        build()
        scroll.post { scroll.scrollTo(0, savedScroll) }
    }

    fun saveScroll() { savedScroll = scroll.scrollY }

    private fun changed(block: ThemePrefs.() -> Unit) { saveScroll(); Themes.update(block); host.themeChanged() }

    private fun build() {
        col.removeAllViews()
        val p = Themes.prefs
        // ---- prévia ao vivo
        col.addView(MockView(c, Themes.find(p.themeId), Themes.prefs.accent), LinearLayout.LayoutParams(-1, c.dp(168)))
        col.addView(c.label("A prévia e o app já usam suas escolhas.", 12f, Brand.DIM).apply { setPadding(c.dp(4), c.dp(8), 0, 0) })

        // ---- temas
        col.addView(c.sectionTitle("Tema"))
        val all = Themes.all()
        val grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val per = if (c.resources.configuration.screenWidthDp >= 520) 4 else 3
        var row: LinearLayout? = null
        val cells = all.size + 1
        for (i in 0 until cells) {
            if (i % per == 0) { row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }; grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(10) }) }
            val cell = if (i < all.size) themeCard(all[i]) else addCard()
            row!!.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i % per != 0) marginStart = c.dp(10) })
        }
        repeat((per - cells % per) % per) { row?.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = c.dp(10) }) }
        col.addView(grid)

        // ---- modo
        col.addView(c.sectionTitle("Modo"))
        col.addView(chips(listOf("Escuro" to "dark", "Claro" to "light", "Automático" to "auto"), p.mode) { v -> changed { mode = v } })
        col.addView(c.label("Automático segue o modo claro/escuro do sistema.", 12f, Brand.DIM).apply { setPadding(c.dp(4), c.dp(8), 0, 0) })

        // ---- cor de destaque
        col.addView(c.sectionTitle("Cor de destaque"))
        val sw = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        val colors = listOf(0 to "Do tema", 0x3B82F6 to "Azul", 0x8B5CF6 to "Violeta", 0xEC4899 to "Rosa", 0xEF4444 to "Vermelho", 0xF59E0B to "Âmbar", 0x22C55E to "Verde", 0x06B6D4 to "Ciano")
        val hs = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false }
        for ((hex, name) in colors) {
            val sel = p.accent == hex
            val dot = FrameLayout(c).apply {
                contentDescription = name
                background = c.ripple(android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    if (hex == 0) { setColor(Brand.GLASS_STRONG); setStroke(c.dp(if (sel) 3 else 1), if (sel) Brand.ACCENT_LINE else Brand.GLASS_STROKE) }
                    else { setColor(hex or (0xFF shl 24)); setStroke(c.dp(if (sel) 3 else 1), if (sel) Brand.INK else Brand.GLASS_STROKE) }
                }, 0f, oval = true)
                tap { changed { accent = hex } }
            }
            if (hex == 0) dot.addView(c.label("A", 14f, Brand.INK, medium = true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            if (sel && hex != 0) dot.addView(ImageView(c).apply { setImageResource(R.drawable.ic_check); setColorFilter(Color.WHITE) }, FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
            sw.addView(dot, LinearLayout.LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(10) })
        }
        hs.addView(sw); col.addView(hs)

        // ---- texto, densidade, arredondamento
        col.addView(c.sectionTitle("Tamanho do texto"))
        col.addView(chips(listOf("Pequeno" to "0", "Padrão" to "1", "Grande" to "2", "Maior" to "3"), p.textStep.toString()) { v -> changed { textStep = v.toInt() } })
        col.addView(c.sectionTitle("Densidade"))
        col.addView(chips(listOf("Compacta" to "0", "Confortável" to "1"), p.density.toString()) { v -> changed { density = v.toInt() } })
        col.addView(c.sectionTitle("Arredondamento"))
        col.addView(chips(listOf("Reto" to "0", "Padrão" to "1", "Redondo" to "2"), p.radius.toString()) { v -> changed { radius = v.toInt() } })

        col.addView(c.space(20))
        col.addView(c.glassButton("Restaurar aparência padrão") { saveScroll(); Themes.update { themeId = "violeta"; mode = "dark"; accent = 0; textStep = 1; density = 1; radius = 1 }; host.themeChanged() }, LinearLayout.LayoutParams(-1, c.dp(52)))
    }

    private fun chips(items: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit): View {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEachIndexed { i, (label, v) ->
            row.addView(c.chip(label, v == selected) { if (v != selected) onPick(v) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = c.dp(8) })
        }
        return row
    }

    private fun themeCard(p: Preset): View {
        val sel = Themes.prefs.themeId == p.id
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(6), c.dp(6), c.dp(6), c.dp(8))
            background = c.ripple(if (sel) c.rounded(Brand.ACCENT_SOFT, 16f, Brand.ACCENT_LINE, 2) else c.glass(16f), 16f); contentDescription = p.name }
        box.addView(SwatchView(c, p), LinearLayout.LayoutParams(-1, c.dp(64)))
        box.addView(c.label(p.name, 12f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(c.dp(2), c.dp(6), 0, 0) })
        box.tap { changed { themeId = p.id } }
        if (p.custom) box.setOnLongClickListener {
            AlertDialog.Builder(c).setTitle("Apagar \"${p.name}\"?").setPositiveButton("Apagar") { _, _ -> changed { custom.removeAll { it.id == p.id }; if (themeId == p.id) themeId = "violeta" } }.setNegativeButton("Cancelar", null).show(); true }
        return box
    }

    private fun addCard(): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(c.dp(6), c.dp(6), c.dp(6), c.dp(8))
            background = c.ripple(c.rounded(0, 16f, Brand.GLASS_STROKE), 16f); contentDescription = "Criar gradiente" }
        box.addView(c.label("+", 28f, Brand.LINK, medium = true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, c.dp(64)))
        box.addView(c.label("Meu gradiente", 12f, Brand.DIM, medium = true).apply { setPadding(0, c.dp(6), 0, 0) })
        box.tap { newGradient() }
        return box
    }

    private fun newGradient() {
        val lay = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(8), c.dp(20), 0) }
        fun f(hint: String, v: String) = EditText(c).apply { this.hint = hint; setText(v); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val name = f("Nome", "Meu gradiente"); val a = f("Cor 1 (#rrggbb)", "#ff3d9a"); val b = f("Cor 2 (#rrggbb)", "#8b5cf6"); val d = f("Cor 3 (#rrggbb)", "#3dffb4")
        listOf(name, a, b, d).forEach { lay.addView(it) }
        AlertDialog.Builder(c).setTitle("Criar gradiente").setView(lay).setNegativeButton("Cancelar", null).setPositiveButton("Criar") { _, _ ->
            fun hex(e: EditText) = e.text.toString().trim().removePrefix("#").toLongOrNull(16)?.toInt()?.and(0xFFFFFF)
            val h = listOf(hex(a), hex(b), hex(d))
            if (h.any { it == null }) { Toast.makeText(c, "Use cores no formato #rrggbb.", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
            val id = "u" + (Themes.prefs.custom.size + 1).toString().padStart(3, '0') + System.currentTimeMillis() % 1000
            changed { custom.add(Preset(id, name.text.toString().trim().ifEmpty { "Meu gradiente" }.take(24), 135f, h.map { it!! }.toIntArray(), custom = true)); themeId = id }
        }.show()
    }

    // ------------------------------------------------------------------ prévias
    /** Cartão pequeno: fundo do tema com brilhos e a pílula de destaque. */
    private class SwatchView(ctx: android.content.Context, private val p: Preset) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val pl = Themes.derive(p, Brand.light)
            val w = width.toFloat(); val h = height.toFloat(); val r = context.rpx(10f)
            val path = Path().apply { addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW) }
            cv.save(); cv.clipPath(path)
            paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(pl.night, pl.indigo, pl.dusk), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(w * .15f, 0f, w * .9f, intArrayOf(pl.glowTop, 0), null, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(w * .95f, h, w * .9f, intArrayOf(pl.glowBottom, 0), null, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, h, paint)
            paint.shader = null; paint.color = pl.glassStrong
            val rr = context.rpx(5f); cv.drawRoundRect(RectF(w * .12f, h * .18f, w * .88f, h * .42f), rr, rr, paint)
            paint.shader = LinearGradient(w * .12f, 0f, w * .6f, 0f, pl.accA, pl.accB, Shader.TileMode.CLAMP)
            cv.drawRoundRect(RectF(w * .12f, h * .58f, w * .6f, h * .82f), rr, rr, paint)
            cv.restore()
        }
    }

    /** Prévia grande: amigo online, bolhas e barra de navegação do tema escolhido (com a cor de destaque aplicada). */
    private class MockView(ctx: android.content.Context, private val p: Preset, private val accent: Int) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val pl = Themes.derive(p, Brand.light, accent)
            val w = width.toFloat(); val h = height.toFloat(); val d = context.resources.displayMetrics.density
            val r = context.rpx(20f)
            cv.save(); cv.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW) })
            paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(pl.night, pl.indigo, pl.dusk), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(w * .15f, 0f, w, intArrayOf(pl.glowTop, 0), null, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(w * .95f, h, w, intArrayOf(pl.glowBottom, 0), null, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
            fun rr(x0: Float, y0: Float, x1: Float, y1: Float, rad: Float, col: Int) { paint.color = col; val q = context.rpx(rad); cv.drawRoundRect(RectF(x0, y0, x1, y1), q, q, paint) }
            fun accentRR(x0: Float, y0: Float, x1: Float, y1: Float, rad: Float) { paint.shader = LinearGradient(x0, 0f, x1, 0f, pl.accA, pl.accB, Shader.TileMode.CLAMP); val q = context.rpx(rad); cv.drawRoundRect(RectF(x0, y0, x1, y1), q, q, paint); paint.shader = null }
            val m = 14 * d
            // cartão de amigo
            rr(m, m, w - m, m + 48 * d, 14f, pl.glass)
            paint.shader = LinearGradient(m, 0f, m + 32 * d, 0f, pl.accA, pl.accB, Shader.TileMode.CLAMP); cv.drawCircle(m + 26 * d, m + 24 * d, 16 * d, paint); paint.shader = null
            paint.color = Brand.ONLINE; cv.drawCircle(m + 38 * d, m + 36 * d, 5 * d, paint)
            rr(m + 52 * d, m + 14 * d, m + 140 * d, m + 22 * d, 4f, pl.ink); rr(m + 52 * d, m + 28 * d, m + 100 * d, m + 34 * d, 3f, pl.dim)
            // bolhas
            rr(m, m + 58 * d, m + 130 * d, m + 82 * d, 12f, pl.glassStrong)
            accentRR(w - m - 120 * d, m + 88 * d, w - m, m + 112 * d, 12f)
            // barra de navegação
            rr(m, h - m - 36 * d, w - m, h - m, 18f, pl.navBg)
            accentRR(m + 4 * d, h - m - 32 * d, m + 74 * d, h - m - 4 * d, 14f)
            paint.color = pl.dim; cv.drawCircle(w * .5f, h - m - 18 * d, 6 * d, paint); cv.drawCircle(w * .8f, h - m - 18 * d, 6 * d, paint)
            cv.restore()
            paint.style = Paint.Style.STROKE; paint.strokeWidth = d; paint.color = pl.glassStroke
            cv.drawRoundRect(RectF(d / 2, d / 2, w - d / 2, h - d / 2), r, r, paint); paint.style = Paint.Style.FILL
        }
    }
}
