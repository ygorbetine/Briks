package app.briks.mobile.overlay

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.*
import app.briks.mobile.R
import app.briks.mobile.ui.*

/** Visual do overlay, separado do serviço para poder ser renderizado em PNG no PC (RenderTest) e reaproveitado. */
object OverlayViews {
    class Controls(val view: View, val rings: Map<String, AvatarView>, val bubble: AvatarView?)

    private const val PANEL = 0xF0141052.toInt()

    /** Bolha (recolhida) ou barra de controles (aberta). [dragTarget] recebe o gesto de arrastar/tocar na bolha ou no cabeçalho. */
    fun controls(ctx: Context, host: UiHost, collapsed: Boolean, onExpand: () -> Unit, onCollapse: () -> Unit, onChanged: () -> Unit): Pair<Controls, View> {
        val rings = HashMap<String, AvatarView>()
        if (collapsed) {
            val av = ctx.avatar(52, host.myName, host.myAvatarUrl)
            val box = FrameLayout(ctx).apply { background = ctx.rounded(PANEL, 30f, Brand.ACCENT_LINE, 2); setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4)) }
            box.addView(av, FrameLayout.LayoutParams(ctx.dp(52), ctx.dp(52)))
            av.speaking = (host.micOn && host.myLevel > 0.06f) || host.peers.any { it.level > 0.06f }
            return Controls(box, rings, av) to box
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10)); background = ctx.rounded(PANEL, 22f, Brand.ACCENT_LINE, 2) }
        val who = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun add(id: String, name: String, url: String, level: Float, on: Boolean) {
            val av = ctx.avatar(40, name, url); av.speaking = on && level > 0.06f; rings[id] = av
            who.addView(av, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply { marginEnd = ctx.dp(6) })
        }
        add("me", host.myName, host.myAvatarUrl, host.myLevel, host.micOn)
        val (shown, more) = OverlayGeometry.faces(host.peers.size)
        host.peers.take(shown).forEach { p -> add(p.id, p.name.ifEmpty { p.fp.take(6).ifEmpty { "?" } }, host.friends.firstOrNull { it.fp.isNotEmpty() && it.fp == p.fp }?.avatarUrl ?: "", p.level, true) }
        if (more > 0) who.addView(ctx.label("+$more", 12f, Brand.DIM))
        col.addView(who, LinearLayout.LayoutParams(-2, -2)); col.addView(ctx.space(8))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val mic = CircleButton(ctx, 44, R.drawable.ic_mic).onTap { host.setMic(!host.micOn); onChanged() } as CircleButton
        val deaf = CircleButton(ctx, 44, R.drawable.ic_headset).onTap { host.setDeaf(!host.deaf); onChanged() } as CircleButton
        val leave = CircleButton(ctx, 44, R.drawable.ic_call_end).onTap { host.leaveRoom(); onChanged() } as CircleButton
        mic.contentDescription = "Microfone"; deaf.contentDescription = "Ensurdecer"; leave.contentDescription = "Sair da sala"
        mic.set(if (host.micOn) Brand.ONLINE else Brand.DANGER, if (host.micOn) R.drawable.ic_mic else R.drawable.ic_mic_off)
        deaf.set(if (!host.deaf) Brand.ONLINE else Brand.DANGER, if (!host.deaf) R.drawable.ic_headset else R.drawable.ic_headset_off)
        leave.set(0xFF3A1C3F.toInt(), tint = Brand.DANGER, stroke = Brand.DANGER)
        val shrink = TextView(ctx).apply { text = "▾"; setTextColor(Brand.DIM); textSize = 18f; gravity = Gravity.CENTER; contentDescription = "Recolher"; setOnClickListener { onCollapse() } }
        for (b in listOf<View>(mic, deaf, leave)) row.addView(b, LinearLayout.LayoutParams(ctx.dp(44), ctx.dp(44)).apply { marginStart = ctx.dp(4); marginEnd = ctx.dp(4) })
        row.addView(shrink, LinearLayout.LayoutParams(ctx.dp(32), ctx.dp(44)))
        col.addView(row, LinearLayout.LayoutParams(-2, -2))
        return Controls(col, rings, null) to who
    }

    /** Barra superior da janela da transmissão: título, ampliar (volta ao app) e fechar. */
    fun streamBar(ctx: Context, title: String, onExpand: () -> Unit, onClose: () -> Unit): View {
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dp(10), ctx.dp(4), ctx.dp(4), ctx.dp(4)); setBackgroundColor(0x88000000.toInt()) }
        bar.addView(ctx.label(title, 12f, Color.WHITE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
        fun btn(txt: String, desc: String, f: () -> Unit) = TextView(ctx).apply { text = txt; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER; contentDescription = desc; setOnClickListener { f() } }
        bar.addView(btn("⤢", "Ampliar e voltar ao app", onExpand), LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(36)))
        bar.addView(btn("✕", "Fechar janela", onClose), LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(36)))
        return bar
    }
}
