package app.briks.mobile.ui

import android.content.Context
import android.widget.ScrollView

/**
 * ScrollView com folga embaixo (a barra de abas flutuante, dada pelo AppShell como paddingBottom).
 * O ScrollView do Android não conta o paddingBottom no alcance da rolagem: com o conteúdo um pouco mais baixo que a tela,
 * ele acha que não há o que rolar e não captura o gesto em cima de itens tocáveis, e o último fica atrás da barra.
 */
class BarScrollView(c: Context) : ScrollView(c) {
    override fun computeVerticalScrollRange(): Int = super.computeVerticalScrollRange() + if (childCount > 0) paddingBottom else 0
}
