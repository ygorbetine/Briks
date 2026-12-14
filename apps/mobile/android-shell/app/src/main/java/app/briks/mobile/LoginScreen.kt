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
        const val NIGHT = 0xFF070A1C.toInt()      // topo e barra de status
        const val INDIGO = 0xFF141052.toInt()     // meio
        const val DUSK = 0xFF1F1160.toInt()       // base e barra de navegação
        const val BLUE = 0xFF3B82F6.toInt()
        const val VIOLET = 0xFF8B5CF6.toInt()
        const val BLURPLE = 0xFF5865F2.toInt()
        const val INK = 0xFFF2F4FF.toInt()
        const val DIM = 0xFFA4ABD6.toInt()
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

    init {
        a.window.statusBarColor = NIGHT; a.window.navigationBarColor = DUSK
        val root = FrameLayout(a)
        root.addView(Backdrop(a), FrameLayout.LayoutParams(-1, -1))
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
        column.addView(TextView(a).apply { text = "Briks ${ver ?: ""}".trim(); textSize = 12f; setTextColor(0x99A4ABD6.toInt()); gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) })
        statusView = TextView(a).apply { text = status; textSize = 11f; setTextColor(0x77A4ABD6); gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) }
        column.addView(statusView)
        view = root
        // Limita a largura em telas largas/tablets sem perder o centro
        column.post { if (column.width > maxW + dp(48)) column.setPadding((column.width - maxW) / 2, dp(16), (column.width - maxW) / 2, dp(16)) }
    }

    fun setMessage(s: String) { msgView.text = s }

    // ------------------------------------------------------------ blocos
    private fun spacer(w: Float) = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, 0, w) }
    private fun gap(h: Int) = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    private fun brand(): View {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val stage = FrameLayout(a)
        stage.addView(Glow(a), FrameLayout.LayoutParams(dp(340), dp(260), Gravity.CENTER))
        stage.addView(ImageView(a).apply { setImageResource(R.drawable.briks_logo); contentDescription = "Briks"; scaleType = ImageView.ScaleType.FIT_CENTER },
            FrameLayout.LayoutParams(dp(132), dp(132), Gravity.CENTER))
        box.addView(stage, LinearLayout.LayoutParams(dp(340), dp(260)).apply { topMargin = -dp(40); bottomMargin = -dp(62) })
        box.addView(TextView(a).apply {
            text = "Briks"; textSize = 38f; setTextColor(INK); typeface = Typeface.create("sans-serif-black", Typeface.NORMAL); letterSpacing = 0.01f; gravity = Gravity.CENTER
            setShadowLayer(dpf(18f), 0f, 0f, 0x883B82F6.toInt())
        })
        box.addView(TextView(a).apply { text = "Chamadas, chat e transmissão\ncom seus amigos."; textSize = 15f; setTextColor(DIM); gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f); setPadding(0, dp(8), 0, 0) })
        return box
    }

    /** Botão de vidro arredondado com selo circular do provedor (como o botão de provedor do desktop). */
    private fun providerButton(label: String, icon: Int, badgeColor: Int, fill: Int, stroke: Int, onClick: () -> Unit): View {
        val r = dpf(18f)
        val fillBg = GradientDrawable().apply { cornerRadius = r; setColor(fill); setStroke(dp(1), stroke) }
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
            text = label; textSize = 16f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); gravity = Gravity.CENTER; maxLines = 1
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(View(a), LinearLayout.LayoutParams(dp(32), 1))   // contrapeso do selo: mantém o texto centralizado
        return row
    }

    private fun field(hint: String, type: Int): EditText {
        val normal = GradientDrawable().apply { cornerRadius = dpf(14f); setColor(0x59060A1E); setStroke(dp(1), 0x26FFFFFF) }
        val focus = GradientDrawable().apply { cornerRadius = dpf(14f); setColor(0x59060A1E); setStroke(dp(1), 0xCC3B82F6.toInt()) }
        return EditText(a).apply {
            this.hint = hint; setHintTextColor(0x88A4ABD6.toInt()); setTextColor(INK); textSize = 16f
            setPadding(dp(16), dp(14), dp(16), dp(14)); background = normal; inputType = type; setSingleLine()
            setOnFocusChangeListener { _, f -> background = if (f) focus else normal }
        }
    }

    private fun emailPanel(): View {
        val panel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(10))
            background = GradientDrawable().apply { cornerRadius = dpf(20f); setColor(0x14FFFFFF); setStroke(dp(1), 0x1FFFFFFF) }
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
            textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), grad, mask); isClickable = true; isFocusable = true
        }
        val sw = TextView(a).apply { textSize = 14f; setTextColor(0xFF9DB7FF.toInt()); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); minHeight = dp(44) }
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
    /** Fundo: gradiente vertical noite→índigo→crepúsculo com brilho azul no alto e roxo embaixo à direita. */
    private class Backdrop(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(NIGHT, INDIGO, DUSK), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * 0.15f, h * 0.12f, w * 1.0f, intArrayOf(0x553B82F6, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
            p.shader = RadialGradient(w * 0.95f, h * 0.95f, w * 1.1f, intArrayOf(0x668B5CF6, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, p)
        }
    }

    /** Brilho suave atrás do logo; termina em transparente antes da borda, então não há contorno quadrado. */
    private class Glow(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val r = minOf(width, height) / 2f
            p.shader = RadialGradient(width / 2f, height / 2f, r, intArrayOf(0x883B82F6.toInt(), 0x448B5CF6, 0x00000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            cv.drawCircle(width / 2f, height / 2f, r, p)
        }
    }
}
