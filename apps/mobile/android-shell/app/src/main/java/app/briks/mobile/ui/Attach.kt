package app.briks.mobile.ui

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.*
import app.briks.mobile.Core
import app.briks.mobile.R
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Uma transferência de arquivo/imagem (enviada ou recebida) como a conversa mostra. */
class Xfer(var id: String, val fp: String, val mine: Boolean) {
    enum class State { QUEUED, WAITING, OFFERED, RUNNING, DONE, FAILED, CANCELLED }
    var qid = ""; var name = "arquivo"; var size = 0L; var mime = ""; var path = ""; var error = ""
    var state = State.QUEUED; var done = 0L; val at = System.currentTimeMillis()
    val kind get() = AttachLogic.kindOf(name, mime)
    val active get() = state == State.QUEUED || state == State.WAITING || state == State.OFFERED || state == State.RUNNING
}

/** Estado dos anexos por amigo, alimentado pelos eventos "file" do core (os mesmos do desktop: queued, offer, progress, accepted, done, failed, cancelled, rejected). */
object Transfers {
    private val all = ArrayList<Xfer>()
    @Volatile var onChange: (String) -> Unit = {}     // recebe o fp do amigo cujo cartão mudou

    fun forPeer(fp: String): List<Xfer> = all.filter { it.fp == fp }
    private fun find(id: String, path: String = "", fp: String = ""): Xfer? =
        if (id.isNotEmpty()) all.firstOrNull { it.id == id || it.qid == id } ?: (if (path.isNotEmpty()) all.firstOrNull { it.mine && it.fp == fp && it.path == path && it.active } else null) else null

    fun onEvent(e: JSONObject) {
        val kind = e.optString("kind"); val id = e.optString("id"); val fp = e.optString("peer_fp").ifEmpty { e.optString("to_fp") }
        val mine = e.optBoolean("mine", kind == "rejected")
        var x = find(id, e.optString("path"), fp)
        when (kind) {
            "queued" -> {
                val old = e.optString("replaces"); if (old.isNotEmpty()) x = find(old) ?: x
                if (x == null) { x = Xfer(id, fp, true); all.add(x) }
                x.id = id; x.qid = id; x.state = Xfer.State.QUEUED; x.done = 0; x.error = ""
            }
            "offer" -> {
                if (x == null) { x = Xfer(id, fp, mine); all.add(x) }
                val qid = e.optString("qid"); if (qid.isNotEmpty()) x.qid = qid
                x.id = id; x.state = if (mine) Xfer.State.WAITING else Xfer.State.OFFERED
            }
            "progress", "accepted" -> { if (x == null) return; x.state = Xfer.State.RUNNING; if (e.has("done")) x.done = e.optLong("done") }
            "done" -> { if (x == null) { x = Xfer(id, fp, mine); all.add(x) }; x.state = Xfer.State.DONE; x.done = x.size }
            "cancelled" -> { if (x == null) return; x.state = Xfer.State.CANCELLED }
            "failed" -> { if (x == null) { if (fp.isEmpty()) return; x = Xfer(id, fp, mine); all.add(x) }; x.state = Xfer.State.FAILED; x.error = e.optString("error") }
            "rejected" -> { if (fp.isEmpty()) return; x = Xfer("rej-" + UUID.randomUUID(), fp, true); all.add(x); x.state = Xfer.State.FAILED; x.error = e.optString("error") }
            else -> return
        }
        if (e.has("name") && e.optString("name").isNotEmpty()) x.name = e.optString("name")
        if (e.has("size") && e.optLong("size") > 0) x.size = e.optLong("size")
        if (e.has("mime") && !e.isNull("mime")) x.mime = e.optString("mime")
        if (e.has("path") && !e.isNull("path") && e.optString("path").isNotEmpty()) x.path = e.optString("path")
        if (kind == "cancelled") AttachKit.cleanup(x)
        onChange(x.fp)
    }
}

/** Escolher (galeria, arquivos, câmera), copiar para a pasta do app e mandar ao core; abrir, salvar, aceitar e cancelar. */
object AttachKit {
    const val REQ_PHOTO = 80; const val REQ_FILE = 81; const val REQ_CAMERA = 82; const val REQ_SAVE = 83
    private const val AUTH = "app.briks.mobile.files"
    private var targetFp = ""; private var cameraFile: File? = null; private var savePath = ""
    private val ui = Handler(Looper.getMainLooper())

