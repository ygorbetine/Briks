package app.briks.mobile.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.*
import app.briks.mobile.Core
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import org.json.JSONObject

/**
 * "Ligar ao meu computador": lê o QR do Briks do PC (câmera própria com Camera2 + ZXing, sem Google Play Services) ou aceita o código de
 * 6 dígitos (o PC mostra "Aprovar este celular?" com 4 números de conferência que aparecem aqui também). A frase de 12 palavras é só o plano B.
 * O core faz o resto (pair.scan / pair.request); o resultado volta por [IdentityAdopt.pairListener].
 */
class PairActivity : Activity() {
    private lateinit var ui: PairUi
    private var cam: QrCamera? = null
    private var busy = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui = PairUi(this, onCode = { code -> sendCode(code) }, onTwelve = { IdentityAdopt.show(this) }, onClose = { finish() })
        setContentView(ui.root)
        IdentityAdopt.pairListener = { e -> runOnUiThread { onCore(e) } }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera() else requestPermissions(arrayOf(Manifest.permission.CAMERA), 7)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code == 7) { if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) startCamera() else ui.noCamera("Sem permissão da câmera. Digite o código de 6 dígitos abaixo.") }
    }

    private fun startCamera() {
        cam = QrCamera(this, ui.textureView, onText = { t -> runOnUiThread { if (!busy && t.startsWith("briks-pair1.")) { busy = true; ui.status("Lendo o QR…", false); Core.send("pair.scan", JSONObject().put("text", t)) } } },
            onFail = { m -> runOnUiThread { ui.noCamera(m) } })
        cam?.start()
    }

    private fun sendCode(code: String) {
        if (busy) return
        if (code.length != 6) { ui.status("O código tem 6 números.", true); return }
        busy = true; ui.status("Pedindo ao computador…", false)
        Core.send("pair.request", JSONObject().put("code", code).put("name", "${Build.MANUFACTURER} ${Build.MODEL}".trim()))
    }

    private fun onCore(e: JSONObject) {
        when (e.optString("ev")) {
            "pair.waiting" -> ui.waiting(e.optString("confirm"))
            "pair.result" -> if (e.optBoolean("ok")) {
                ui.status("Pronto! Este celular agora usa a identidade do seu computador.", false)
                IdentityAdopt.wrongIdentity = false
                android.widget.Toast.makeText(this, "Celular ligado ao seu computador. Buscando seus grupos…", android.widget.Toast.LENGTH_LONG).show()
                ui.root.postDelayed({ finish() }, 1200)
            } else { busy = false; ui.status(e.optString("message").ifEmpty { "Não foi possível ligar. Tente de novo." }, true) }
        }
    }

    override fun onDestroy() { cam?.stop(); Core.send("pair.cancel_phone"); IdentityAdopt.pairListener = {}; super.onDestroy() }

    companion object { fun open(a: Activity) = a.startActivity(Intent(a, PairActivity::class.java)) }
}

