package app.briks.mobile.overlay

/** Contas de posição/tamanho do overlay, sem Android (testadas em JVM). */
object OverlayGeometry {
    const val ALPHA_PASSTHROUGH_MAX = 0.8f

    fun clamp(v: Int, size: Int, screen: Int) = v.coerceIn(0, (screen - size).coerceAtLeast(0))

    /** Largura da janela da transmissão a partir da % da tela (25–90) e do mínimo em px. */
    fun streamWidth(screenW: Int, pct: Int, minPx: Int) = (screenW * pct.coerceIn(25, 90) / 100f).toInt().coerceIn(minPx.coerceAtMost(screenW), screenW)

    fun streamHeight(width: Int, aspect: Float) = (width / (if (aspect > 0.2f) aspect else 16f / 9f)).toInt()

    /** Pinça: nova largura limitada entre o mínimo e a tela. */
    fun pinch(width: Int, factor: Float, minPx: Int, screenW: Int) = (width * factor).toInt().coerceIn(minPx.coerceAtMost(screenW), screenW)

    /** % da tela para guardar depois da pinça. */
    fun pctOf(width: Int, screenW: Int) = (width * 100f / screenW).toInt().coerceIn(25, 90)

    /** Com "atravessar toque" o Android 12+ só deixa o toque passar por janelas com opacidade ≤ 0,8. */
    fun effectiveAlpha(pct: Int, passthrough: Boolean): Float { val a = pct.coerceIn(30, 100) / 100f; return if (passthrough) minOf(a, ALPHA_PASSTHROUGH_MAX) else a }

    /** Posição lembrada (-1 = nenhuma) ou a padrão, sempre dentro da tela. */
    fun restore(saved: Int, default: Int, size: Int, screen: Int) = clamp(if (saved >= 0) saved else default, size, screen)

    /** Bolinha de uma pessoa: iniciais não importam aqui; só decide quantos rostos cabem e quantos viram "+N". */
    fun faces(total: Int, max: Int = 5): Pair<Int, Int> = minOf(total, max) to (total - max).coerceAtLeast(0)
}
