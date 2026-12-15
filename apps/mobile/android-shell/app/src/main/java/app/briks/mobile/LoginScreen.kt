package app.briks.mobile

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/**
 * Tela inicial (login) do Briks: mesma identidade do desktop — fundo índigo com brilho azul/roxo, logo do cubo de tijolos,
 * botões de vidro arredondados com o selo do provedor e entrada por e-mail recolhida.
 * Só desenha; a lógica (OAuth, validação, envio ao Core) continua na MainActivity e chega pelos callbacks.
 */
class LoginScreen(
    private val a: Activity,
    private var emailOpen: Boolean,
    private var signupMode: Boolean,
    message: String,
    status: String,
    private val onOAuth: (String) -> Unit,
    private val onEmailOpen: (Boolean) -> Unit,
    private val onSignupMode: (Boolean) -> Unit,
    private val onSubmit: (email: String, password: String, name: String, signup: Boolean) -> Unit,
) {
    companion object {
        // Paleta (derivada do gradiente "Violeta noite"/Oceano do desktop e do logo)
        // Os tokens vêm do tema escolhido em Aparência (ui/Themes.kt); no tema padrão são exatamente os valores aprovados.
        val NIGHT: Int get() = app.briks.mobile.ui.Brand.NIGHT      // topo e barra de status
        val INDIGO: Int get() = app.briks.mobile.ui.Brand.INDIGO    // meio
        val DUSK: Int get() = app.briks.mobile.ui.Brand.DUSK        // base e barra de navegação
        val BLUE: Int get() = app.briks.mobile.ui.Brand.BLUE
        val VIOLET: Int get() = app.briks.mobile.ui.Brand.VIOLET
        const val BLURPLE = 0xFF5865F2.toInt()
        val INK: Int get() = app.briks.mobile.ui.Brand.INK
        val DIM: Int get() = app.briks.mobile.ui.Brand.DIM
        const val WARN = 0xFFFFC46B.toInt()
    }

    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun dpf(v: Float) = v * d

    val view: View
    var statusView: TextView
        private set
    private val msgView: TextView
    private lateinit var column: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var logo: ImageView
    private lateinit var backdrop: Backdrop

    init {
        a.window.statusBarColor = NIGHT; a.window.navigationBarColor = DUSK
        val root = FrameLayout(a)
        backdrop = Backdrop(a); root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        scroll = ScrollView(a).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
        column = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(24), dp(16), dp(24), dp(16)) }
        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        column.addView(spacer(1f))
        column.addView(brand(), LinearLayout.LayoutParams(-2, -2))
        column.addView(gap(26))

        val maxW = dp(420)
        fun lp(h: Int = -2) = LinearLayout.LayoutParams(-1, h).apply { }
        column.addView(providerButton("Continuar com Google", R.drawable.ic_google, Color.WHITE, 0x3Affffff, 0x2Affffff) { onOAuth("google") }, lp(dp(56)))
        column.addView(gap(12))
        column.addView(providerButton("Continuar com Discord", R.drawable.ic_discord, BLURPLE, 0x58000000 or (BLURPLE and 0xFFFFFF), 0x2Affffff) { onOAuth("discord") }, lp(dp(56)))
        column.addView(gap(4))
        column.addView(TextView(a).apply {
            text = "Entrar pelo navegador"; textSize = 13f; setTextColor(DIM); gravity = Gravity.CENTER; setPadding(dp(16), dp(10), dp(16), dp(6)); minHeight = dp(44)
            setOnClickListener { onOAuth("google-browser") }
        }, LinearLayout.LayoutParams(-2, -2))

        val toggle = TextView(a).apply {
            textSize = 14f; setTextColor(DIM); gravity = Gravity.CENTER; setPadding(dp(16), dp(12), dp(16), dp(12)); minHeight = dp(48)
        }
        column.addView(toggle, LinearLayout.LayoutParams(-2, -2))

        val panel = emailPanel()
        column.addView(panel, lp())
        fun syncToggle() { toggle.text = if (emailOpen) "Ocultar e-mail e senha  ▴" else "Entrar com e-mail e senha  ▾"; panel.visibility = if (emailOpen) View.VISIBLE else View.GONE }
        syncToggle()
        toggle.setOnClickListener {
            TransitionManager.beginDelayedTransition(column, AutoTransition().setDuration(180))
            emailOpen = !emailOpen; onEmailOpen(emailOpen); syncToggle()
            if (emailOpen) scroll.post { scroll.smoothScrollTo(0, panel.bottom) }
        }

        msgView = TextView(a).apply { textSize = 13f; setTextColor(WARN); gravity = Gravity.CENTER; tag = "loginmsg"; text = message; setPadding(dp(4), dp(10), dp(4), 0) }
        column.addView(msgView, lp())
        column.addView(spacer(1.3f))

        val ver = try { a.packageManager.getPackageInfo(a.packageName, 0).versionName } catch (e: Exception) { null }
        column.addView(TextView(a).apply { text = "Briks ${ver ?: ""}".trim(); textSize = 12f; setTextColor(app.briks.mobile.ui.Brand.FAINT); gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) })
        statusView = TextView(a).apply { text = status; textSize = 11f; setTextColor(app.briks.mobile.ui.Brand.FAINT); gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) }
        column.addView(statusView)
        view = root
        // O halo do logo é desenhado no fundo da tela inteira (não numa caixa), seguindo a posição real do logo:
        // assim nada o recorta, nem rolagem, teclado ou barra de status.
        val loc = IntArray(2); val rloc = IntArray(2)
        val follow = {
            logo.getLocationInWindow(loc); root.getLocationInWindow(rloc)
            backdrop.setGlow(loc[0] - rloc[0] + logo.width / 2f, loc[1] - rloc[1] + logo.height / 2f, dpf(190f))
        }
        root.viewTreeObserver.addOnGlobalLayoutListener { follow() }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> follow() }
        // Limita a largura em telas largas/tablets sem perder o centro
        column.post { if (column.width > maxW + dp(48)) column.setPadding((column.width - maxW) / 2, dp(16), (column.width - maxW) / 2, dp(16)) }
    }

    fun setMessage(s: String) { msgView.text = s }

    // ------------------------------------------------------------ blocos
    private fun spacer(w: Float) = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, 0, w) }
    private fun gap(h: Int) = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    private fun brand(): View {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        logo = ImageView(a).apply { setImageResource(R.drawable.briks_logo); contentDescription = "Briks"; scaleType = ImageView.ScaleType.FIT_CENTER }
        box.addView(logo, LinearLayout.LayoutParams(dp(132), dp(132)).apply { bottomMargin = dp(14) })
        box.addView(TextView(a).apply {
            text = "Briks"; textSize = 38f; setTextColor(INK); typeface = Typeface.create("sans-serif-black", Typeface.NORMAL); letterSpacing = 0.01f; gravity = Gravity.CENTER
            setShadowLayer(dpf(18f), 0f, 0f, app.briks.mobile.ui.Brand.GLOW_TOP)
        })
        box.addView(TextView(a).apply { text = "Chamadas, chat e transmissão\ncom seus amigos."; textSize = 15f; setTextColor(DIM); gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f); setPadding(0, dp(8), 0, 0) })
        return box
    }

    /** Botão de vidro arredondado com selo circular do provedor (como o botão de provedor do desktop). */
    private fun providerButton(label: String, icon: Int, badgeColor: Int, fill: Int, stroke: Int, onClick: () -> Unit): View {
        val r = dpf(18f)
        val light = app.briks.mobile.ui.Brand.light   // no tema claro: vidro branco e texto escuro (o texto branco sumiria)
        val fillBg = GradientDrawable().apply { cornerRadius = r; setColor(if (light) 0xCCFFFFFF.toInt() else fill); setStroke(dp(1), if (light) 0x3310163A else stroke) }
        val mask = GradientDrawable().apply { cornerRadius = r; setColor(Color.WHITE) }
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), 0, dp(18), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), fillBg, mask)
            isClickable = true; isFocusable = true; contentDescription = label
            setOnClickListener { onClick() }
        }
        val badge = FrameLayout(a).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(badgeColor) } }
        badge.addView(ImageView(a).apply { setImageResource(icon); scaleType = ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        row.addView(badge, LinearLayout.LayoutParams(dp(32), dp(32)))
        row.addView(TextView(a).apply {
            text = label; textSize = 16f; setTextColor(if (light) INK else Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); gravity = Gravity.CENTER; maxLines = 1
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(View(a), LinearLayout.LayoutParams(dp(32), 1))   // contrapeso do selo: mantém o texto centralizado
        return row
    }

    private fun field(hint: String, type: Int): EditText {
        val normal = GradientDrawable().apply { cornerRadius = dpf(14f); setColor(app.briks.mobile.ui.Brand.FIELD); setStroke(dp(1), app.briks.mobile.ui.Brand.FIELD_STROKE) }
        val focus = GradientDrawable().apply { cornerRadius = dpf(14f); setColor(app.briks.mobile.ui.Brand.FIELD); setStroke(dp(1), app.briks.mobile.ui.Brand.ACCENT_LINE) }
        return EditText(a).apply {
            this.hint = hint; setHintTextColor(app.briks.mobile.ui.Brand.FAINT); setTextColor(INK); textSize = 16f
            setPadding(dp(16), dp(14), dp(16), dp(14)); background = normal; inputType = type; setSingleLine()
            setOnFocusChangeListener { _, f -> background = if (f) focus else normal }
        }
    }

    private fun emailPanel(): View {
        val panel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(10))
            background = GradientDrawable().apply { cornerRadius = dpf(20f); setColor(app.briks.mobile.ui.Brand.GLASS); setStroke(dp(1), app.briks.mobile.ui.Brand.GLASS_STROKE) }
        }
        val name = field("Seu nome", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val email = field("E-mail", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val pw = field("Senha", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        name.visibility = if (signupMode) View.VISIBLE else View.GONE
        panel.addView(name, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        panel.addView(email, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        panel.addView(pw, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val r = dpf(17f)
        val grad = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(BLUE, VIOLET)).apply { cornerRadius = r }
        val mask = GradientDrawable().apply { cornerRadius = r; setColor(Color.WHITE) }
        val go = TextView(a).apply {
            textSize = 16f; setTextColor(app.briks.mobile.ui.Brand.ON_ACCENT); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), grad, mask); isClickable = true; isFocusable = true
        }
        val sw = TextView(a).apply { textSize = 14f; setTextColor(app.briks.mobile.ui.Brand.LINK); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); minHeight = dp(44) }
        fun sync() {
            name.visibility = if (signupMode) View.VISIBLE else View.GONE
            go.text = if (signupMode) "Criar conta" else "Entrar"
            sw.text = if (signupMode) "Já tenho conta" else "Criar conta com e-mail"
            pw.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        sync()
        go.setOnClickListener { onSubmit(email.text.toString().trim(), pw.text.toString(), name.text.toString().trim(), signupMode) }
        pw.setOnEditorActionListener { _, _, _ -> go.performClick(); true }
        sw.setOnClickListener {
            TransitionManager.beginDelayedTransition(column, AutoTransition().setDuration(180))
            signupMode = !signupMode; onSignupMode(signupMode); setMessage(""); sync()
            scroll.post { scroll.smoothScrollTo(0, panel.bottom) }
        }
        panel.addView(go, LinearLayout.LayoutParams(-1, dp(52)))
        panel.addView(sw, LinearLayout.LayoutParams(-1, -2))
        return panel
    }

    // ------------------------------------------------------------ fundo
    /** Fundo: gradiente noite→índigo→crepúsculo, brilho azul no alto, roxo embaixo à direita e o halo do logo (que desvanece até 0 antes de qualquer borda). */
    private class Backdrop(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var gx = 0f; private var gy = 0f; private var gr = 0f
        fun setGlow(x: Float, y: Float, r: Float) { if (x != gx || y != gy || r != gr) { gx = x; gy = y; gr = r; invalidate() } }
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(NIGHT, INDIGO, DUSK), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * 0.15f, h * 0.12f, w * 1.0f, intArrayOf(app.briks.mobile.ui.Brand.GLOW_TOP, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * 0.95f, h * 0.95f, w * 1.1f, intArrayOf(app.briks.mobile.ui.Brand.GLOW_BOTTOM, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            if (gr > 0f) {
                // raio limitado à distância até as bordas do alto/laterais: o halo chega a transparente antes de tocá-las
                val r = minOf(gr, gy.coerceAtLeast(1f), gx.coerceAtLeast(1f), (w - gx).coerceAtLeast(1f))
                p.shader = RadialGradient(gx, gy, r, intArrayOf(app.briks.mobile.ui.Brand.GLOW_TOP, app.briks.mobile.ui.Brand.GLOW_BOTTOM, 0x00000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
                cv.drawCircle(gx, gy, r, p)
            }
        }
    }
}