/** Tela (só views; o teste de renderização no PC desenha isto sem câmera). */
class PairUi(private val c: Context, onCode: (String) -> Unit, onTwelve: () -> Unit, onClose: () -> Unit) {
    val root = FrameLayout(c).apply { setBackgroundColor(Brand.NIGHT) }
    val textureView = TextureView(c)
    private val camBox = FrameLayout(c).apply { background = c.rounded(0xFF000000.toInt(), 24f); clipToOutline = true }
    private val statusV = c.label("", 14f, Brand.DIM).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private val code = c.textField("000000", InputType.TYPE_CLASS_NUMBER).apply { gravity = Gravity.CENTER; textSize = 22f; letterSpacing = 0.25f; filters = arrayOf(android.text.InputFilter.LengthFilter(6)) }
    private val codeBtn: TextView
    private val hint = c.label("Aponte a câmera para o QR que aparece no Briks do computador: Conta → Ligar um celular.", 14f, Brand.DIM).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }

    init {
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(20), c.dp(22), c.dp(20), c.dp(20)) }
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(c.icon(app.briks.mobile.R.drawable.ic_back, Brand.INK, 24).apply { setPadding(0, 0, c.dp(12), 0); tap { onClose() } })
        head.addView(c.label("Ligar ao meu computador", 22f, Brand.INK, medium = true))
        col.addView(head); col.addView(c.space(10))
        col.addView(hint); col.addView(c.space(14))
        camBox.addView(textureView, FrameLayout.LayoutParams(-1, -1))
        camBox.addView(Frame(c), FrameLayout.LayoutParams(-1, -1))
        col.addView(camBox, LinearLayout.LayoutParams(-1, c.dp(300)))
        col.addView(c.space(10)); col.addView(statusV, LinearLayout.LayoutParams(-1, -2))
        col.addView(c.sectionTitle("Sem câmera? Use o código de 6 dígitos"))
        col.addView(code, LinearLayout.LayoutParams(-1, -2)); col.addView(c.space(10))
        codeBtn = c.primaryButton("Ligar com o código") { onCode(code.text.toString().trim()) }
        col.addView(codeBtn, LinearLayout.LayoutParams(-1, c.dp(52)))
        col.addView(c.space(8))
        col.addView(c.label("Perdeu o acesso ao computador? Digite as 12 palavras", 13f, Brand.LINK, medium = true).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(12), 0, c.dp(12)); tap { onTwelve() } }, LinearLayout.LayoutParams(-1, -2))
        root.addView(ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(col) })
    }

    fun status(t: String, error: Boolean) { statusV.text = t; statusV.setTextColor(if (error) 0xFFFF9A9A.toInt() else Brand.DIM) }
    fun noCamera(t: String) { camBox.visibility = View.GONE; hint.text = t; status("", false) }
    fun waiting(confirm: String) { status("Aprove no computador. Os números de conferência devem ser iguais lá e aqui: $confirm", false) }

    /** Moldura de mira por cima da imagem. */
    private class Frame(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Brand.LINK; strokeWidth = c.dp(4).toFloat(); strokeCap = Paint.Cap.ROUND }
        override fun onDraw(cv: Canvas) {
            val s = minOf(width, height) * 0.62f; val l = (width - s) / 2; val t = (height - s) / 2; val a = s * 0.18f
            for ((x, y, dx, dy) in listOf(listOf(l, t, 1f, 1f), listOf(l + s, t, -1f, 1f), listOf(l, t + s, 1f, -1f), listOf(l + s, t + s, -1f, -1f))) {
                cv.drawLine(x, y, x + dx * a, y, p); cv.drawLine(x, y, x, y + dy * a, p)
            }
        }
    }
}

/** Decodifica o QR de um quadro de luminância (plano Y). */
object QrDecode {
    private val zx = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }
    @Synchronized fun decode(y: ByteArray, rowStride: Int, w: Int, h: Int): String? {
        val src = PlanarYUVLuminanceSource(y, rowStride, h, 0, 0, w, h, false)
        return try { zx.decodeWithState(BinaryBitmap(HybridBinarizer(src))).text } catch (_: Exception) { null } finally { zx.reset() }
    }
}

/** Câmera traseira (Camera2) + ZXing: manda o texto de qualquer QR lido. */
class QrCamera(private val a: Activity, private val tv: TextureView, private val onText: (String) -> Unit, private val onFail: (String) -> Unit) {
    private var dev: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private val thread = HandlerThread("qr-cam").also { it.start() }
    private val h = Handler(thread.looper)
    @Volatile private var last = 0L

