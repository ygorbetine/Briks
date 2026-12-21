package app.briks.mobile.ui

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.*
import app.briks.mobile.R
import app.briks.mobile.overlay.OverlayHub
import app.briks.mobile.overlay.OverlayPrefs
import app.briks.mobile.overlay.TestSource

/** Ajustes: cartão do perfil, modo de rede (Direto/Servidor) em opções de rádio, diagnóstico recolhível e Sair da conta. */
class SettingsScreen(private val host: UiHost, private val onAppearance: () -> Unit, private val onProfile: () -> Unit) {
    private val c = host.activity
    val view: ScrollView = BarScrollView(c).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
    private val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(20), c.dp(20), c.dp(20)) }
    private var logOpen = false

    init { view.addView(col, android.view.ViewGroup.LayoutParams(-1, -2)); refresh() }

    fun refresh() {
        col.removeAllViews()
        col.addView(c.label("Ajustes", 24f, Brand.INK, medium = true)); col.addView(c.space(16))

        // perfil: foto do Briks, nome e @usuario (o código técnico fica em "Detalhes avançados")
        val prof = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(16), c.dp(12), c.dp(16)); background = c.ripple(c.glass(20f), 20f); tap { onProfile() } }
        prof.addView(c.avatar(56, host.myName, host.myAvatarUrl, 1))
        val pc = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, 0, 0) }
        pc.addView(c.label(host.myName, 18f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        pc.addView(c.label(if (host.myNick.isNotEmpty()) "@${host.myNick}" else "Conectando ao Briks…", 15f, Brand.LINK, medium = true).apply { setPadding(0, c.dp(3), 0, 0) })
        if (host.myStatus.isNotEmpty()) pc.addView(c.label(host.myStatus, 13f, Brand.DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, c.dp(3), 0, 0) })
        prof.addView(pc, LinearLayout.LayoutParams(0, -2, 1f))
        prof.addView(c.icon(R.drawable.ic_chevron, Brand.DIM, 22))
        col.addView(prof, LinearLayout.LayoutParams(-1, -2))

        // aparência
        col.addView(c.sectionTitle("Personalização"))
        val ap = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(14), c.dp(14), c.dp(14)); background = c.ripple(c.glass(18f), 18f); tap { onAppearance() } }
        val sw = View(c).apply { background = c.gradientFill(14f, intArrayOf(Brand.BLUE, Brand.VIOLET)) }
        ap.addView(sw, LinearLayout.LayoutParams(c.dp(40), c.dp(40)))
        val at = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, c.dp(8), 0) }
        at.addView(c.label("Aparência", 16f, Brand.INK, medium = true)); at.addView(c.label("Tema ${Themes.find(Themes.prefs.themeId).name} · cores, texto, densidade", 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0) })
        ap.addView(at, LinearLayout.LayoutParams(0, -2, 1f)); ap.addView(c.icon(R.drawable.ic_chevron, Brand.DIM, 22))
        col.addView(ap, LinearLayout.LayoutParams(-1, -2))
        col.addView(c.space(8))
        val snd = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(12), c.dp(14), c.dp(12)); background = c.glass(18f) }
        val st = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        st.addView(c.label("Som de abertura", 16f, Brand.INK, medium = true)); st.addView(c.label("Toca ao abrir o app, como no Briks do computador. Não toca no modo silencioso.", 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0) })
        snd.addView(st, LinearLayout.LayoutParams(0, -2, 1f))
        val sw2 = Switch(c).apply {
            isChecked = IntroSound.enabled(c); contentDescription = "Som de abertura"
            val on = intArrayOf(android.R.attr.state_checked); val off = intArrayOf()
            thumbTintList = android.content.res.ColorStateList(arrayOf(on, off), intArrayOf(Brand.ON_ACCENT, Brand.DIM))
            trackTintList = android.content.res.ColorStateList(arrayOf(on, off), intArrayOf(Brand.BLUE, Brand.GLASS_STROKE))
            setOnCheckedChangeListener { _, v -> IntroSound.setEnabled(c, v) }
        }
        snd.addView(sw2)
        col.addView(snd, LinearLayout.LayoutParams(-1, -2))

        // rede
        col.addView(c.sectionTitle("Rede das chamadas"))
        val net = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        net.addView(option("Direto (P2P)", "Liga você direto aos amigos. Menor atraso em salas pequenas.", R.drawable.ic_wifi, "p2p"))
        net.addView(c.space(8))
        net.addView(option("Servidor (SFU)", if (host.sfuConfigured) "Passa por um servidor. Melhor para salas grandes e transmissões." else "Ainda não configurado neste app; a chamada volta para o modo Direto.", R.drawable.ic_cloud, "sfu"))
        col.addView(net)
        if (host.inRoom) col.addView(c.label("Saia da sala para trocar o modo.", 12f, Brand.WARN).apply { setPadding(c.dp(4), c.dp(8), 0, 0) })

        overlaySection()

        // diagnóstico
        col.addView(c.sectionTitle("Diagnóstico"))
        val dg = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); background = c.glass(18f) }
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tap { logOpen = !logOpen; refresh() } }
        head.addView(c.label("Conexão: ${friendlyStatus(host.status)}", 14f, Brand.INK).apply { maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(c.label(if (logOpen) "Ocultar" else "Detalhes avançados", 13f, Brand.LINK, medium = true))
        dg.addView(head)
        if (logOpen) dg.addView(c.label("Detalhe técnico: ${host.status}", 11f, Brand.DIM).apply { setPadding(0, c.dp(10), 0, 0); setTextIsSelectable(true) })
        if (logOpen && host.myFp.isNotEmpty()) dg.addView(c.label("Código técnico: ${host.myFp}", 11f, Brand.DIM).apply { setPadding(0, c.dp(10), 0, 0); setTextIsSelectable(true) })
        if (logOpen) dg.addView(c.label(host.log.takeLast(12).joinToString("\n").ifEmpty { "Nada registrado ainda." }, 11f, Brand.DIM).apply { setPadding(0, c.dp(10), 0, 0); setLineSpacing(0f, 1.1f) })
        col.addView(dg, LinearLayout.LayoutParams(-1, -2))

        // conta
        col.addView(c.sectionTitle("Conta"))
        host.loadDevices()
        devicesCard(c, { host.revokeDevice(it) }) { refresh() }?.let { col.addView(it, LinearLayout.LayoutParams(-1, -2)); col.addView(c.space(12)) }
        if (IdentityAdopt.wrongIdentity) col.addView(c.label(IdentityAdopt.EXPLAIN, 13f, Brand.WARN).apply { setPadding(c.dp(4), 0, c.dp(4), c.dp(8)); setLineSpacing(0f, 1.1f) })
        col.addView(c.glassButton("Ligar ao meu computador (QR)") { PairActivity.open(c) }, LinearLayout.LayoutParams(-1, c.dp(52)).apply { bottomMargin = c.dp(10) })
        col.addView(c.glassButton("Sair da conta", Brand.DANGER) { host.logout() }.apply {
            background = c.ripple(c.rounded(0x22E95555, 18f, 0x66E95555), 18f)
        }, LinearLayout.LayoutParams(-1, c.dp(52)))
        col.addView(c.label("Briks ${host.versionName}", 12f, Brand.FAINT).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(20), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun option(title: String, desc: String, iconRes: Int, mode: String): View {
        val sel = host.netMode == mode
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(14), c.dp(14), c.dp(14), c.dp(14))
            background = c.ripple(if (sel) c.rounded(Brand.ACCENT_SOFT, 18f, Brand.ACCENT_LINE, 2) else c.glass(18f), 18f)
            tap { if (!host.inRoom) { host.setNetMode(mode); refresh() } }
        }
        val disc = FrameLayout(c).apply { background = c.rounded(if (sel) Brand.ACCENT_SOFT else Brand.GLASS_STRONG, 20f) }
        disc.addView(ImageView(c).apply { setImageResource(iconRes); setColorFilter(if (sel) Brand.LINK else Brand.DIM) }, FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER))
        row.addView(disc, LinearLayout.LayoutParams(c.dp(40), c.dp(40)))
        val tc = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(14), 0, c.dp(10), 0) }
        tc.addView(c.label(title, 16f, Brand.INK, medium = true)); tc.addView(c.label(desc, 13f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0); setLineSpacing(0f, 1.1f) })
        row.addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
        if (sel) row.addView(c.icon(R.drawable.ic_check, Brand.LINK, 22))
        return row
    }

    // ---------------------------------------------------------------- overlay
    private fun overlaySection() {
        val op = OverlayPrefs(c)
        col.addView(c.sectionTitle("Overlay"))
        val granted = OverlayHub.canDraw(c)
        val card = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); background = c.glass(18f) }
        card.addView(toggle("Mostrar por cima de outros apps", "Controles da chamada e a transmissão numa janelinha flutuante enquanto você usa outro app ou jogo.", op.enabled && granted) { on ->
            if (!on) { op.enabled = false; op.pendingEnable = false; OverlayHub.stop(c); refresh() }
            else if (granted) { op.enabled = true; OverlayHub.sync(c); refresh() }
            else askPermission(op)
        })
        if (op.enabled && !granted) card.addView(c.label("A permissão foi retirada nas configurações do Android. Sem ela, a chamada usa a janela de imagem sobre imagem (PiP).", 12f, Brand.WARN).apply { setPadding(0, c.dp(8), 0, 0) })
        if (op.enabled && granted) {
            card.addView(c.space(10))
            card.addView(toggle("Mostrar controles de voz", "Bolha com mutar, ensurdecer, sair e quem está falando. Toque nela para abrir.", op.showControls) { op.showControls = it })
            card.addView(c.space(6))
            card.addView(toggle("Atravessar toque", "A janela da transmissão só serve para ver: seus toques passam direto para o app de baixo (limita a opacidade a 80%).", op.passthrough) { op.passthrough = it })
            card.addView(c.space(10))
            card.addView(slider("Transparência", 30, 100, op.alphaPct, "%") { op.alphaPct = it })
            card.addView(slider("Tamanho da transmissão", 25, 90, op.sizePct, "%") { op.sizePct = it })
            card.addView(c.space(10))
            card.addView(c.glassButton("Testar janela de transmissão") {
                if (OverlayHub.stream == null) { OverlayHub.showStream(TestSource()); host.toast("Saia do Briks para ver a janela de teste.") } else { OverlayHub.showStream(null); host.toast("Teste encerrado.") }
                OverlayHub.sync(c)
            }, LinearLayout.LayoutParams(-1, c.dp(46)))
            card.addView(c.space(8))
            card.addView(c.glassButton("Voltar posições ao padrão") { op.clearPositions(); host.toast("Posições redefinidas.") }, LinearLayout.LayoutParams(-1, c.dp(46)))
        }
        col.addView(card, LinearLayout.LayoutParams(-1, -2))
    }

    /** Fluxo guiado: explica o que é, manda para a tela do Android e, ao voltar com a permissão, liga sozinho. */
    private fun askPermission(op: OverlayPrefs) {
        android.app.AlertDialog.Builder(c)
            .setTitle("Permitir exibir sobre outros apps")
            .setMessage("Para mostrar a chamada e a transmissão por cima de outros apps, o Android precisa da permissão \"Exibir sobre outros apps\".\n\n1. Toque em \"Abrir configurações\".\n2. Ache o Briks na lista e ative a chave.\n3. Volte ao Briks: o overlay liga sozinho.\n\nSe preferir não permitir, a chamada continua na janela de imagem sobre imagem (PiP).")
            .setPositiveButton("Abrir configurações") { _, _ -> op.pendingEnable = true; OverlayHub.openPermissionScreen(c) }
            .setNegativeButton("Agora não") { _, _ -> host.toast("Sem a permissão, a chamada usa a janela PiP.") ; refresh() }
            .show()
    }

    private fun toggle(title: String, desc: String, on: Boolean, f: (Boolean) -> Unit): View {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tc = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, c.dp(10), 0) }
        tc.addView(c.label(title, 15f, Brand.INK, medium = true)); tc.addView(c.label(desc, 12f, Brand.DIM).apply { setPadding(0, c.dp(3), 0, 0); setLineSpacing(0f, 1.1f) })
        row.addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
        val sw = Switch(c).apply { isChecked = on; setOnCheckedChangeListener { b, v -> if (b.isPressed) f(v) } }
        sw.thumbTintList = android.content.res.ColorStateList.valueOf(if (on) Brand.LINK else Brand.DIM)
        row.addView(sw)
        return row
    }

    private fun slider(title: String, min: Int, max: Int, value: Int, unit: String, f: (Int) -> Unit): View {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val lab = c.label("$title: $value$unit", 13f, Brand.DIM)
        box.addView(lab)
        val sb = SeekBar(c).apply {
            this.max = max - min; progress = value - min
            progressTintList = android.content.res.ColorStateList.valueOf(Brand.LINK); thumbTintList = android.content.res.ColorStateList.valueOf(Brand.LINK)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { lab.text = "$title: ${p + min}$unit"; if (user) f(p + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(sb, LinearLayout.LayoutParams(-1, -2))
        return box
    }
}
