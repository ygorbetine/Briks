package app.briks.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.*
import app.briks.mobile.R

/**
 * Ajustes > Perfil: o mesmo perfil da conta no Briks Desktop. Foto, nome e @usuario são da conta (o core os mantém e o desktop os vê);
 * o status personalizado fica neste aparelho e é enviado aos amigos na sala (no desktop ele também só vive no aparelho).
 */
class ProfileScreen(private val host: UiHost, private val onBack: () -> Unit) {
    private val c = host.activity
    val view = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val scroll: ScrollView = BarScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
    private val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(4), c.dp(16), c.dp(20)) }
    private lateinit var avatar: AvatarView
    private lateinit var nameF: EditText
    private lateinit var nickF: EditText
    private lateinit var statusF: EditText
    private lateinit var handle: TextView

    init {
        val bar = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(8), c.dp(10), c.dp(16), c.dp(6)) }
        val back = CircleButton(c, 44, R.drawable.ic_back, Brand.INK).onTap { onBack() }; back.set(Brand.GLASS, stroke = Brand.GLASS_STROKE); back.contentDescription = "Voltar"
        bar.addView(back)
        bar.addView(c.label("Perfil", 22f, Brand.INK, medium = true).apply { setPadding(c.dp(12), 0, 0, 0) })
        view.addView(bar)
        scroll.addView(col, android.view.ViewGroup.LayoutParams(-1, -2))
        view.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        build()
    }

    /** Foto e identificação mudam por eventos do core; atualiza sem perder o que está sendo digitado. */
    fun refresh() {
        avatar.name = host.myName; avatar.photoUrl = host.myAvatarUrl
        handle.text = if (host.myNick.isNotEmpty()) "@${host.myNick}" else "Defina seu @usuario"
    }

    private fun build() {
        col.removeAllViews()
        val head = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(c.dp(16), c.dp(20), c.dp(16), c.dp(18)); background = c.glass(24f) }
        avatar = c.avatar(104, host.myName, host.myAvatarUrl)
        head.addView(avatar, LinearLayout.LayoutParams(c.dp(104), c.dp(104)))
        head.addView(c.label(host.myName, 20f, Brand.INK, medium = true).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(12), 0, 0) })
        handle = c.label("", 16f, Brand.LINK, medium = true).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(2), 0, 0) }
        head.addView(handle)
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(16), 0, 0) }
        row.addView(c.glassButton("Galeria") { host.pickPhoto(false) }, LinearLayout.LayoutParams(0, c.dp(46), 1f))
        row.addView(c.glassButton("Câmera") { host.pickPhoto(true) }, LinearLayout.LayoutParams(0, c.dp(46), 1f).apply { marginStart = c.dp(10) })
        head.addView(row, LinearLayout.LayoutParams(-1, -2))
        head.addView(c.label("Usar a foto da conta de login", 13f, Brand.LINK, medium = true).apply { setPadding(0, c.dp(14), 0, c.dp(4)); tap { host.resetPhoto() } })
        col.addView(head, LinearLayout.LayoutParams(-1, -2))

        col.addView(c.sectionTitle("Nome"))
        nameF = c.textField("Como os amigos veem você").apply { setText(host.myName) }
        col.addView(nameF, LinearLayout.LayoutParams(-1, c.dp(54)))
        col.addView(c.space(8)); col.addView(c.primaryButton("Salvar nome", radius = 16f) { host.saveName(nameF.text.toString()) }, LinearLayout.LayoutParams(-1, c.dp(48)))

        col.addView(c.sectionTitle("@usuario"))
        nickF = c.textField("seu_usuario").apply { setText(host.myNick) }
        col.addView(nickF, LinearLayout.LayoutParams(-1, c.dp(54)))
        col.addView(c.space(8))
        val nr = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        nr.addView(c.primaryButton("Salvar @usuario", radius = 16f) { host.saveNick(nickF.text.toString()) }, LinearLayout.LayoutParams(0, c.dp(48), 1f))
        nr.addView(c.glassButton("Copiar", radius = 16f) {
            if (host.myNick.isEmpty()) host.toast("Defina seu @usuario primeiro.")
            else { (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("usuario", "@${host.myNick}")); host.toast("@${host.myNick} copiado") }
        }, LinearLayout.LayoutParams(c.dp(120), c.dp(48)).apply { marginStart = c.dp(10) })
        col.addView(nr)

        col.addView(c.sectionTitle("Status personalizado"))
        statusF = c.textField("O que você está fazendo?").apply { setText(host.myStatus) }
        col.addView(statusF, LinearLayout.LayoutParams(-1, c.dp(54)))
        col.addView(c.label("Aparece para os amigos que estão na sala com você.", 12f, Brand.DIM).apply { setPadding(c.dp(4), c.dp(6), 0, c.dp(8)) })
        col.addView(c.primaryButton("Salvar status", radius = 16f) { host.saveStatus(statusF.text.toString()); host.toast("Status salvo") }, LinearLayout.LayoutParams(-1, c.dp(48)))
        refresh()
    }
}
