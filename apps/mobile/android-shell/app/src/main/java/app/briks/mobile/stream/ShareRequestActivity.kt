package app.briks.mobile.stream

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/**
 * Atividade transparente que pede o consentimento da captura de tela (o diálogo do sistema) e então inicia o serviço em primeiro plano.
 * No Android 14+ o resultado só vale se o serviço `mediaProjection` for iniciado logo depois, na mesma sessão de consentimento.
 */
class ShareRequestActivity : Activity() {
    private var quality = "auto"; private var audio = false
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        quality = intent.getStringExtra("quality") ?: "auto"; audio = intent.getBooleanExtra("audio", false)
        if (b == null) {
            if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 11)   // sem ela o serviço roda, só não mostra a notificação
            @Suppress("DEPRECATION") startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 10)
        }
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 10) {
            if (res == RESULT_OK && data != null) ScreenShareService.start(applicationContext, res, data, quality, audio)
            else StreamHub.report("Transmissão cancelada: a captura de tela não foi permitida.")
            finish()
        }
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(c, p, r) }

    companion object {
        fun launch(ctx: android.content.Context, quality: String, audio: Boolean) {
            ctx.startActivity(Intent(ctx, ShareRequestActivity::class.java).putExtra("quality", quality).putExtra("audio", audio).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