    /** Menu "Anexar": foto/vídeo, arquivo e câmera. [fp] é o amigo da conversa. */
    fun menu(a: Activity, fp: String) {
        targetFp = fp
        try { val lim = System.currentTimeMillis() - 31L * 24 * 3600 * 1000; File(a.filesDir, "envio").listFiles()?.forEach { if (it.lastModified() < lim) it.deleteRecursively() } } catch (_: Exception) {}   // cópias de envio passam do prazo da fila (30 dias)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        var d: Dialog? = null
        col.addView(Sheets.action(a, R.drawable.ic_image, "Foto ou vídeo", "Da galeria do celular") { d?.dismiss(); pick(a, true) })
        col.addView(Sheets.action(a, R.drawable.ic_file, "Arquivo", "Qualquer arquivo, até 2 GB por envio") { d?.dismiss(); pick(a, false) })
        col.addView(Sheets.action(a, R.drawable.ic_camera, "Câmera", "Tirar uma foto agora") { d?.dismiss(); camera(a) })
        d = Sheets.show(a, "Enviar", col)
    }

    private fun pick(a: Activity, media: Boolean) {
        try {
            val i = if (media) {
                if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 10)
                else Intent(Intent.ACTION_GET_CONTENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*")).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addCategory(Intent.CATEGORY_OPENABLE)
            } else Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addCategory(Intent.CATEGORY_OPENABLE)
            a.startActivityForResult(i, if (media) REQ_PHOTO else REQ_FILE)
        } catch (e: Exception) { toast(a, "Não consegui abrir o seletor de arquivos.") }
    }

