package app.briks.mobile.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*

/**
 * Seletor de emoji do Briks (o mesmo do desktop: 8 categorias, busca por nome ou categoria em português, recentes).
 * Os emoji são os da fonte do sistema (o Android desenha colorido); o painel abre embaixo da caixa de texto, no lugar do teclado.
 */
class EmojiPanel(private val c: Context, private val onPick: (String) -> Unit) : LinearLayout(c) {
    private val prefs = c.getSharedPreferences("briks_ui", Context.MODE_PRIVATE)
    private val search = c.textField("Buscar emoji (nome ou categoria)", radius = 14f)
    private val tabs = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val grid = LinearLayout(c).apply { orientation = VERTICAL; setPadding(c.dp(6), c.dp(4), c.dp(6), c.dp(8)) }
    private val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
    private val title = c.label("", 12f, Brand.DIM, medium = true).apply { setPadding(c.dp(12), c.dp(6), c.dp(12), c.dp(2)) }
    private var cat = 0          // 0 = recentes; 1..8 = categorias do catálogo
    private val perRow = 8

    init {
        orientation = VERTICAL
        background = c.roundedCorners(Brand.GLASS_STRONG, 22f, 22f, 0f, 0f, Brand.GLASS_STROKE)
        setPadding(c.dp(8), c.dp(10), c.dp(8), 0)
        addView(search, LayoutParams(-1, -2).apply { marginStart = c.dp(4); marginEnd = c.dp(4) })
        val hs = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }
        addView(hs, LayoutParams(-1, c.dp(46)))
        addView(title, LayoutParams(-1, -2))
        scroll.addView(grid, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(-1, 0, 1f))
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { fill() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        })
        buildTabs(); fill()
    }

    internal fun showCategory(i: Int) { cat = i; search.setText(""); buildTabs(); fill() }
    internal fun searchFor(q: String) { search.setText(q) }

    private fun recents() = EmojiLogic.parse(prefs.getString("emoji_recent", "") ?: "")

    private fun buildTabs() {
        tabs.removeAllViews()
        val icons = listOf("🕘") + EmojiData.icons
        icons.forEachIndexed { i, ic ->
            val t = TextView(c).apply {
                text = ic; textSize = sp(20f); gravity = Gravity.CENTER; contentDescription = if (i == 0) "Recentes" else EmojiData.titles[i - 1]
                background = c.ripple(if (i == cat) c.rounded(Brand.ACCENT_SOFT, 12f, Brand.ACCENT_LINE) else c.rounded(0, 12f), 12f)
                tap { cat = i; search.setText(""); buildTabs(); fill(); scroll.scrollTo(0, 0) }
            }
            tabs.addView(t, LayoutParams(c.dp(42), c.dp(40)).apply { marginEnd = c.dp(2) })
        }
    }

    private fun fill() {
        grid.removeAllViews()
        val q = search.text.toString()
        val list: List<String>
        if (q.isNotBlank()) {
            list = EmojiLogic.search(q)
            title.text = if (list.isEmpty()) "Nenhum emoji com esse nome." else "Resultados (${list.size})"
        } else if (cat == 0) {
            list = recents()
            title.text = if (list.isEmpty()) "Recentes — os que você usar aparecem aqui." else "Recentes"
        } else { list = EmojiData.emojis[cat - 1]; title.text = EmojiData.titles[cat - 1] }
        list.chunked(perRow).forEach { row ->
            val r = LinearLayout(c).apply { orientation = HORIZONTAL }
            row.forEach { e -> r.addView(cell(e), LayoutParams(0, c.dp(46), 1f)) }
            repeat(perRow - row.size) { r.addView(View(c), LayoutParams(0, c.dp(46), 1f)) }
            grid.addView(r, LayoutParams(-1, -2))
        }
    }

    private fun cell(e: String) = TextView(c).apply {
        text = e; textSize = sp(26f); gravity = Gravity.CENTER; contentDescription = e
        background = c.ripple(c.rounded(0, 12f), 12f)
        tap {
            prefs.edit().putString("emoji_recent", EmojiLogic.join(EmojiLogic.pushRecent(recents(), e))).apply()
            onPick(e)
        }
    }
}