    fun start() { if (tv.isAvailable) open() else tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(s: android.graphics.SurfaceTexture, w: Int, hh: Int) = open()
        override fun onSurfaceTextureSizeChanged(s: android.graphics.SurfaceTexture, w: Int, hh: Int) {}
        override fun onSurfaceTextureDestroyed(s: android.graphics.SurfaceTexture) = true
        override fun onSurfaceTextureUpdated(s: android.graphics.SurfaceTexture) {}
    } }

    @android.annotation.SuppressLint("MissingPermission")
    private fun open() {
        try {
            val mgr = a.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = mgr.cameraIdList.firstOrNull { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: mgr.cameraIdList.firstOrNull() ?: return onFail("Este aparelho não tem câmera. Use o código de 6 dígitos.")
            val map = mgr.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            val prev = map.getOutputSizes(android.graphics.SurfaceTexture::class.java).filter { it.width * 9 == it.height * 16 || it.width * 3 == it.height * 4 }.filter { it.width <= 1280 }.maxByOrNull { it.width } ?: map.getOutputSizes(android.graphics.SurfaceTexture::class.java).first()
            val an = map.getOutputSizes(ImageFormat.YUV_420_888).filter { it.width in 640..1280 && it.width * prev.height == it.height * prev.width }.minByOrNull { it.width } ?: map.getOutputSizes(ImageFormat.YUV_420_888).filter { it.width <= 1280 }.maxByOrNull { it.width }!!
            reader = ImageReader.newInstance(an.width, an.height, ImageFormat.YUV_420_888, 2).also { it.setOnImageAvailableListener({ r -> decode(r) }, h) }
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { dev = d; session(d, prev) }
                override fun onDisconnected(d: CameraDevice) { d.close() }
                override fun onError(d: CameraDevice, e: Int) { d.close(); onFail("Não consegui abrir a câmera. Use o código de 6 dígitos.") }
            }, h)
        } catch (e: Exception) { onFail("Câmera indisponível. Use o código de 6 dígitos.") }
    }

    private fun session(d: CameraDevice, size: android.util.Size) {
        val st = tv.surfaceTexture ?: return
        st.setDefaultBufferSize(size.width, size.height)
        val ps = Surface(st); val rs = reader!!.surface
        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(ps); addTarget(rs); set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) }
        @Suppress("DEPRECATION")
        d.createCaptureSession(listOf(ps, rs), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) { session = s; try { s.setRepeatingRequest(req.build(), null, h) } catch (_: Exception) {} }
            override fun onConfigureFailed(s: CameraCaptureSession) { onFail("Não consegui iniciar a câmera. Use o código de 6 dígitos.") }
        }, h)
        // endireita a imagem na tela (câmera traseira costuma ser girada em 90°)
        a.runOnUiThread { fit(size) }
    }

    private fun fit(size: android.util.Size) {
        val rot = a.windowManager.defaultDisplay.rotation
        val vw = tv.width.toFloat(); val vh = tv.height.toFloat(); if (vw == 0f || vh == 0f) return
        val m = Matrix(); val view = RectF(0f, 0f, vw, vh); val buf = RectF(0f, 0f, size.height.toFloat(), size.width.toFloat()); val cx = view.centerX(); val cy = view.centerY()
        if (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270) {
            buf.offset(cx - buf.centerX(), cy - buf.centerY()); m.setRectToRect(view, buf, Matrix.ScaleToFit.FILL)
            val sc = maxOf(vh / size.height, vw / size.width); m.postScale(sc, sc, cx, cy); m.postRotate(90f * (rot - 2), cx, cy)
        } else {
            // retrato: o TextureView estica a imagem na caixa; corta (center-crop) para não distorcer
            val ca = size.height.toFloat() / size.width; val va = vw / vh
            m.postScale(maxOf(1f, ca / va), maxOf(1f, va / ca), cx, cy)
            if (rot == Surface.ROTATION_180) m.postRotate(180f, cx, cy)
        }
        tv.setTransform(m)
    }

    private fun decode(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            val now = System.currentTimeMillis(); if (now - last < 120) return; last = now
            val p = img.planes[0]; val w = img.width; val hh = img.height; val rs = p.rowStride
            val buf = p.buffer; val data = ByteArray(buf.remaining()); buf.get(data)
            QrDecode.decode(data, rs, w, hh)?.let { onText(it) }
        } finally { img.close() }
    }

    fun stop() { try { session?.close() } catch (_: Exception) {}; try { dev?.close() } catch (_: Exception) {}; try { reader?.close() } catch (_: Exception) {}; thread.quitSafely() }
}