    private fun camera(a: Activity) {
        try {
            val dir = File(a.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "foto-${System.currentTimeMillis()}.jpg"); cameraFile = f
            val u = androidx.core.content.FileProvider.getUriForFile(a, AUTH, f)
            a.startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION), REQ_CAMERA)
        } catch (e: Exception) { toast(a, "Não consegui abrir a câmera.") }
    }

    /** Chamado pela MainActivity em onActivityResult; devolve true se o pedido era dos anexos. */
    fun onResult(a: Activity, req: Int, res: Int, data: Intent?): Boolean {
        if (req !in REQ_PHOTO..REQ_SAVE) return false
        if (res != Activity.RESULT_OK) { if (req == REQ_CAMERA) cameraFile?.delete(); return true }
        when (req) {
            REQ_CAMERA -> cameraFile?.let { f -> if (f.length() > 0) sendFile(a, targetFp, f, move = true) }
            REQ_SAVE -> data?.data?.let { u -> val src = savePath; Thread { try { File(src).inputStream().use { i -> a.contentResolver.openOutputStream(u)!!.use { o -> i.copyTo(o) } }; ui.post { toast(a, "Arquivo salvo.") } } catch (e: Exception) { ui.post { toast(a, "Não consegui salvar o arquivo.") } } }.start() }
            else -> {
                val uris = ArrayList<Uri>(); data?.clipData?.let { c -> for (i in 0 until c.itemCount) uris.add(c.getItemAt(i).uri) }; if (uris.isEmpty()) data?.data?.let { uris.add(it) }
                val fp = targetFp
                for (u in uris.take(AttachLogic.MAX_QUEUE)) sendUri(a, fp, u)
            }
        }
        return true
    }

    private fun sendUri(a: Activity, fp: String, u: Uri) {
        var name = "arquivo"; var size = -1L
        try { a.contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val s = c.getColumnIndex(OpenableColumns.SIZE); if (n >= 0) name = c.getString(n) ?: name; if (s >= 0 && !c.isNull(s)) size = c.getLong(s) } } } catch (_: Exception) {}
        if (name == "arquivo" || !name.contains('.')) { val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(a.contentResolver.getType(u)); if (ext != null && !name.contains('.')) name += ".$ext" }
        if (size >= 0) AttachLogic.reject(size)?.let { why -> toast(a, "$name: $why"); return }
        Thread {
            try {
                val dir = File(a.filesDir, "envio/${UUID.randomUUID()}").apply { mkdirs() }
                val f = File(dir, AttachLogic.safeName(name))
                a.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                ui.post { sendFile(a, fp, f, move = false) }
            } catch (e: Exception) { ui.post { toast(a, "Não consegui ler $name.") } }
        }.start()
    }

    /** Põe o arquivo (já dentro da pasta do app) na fila do core para o amigo; o core confere limite/tamanho de novo e oferece quando o canal abrir. */
    fun sendFile(a: Activity, fp: String, f: File, move: Boolean) {
        var file = f
        if (move) { val dir = File(a.filesDir, "envio/${UUID.randomUUID()}").apply { mkdirs() }; val t = File(dir, f.name); if (f.renameTo(t)) file = t else { f.copyTo(t); f.delete(); file = t } }
        AttachLogic.reject(file.length())?.let { why -> toast(a, "${file.name}: $why"); file.delete(); return }
        Core.send("file.send", JSONObject().put("path", file.absolutePath).put("to_fp", fp).put("dm", true))
    }

    fun accept(id: String) = Core.send("file.accept", JSONObject().put("id", id))
    fun cancel(id: String) = Core.send("file.cancel", JSONObject().put("id", id))

    /** Apaga a cópia de envio quando acabou (feito ou cancelado). */
    fun cleanup(x: Xfer) { if (x.mine && x.path.contains("/envio/")) try { File(x.path).parentFile?.deleteRecursively() } catch (_: Exception) {} }

    fun open(a: Activity, x: Xfer) {
        val f = File(x.path); if (!f.exists()) { toast(a, "O arquivo não está mais no celular."); return }
        val mime = x.mime.ifEmpty { android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*" }
        try {
            val u = androidx.core.content.FileProvider.getUriForFile(a, AUTH, f)
            a.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Abrir com"))
        } catch (e: ActivityNotFoundException) { toast(a, "Nenhum app para abrir esse tipo de arquivo.") } catch (e: Exception) { toast(a, "Não consegui abrir o arquivo.") }
    }

    fun save(a: Activity, x: Xfer) {
        savePath = x.path
        try { a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(x.mime.ifEmpty { "application/octet-stream" }).putExtra(Intent.EXTRA_TITLE, x.name), REQ_SAVE) }
        catch (e: Exception) { toast(a, "Não consegui abrir o seletor para salvar.") }
    }

    private fun toast(a: Context, m: String) = Toast.makeText(a, m, Toast.LENGTH_SHORT).show()

    // ---- miniaturas
    private val thumbs = object : android.util.LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    fun thumb(path: String, maxPx: Int, done: () -> Unit): Bitmap? {
        thumbs.get("$path@$maxPx")?.let { return it }
        Thread {
            val bmp = decode(path, maxPx)
            if (bmp != null) { thumbs.put("$path@$maxPx", bmp); ui.post(done) }
        }.start()
        return null
    }
    fun decode(path: String, maxPx: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(path, o)
        var s = 1; while (o.outWidth / (s * 2) >= maxPx || o.outHeight / (s * 2) >= maxPx) s *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (_: Throwable) { null }

    /** Tela cheia: a imagem ampliada com pinça e arrasto; toque no X fecha. */
    fun viewer(a: Activity, x: Xfer) {
        val bmp = decode(x.path, 2048) ?: run { toast(a, "Não consegui abrir a imagem."); return }
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = FrameLayout(a).apply { setBackgroundColor(Color.BLACK) }
        val iv = ImageView(a).apply { scaleType = ImageView.ScaleType.MATRIX; setImageBitmap(bmp) }
        root.addView(iv, FrameLayout.LayoutParams(-1, -1))
        val m = Matrix(); var scale = 1f; var base = 1f
        fun fit() { val w = iv.width.toFloat(); val h = iv.height.toFloat(); if (w == 0f) return; base = minOf(w / bmp.width, h / bmp.height); scale = base; m.reset(); m.postScale(base, base); m.postTranslate((w - bmp.width * base) / 2, (h - bmp.height * base) / 2); iv.imageMatrix = m }
        iv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
        val sd = ScaleGestureDetector(a, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(g: ScaleGestureDetector): Boolean { val f = (scale * g.scaleFactor).coerceIn(base, base * 6) / scale; scale *= f; m.postScale(f, f, g.focusX, g.focusY); iv.imageMatrix = m; return true }
        })
        var lx = 0f; var ly = 0f
        iv.setOnTouchListener { _, ev ->
            sd.onTouchEvent(ev)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { lx = ev.x; ly = ev.y }
                android.view.MotionEvent.ACTION_MOVE -> if (!sd.isInProgress && ev.pointerCount == 1) { m.postTranslate(ev.x - lx, ev.y - ly); iv.imageMatrix = m; lx = ev.x; ly = ev.y }
                android.view.MotionEvent.ACTION_POINTER_UP -> { val k = if (ev.actionIndex == 0) 1 else 0; lx = ev.getX(k); ly = ev.getY(k) }
            }
            true
        }
        val close = CircleButton(a, 44, R.drawable.ic_close, Color.WHITE).onTap { d.dismiss() }; close.set(0x66000000, stroke = 0x33FFFFFF); close.contentDescription = "Fechar"
        root.addView(close, FrameLayout.LayoutParams(a.dp(44), a.dp(44), Gravity.TOP or Gravity.END).apply { topMargin = a.dp(36); marginEnd = a.dp(16) })
        val save = CircleButton(a, 44, R.drawable.ic_download, Color.WHITE).onTap { save(a, x) }; save.set(0x66000000, stroke = 0x33FFFFFF); save.contentDescription = "Salvar"
        root.addView(save, FrameLayout.LayoutParams(a.dp(44), a.dp(44), Gravity.TOP or Gravity.END).apply { topMargin = a.dp(36); marginEnd = a.dp(70) })
        d.setContentView(root); d.show()
    }
}

