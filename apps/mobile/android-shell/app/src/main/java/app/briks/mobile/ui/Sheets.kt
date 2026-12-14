package app.briks.mobile.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*

/** Folha que sobe da base da tela (anexos, controles de uma pessoa, áudio): cantos de cima arredondados, toque fora fecha. */
object Sheets {
    fun show(a: Activity, title: String, body: View, full: Boolean = false): Dialog {
        val d = Dialog(a)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(14), a.dp(18), a.dp(20))
            background = a.roundedCorners(Brand.NIGHT, 26f, 26f, 0f, 0f, Brand.GLASS_STROKE)
        }
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(a.label(title, 18f, Brand.INK, medium = true), LinearLayout.LayoutParams(0, -2, 1f))
        val x = CircleButton(a, 36, app.briks.mobile.R.drawable.ic_close, Brand.DIM).onTap { d.dismiss() }; x.set(Brand.GLASS, stroke = Brand.GLASS_STROKE); x.contentDescription = "Fechar"
        head.addView(x, LinearLayout.LayoutParams(a.dp(36), a.dp(36)))
        card.addView(head); card.addView(a.space(12))
        if (full) { val sv = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(body) }; card.addView(sv, LinearLayout.LayoutParams(-1, -2)) } else card.addView(body, LinearLayout.LayoutParams(-1, -2))
        d.setContentView(card)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setDimAmount(0.55f); addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        d.show(); return d
    }

    /** Linha de ação com ícone (menu de anexos). */
    fun action(a: Activity, icon: Int, text: String, hint: String = "", onClick: () -> Unit): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
        background = a.ripple(a.glass(16f), 16f)
        val disc = FrameLayout(a).apply { background = a.rounded(Brand.ACCENT_SOFT, 20f) }
        disc.addView(a.icon(icon, Brand.LINK, 22), FrameLayout.LayoutParams(a.dp(22), a.dp(22), Gravity.CENTER))
        addView(disc, LinearLayout.LayoutParams(a.dp(42), a.dp(42)))
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        col.addView(a.label(text, 16f, Brand.INK, medium = true)); if (hint.isNotEmpty()) col.addView(a.label(hint, 12f, Brand.DIM))
        addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        tap(onClick)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(8) }
    }
}
