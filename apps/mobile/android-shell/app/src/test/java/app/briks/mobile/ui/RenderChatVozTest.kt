package app.briks.mobile.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renderiza as telas novas (emoji, anexos, voz) em PNG no PC — sem celular. Saída: A:\BRiskCall\downloads-samsung\pc-render\chat-voz\. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h851dp-xxhdpi")
class RenderChatVozTest {
    private val out = File(System.getProperty("briks.render.out") ?: "build/render").apply { mkdirs() }
    private fun act(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun shot(a: Activity, name: String, v: View, wDp: Int = 392, hDp: Int? = null) {
        val d = a.resources.displayMetrics.density
        val holder = FrameLayout(a).apply { setBackgroundColor(Brand.NIGHT) }
        holder.addView(v, FrameLayout.LayoutParams(-1, if (hDp != null) (hDp * d).toInt() else -2))
        val w = (wDp * d).toInt()
        holder.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(if (hDp != null) (hDp * d).toInt() else 0, if (hDp != null) View.MeasureSpec.EXACTLY else View.MeasureSpec.UNSPECIFIED))
        holder.layout(0, 0, holder.measuredWidth, holder.measuredHeight)
        val bmp = Bitmap.createBitmap(holder.measuredWidth, holder.measuredHeight, Bitmap.Config.ARGB_8888)
        holder.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bmp.width > 0 && bmp.height > 0)
    }

    private fun page(a: Activity, f: LinearLayout.() -> Unit) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14)); f() }

    @Test fun painelDeEmoji() {
        val a = act(); VoiceCtl.init(a)
        val p = EmojiPanel(a) {}
        shot(a, "01-emoji-painel", p, hDp = 340)
        shot(a, "01b-emoji-carinhas", EmojiPanel(a) {}.also { it.showCategory(1) }, hDp = 340)
        shot(a, "01c-emoji-busca-fogo", EmojiPanel(a) {}.also { it.searchFor("coração") }, hDp = 340)
        // escolhe um emoji (vira recente) e renderiza a aba de recentes
        a.getSharedPreferences("briks_ui", 0).edit().putString("emoji_recent", "🔥 😀 ❤️").apply()
        shot(a, "02-emoji-recentes", EmojiPanel(a) {}, hDp = 340)
    }

    @Test fun cartoesDeAnexo() {
        val a = act()
        val tmp = File.createTempFile("foto", ".png"); val bm = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3B82F6.toInt()) }
        tmp.outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun x(id: String, mine: Boolean, st: Xfer.State, name: String, size: Long, done: Long = 0, path: String = "", err: String = ""): Xfer = Xfer(id, "fp", mine).also { it.name = name; it.size = size; it.state = st; it.done = done; it.path = path; it.error = err }
        val list = listOf(
            x("1", false, Xfer.State.OFFERED, "relatorio-final.pdf", 3_400_000),
            x("2", false, Xfer.State.RUNNING, "video-da-festa.mp4", 80_000_000, 32_000_000),
            x("3", false, Xfer.State.DONE, "foto.png", 1_500_000, path = tmp.absolutePath),
            x("4", true, Xfer.State.QUEUED, "planilha.xlsx", 250_000),
            x("5", true, Xfer.State.DONE, "musica.mp3", 4_000_000, path = "/x/musica.mp3"),
            x("6", true, Xfer.State.FAILED, "enorme.iso", 3_000_000_000, err = "O arquivo tem 2,8 GB; o limite pela conversa direta é 2 GB."))
        // a imagem decodifica numa thread: espera a miniatura entrar no cache
        val col = page(a) { }
        fun fill() { col.removeAllViews(); list.forEach { col.addView(a.attachCard(it) {}, LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.dp(10) }) } }
        fill(); Thread.sleep(800); org.robolectric.shadows.ShadowLooper.idleMainLooper(); fill()
        shot(a, "03-anexos-cartoes", col)
    }

    @Test fun transfersSeguemOsEventosDoCore() {
        Transfers.onChange = {}
        fun ev(s: String) = Transfers.onEvent(JSONObject(s))
        ev("""{"ev":"file","kind":"queued","id":"q1","name":"a.zip","size":1000,"peer_fp":"amigo","mine":true,"path":"/e/a.zip"}""")
        assertEquals(Xfer.State.QUEUED, Transfers.forPeer("amigo").single().state)
        ev("""{"ev":"file","kind":"offer","id":"m1","qid":"q1","name":"a.zip","size":1000,"peer_fp":"amigo","mine":true,"path":"/e/a.zip"}""")
        assertEquals("a oferta troca o id da fila pelo da transferência", "m1", Transfers.forPeer("amigo").single().id)
        ev("""{"ev":"file","kind":"progress","id":"m1","peer_fp":"amigo","done":500,"size":1000,"mine":true}""")
        assertEquals(50, AttachLogic.percent(Transfers.forPeer("amigo").single().done, 1000))
        ev("""{"ev":"file","kind":"done","id":"m1","peer_fp":"amigo","size":1000,"mine":true}""")
        assertEquals(Xfer.State.DONE, Transfers.forPeer("amigo").single().state)
        // recebido: oferta -> baixar -> pronto com caminho
        ev("""{"ev":"file","kind":"offer","id":"r1","peer_fp":"amigo","name":"f.png","size":10,"mime":"image/png","mine":false}""")
        assertEquals(Xfer.State.OFFERED, Transfers.forPeer("amigo").first { it.id == "r1" }.state)
        ev("""{"ev":"file","kind":"done","id":"r1","peer_fp":"amigo","name":"f.png","size":10,"mime":"image/png","mine":false,"path":"/r/f.png"}""")
        assertEquals("/r/f.png", Transfers.forPeer("amigo").first { it.id == "r1" }.path)
        ev("""{"ev":"file","kind":"rejected","to_fp":"amigo","name":"x","error":"O arquivo está vazio."}""")
        assertEquals(Xfer.State.FAILED, Transfers.forPeer("amigo").last().state)
        // falha da oferta e volta para a fila (requeue com 'replaces')
        ev("""{"ev":"file","kind":"queued","id":"q2","name":"b.zip","size":9,"peer_fp":"outro","mine":true,"path":"/e/b.zip"}""")
        ev("""{"ev":"file","kind":"offer","id":"m2","qid":"q2","name":"b.zip","size":9,"peer_fp":"outro","mine":true,"path":"/e/b.zip"}""")
        ev("""{"ev":"file","kind":"failed","id":"m2","peer_fp":"outro","mine":true,"error":"conexão encerrada"}""")
        ev("""{"ev":"file","kind":"queued","id":"q2","name":"b.zip","size":9,"peer_fp":"outro","mine":true,"path":"/e/b.zip","replaces":"m2"}""")
        assertEquals(1, Transfers.forPeer("outro").size); assertEquals(Xfer.State.QUEUED, Transfers.forPeer("outro").single().state)
    }

    private fun fakeHost(a: Activity): UiHost = java.lang.reflect.Proxy.newProxyInstance(UiHost::class.java.classLoader, arrayOf(UiHost::class.java)) { _, m, _ ->
        when (m.name) { "getActivity" -> a; "getInRoom" -> true; "getFriends" -> emptyList<Friend>(); "getMyName" -> "Você"; else -> if (m.returnType == Boolean::class.javaPrimitiveType) false else if (m.returnType == String::class.java) "" else null }
    } as UiHost

    @Test fun controlesDeVoz() {
        val a = act(); VoiceCtl.init(a); val h = fakeHost(a)
        val col = LinearLayout(a).apply { setPadding(a.dp(18), a.dp(18), a.dp(18), a.dp(18)) }
        AudioSettings.build(a, h, col); shot(a, "04-audio-e-voz", col)
        val p = Peer("p1").apply { name = "Vinícius"; fp = "fp-vini" }
        a.getSharedPreferences("briks_voice", 0).edit().putInt("pv_fp-vini", 150).apply()
        shot(a, "05-pessoa-volume", PersonSheet.content(a, h, p) {}.also { (it as ViewGroup).setPadding(a.dp(18), a.dp(18), a.dp(18), a.dp(18)) })
    }
}
