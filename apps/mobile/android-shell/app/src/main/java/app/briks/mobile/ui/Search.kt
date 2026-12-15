package app.briks.mobile.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import app.briks.mobile.R
import java.text.Normalizer

/** Busca em tempo real: sem acento, sem diferenciar maiúsculas, vários termos (todos precisam aparecer). */
object Search {
    private val marks = Regex("\\p{Mn}+")
    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "").trim()
    /** [query] já pode vir normalizada ou não. Vazio casa com tudo; "@nick" e "nick" valem igual. */
    fun matches(query: String, vararg fields: String): Boolean {
        val q = norm(query).removePrefix("@")
        if (q.isEmpty()) return true
        val hay = fields.joinToString(" ") { norm(it) }
        return q.split(' ').filter { it.isNotEmpty() }.all { hay.contains(it.removePrefix("@")) }
    }
}

/** Campo de busca (lupa + texto + botão de limpar). [onQuery] recebe o texto digitado a cada letra. */
class SearchField(private val c: Context, hint: String, private val onQuery: (String) -> Unit) {
    val view = FrameLayout(c).apply { background = c.rounded(Brand.FIELD, 16f, Brand.FIELD_STROKE) }
    val edit = EditText(c).apply {
        this.hint = hint; setHintTextColor(Brand.FAINT); setTextColor(Brand.INK); textSize = 15f * Brand.textScale; setSingleLine(); background = null
        setPadding(c.dp(48), c.dp(12), c.dp(48), c.dp(12)); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    }
    private val clear = ImageView(c).apply {
        setImageResource(R.drawable.ic_close); setColorFilter(Brand.DIM); setPadding(c.dp(12), c.dp(12), c.dp(12), c.dp(12)); visibility = View.GONE
        contentDescription = "Limpar busca"; background = c.ripple(c.rounded(0, 16f), 16f); setOnClickListener { clear() }
    }
    init {
        view.addView(edit, FrameLayout.LayoutParams(-1, -2))
        view.addView(ImageView(c).apply { setImageResource(R.drawable.ic_search); setColorFilter(Brand.DIM) }, FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = c.dp(16) })
        view.addView(clear, FrameLayout.LayoutParams(c.dp(44), c.dp(44), Gravity.CENTER_VERTICAL or Gravity.END))
        edit.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE; onQuery(s?.toString().orEmpty()) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        })
    }
    fun clear() { edit.setText("") }
    fun setText(t: String) { edit.setText(t) }
}

/** Estado "Nenhum resultado" com botão para limpar a busca. */
fun Context.noResults(query: String, onClear: () -> Unit): View = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
    addView(emptyState(R.drawable.ic_search, "Nenhum resultado", "Nada encontrado para “${query.trim()}”. Confira a grafia ou busque pelo @."))
    addView(glassButton("Limpar busca", Brand.INK, 16f) { onClear() }, LinearLayout.LayoutParams(-2, dp(44)))
}