/** O cartão de um anexo dentro da conversa: miniatura da imagem (toque amplia) ou ícone + nome/tamanho, progresso e botões Baixar/Cancelar/Abrir/Salvar. */
fun Activity.attachCard(x: Xfer, refresh: () -> Unit): View {
    val a = this
    val box = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
        background = if (x.mine) a.rounded(Brand.ACCENT_SOFT, 20f, Brand.ACCENT_LINE) else a.glass(20f, strong = true)
    }
    val maxW = (resources.displayMetrics.widthPixels * 0.72f).toInt().coerceAtMost(a.dp(360))
    val canPreview = x.kind == AttachLogic.Kind.IMAGE && x.path.isNotEmpty() && File(x.path).exists() && (x.state == Xfer.State.DONE || x.mine)
    if (canPreview) {
        val bmp = AttachKit.thumb(x.path, 640) { refresh() }
        val iv = ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = "Imagem ${x.name}"
            clipToOutline = true; outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, a.rpx(14f)) } }
            if (bmp != null) setImageBitmap(bmp) else setBackgroundColor(Brand.GLASS_STRONG)
            tap { AttachKit.viewer(a, x) }
        }
        val ratio = if (bmp != null && bmp.width > 0) (bmp.height.toFloat() / bmp.width).coerceIn(0.5f, 1.4f) else 0.75f
        box.addView(iv, LinearLayout.LayoutParams(maxW - a.dp(20), ((maxW - a.dp(20)) * ratio).toInt()))
        box.addView(a.space(8))
    }
    val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val ic = when (x.kind) { AttachLogic.Kind.IMAGE -> R.drawable.ic_image; AttachLogic.Kind.AUDIO, AttachLogic.Kind.VIDEO -> R.drawable.ic_music; else -> R.drawable.ic_file }
    head.addView(a.icon(ic, Brand.LINK, 26), LinearLayout.LayoutParams(a.dp(26), a.dp(26)))
    val tc = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(10), 0, 0, 0) }
    tc.addView(a.label(x.name, 15f, Brand.INK, medium = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
    val sub = when (x.state) {
        Xfer.State.QUEUED -> "Na fila · segue quando o amigo ficar online"
        Xfer.State.WAITING -> "Aguardando o amigo baixar"
        Xfer.State.OFFERED -> "Quer enviar ${AttachLogic.size(x.size)}"
        Xfer.State.RUNNING -> "${AttachLogic.size(x.done)} de ${AttachLogic.size(x.size)} · ${AttachLogic.percent(x.done, x.size)}%"
        Xfer.State.DONE -> AttachLogic.size(x.size) + if (x.mine) " · enviado" else " · recebido"
        Xfer.State.FAILED -> "Falhou" + if (x.error.isNotEmpty()) ": ${x.error}" else ""
        Xfer.State.CANCELLED -> "Cancelado"
    }
    tc.addView(a.label(sub, 12f, if (x.state == Xfer.State.FAILED) Brand.DANGER else Brand.DIM).apply { setPadding(0, a.dp(2), 0, 0) })
    head.addView(tc, LinearLayout.LayoutParams(0, -2, 1f))
    box.addView(head, LinearLayout.LayoutParams(maxW - a.dp(20), -2))
    if (x.state == Xfer.State.RUNNING) {
        val pb = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = AttachLogic.percent(x.done, x.size); progressTintList = android.content.res.ColorStateList.valueOf(Brand.LINK) }
        box.addView(pb, LinearLayout.LayoutParams(-1, a.dp(6)).apply { topMargin = a.dp(8) })
    }
    val actions = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    fun btn(t: String, primary: Boolean, f: () -> Unit) { actions.addView((if (primary) a.primaryButton(t, radius = 14f) { f() } else a.glassButton(t, radius = 14f) { f() }), LinearLayout.LayoutParams(-2, a.dp(40)).apply { marginStart = a.dp(8) }) }
    when (x.state) {
        Xfer.State.OFFERED -> { btn("Recusar", false) { AttachKit.cancel(x.id) }; btn("Baixar", true) { AttachKit.accept(x.id) } }
        Xfer.State.QUEUED, Xfer.State.WAITING, Xfer.State.RUNNING -> btn("Cancelar", false) { AttachKit.cancel(x.id) }
        Xfer.State.DONE -> if (x.path.isNotEmpty()) { if (!x.mine) btn("Salvar", false) { AttachKit.save(a, x) }; btn("Abrir", true) { AttachKit.open(a, x) } }
        else -> {}
    }
    if (actions.childCount > 0) box.addView(actions, LinearLayout.LayoutParams(maxW - a.dp(20), -2).apply { topMargin = a.dp(8) })
    return box
}
