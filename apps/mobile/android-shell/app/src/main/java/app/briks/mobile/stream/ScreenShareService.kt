package app.briks.mobile.stream

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import app.briks.mobile.Core
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Compartilhar a tela do celular: MediaProjection -> VirtualDisplay -> codificador H.264 (hardware) -> `Core.nativePushVideo`
 * (o core empacota em RTP e envia por P2P ou SFU). Serviço em primeiro plano do tipo `mediaProjection` (Android 10-15).
 * A permissão da captura é pedida antes, em [ShareRequestActivity] (no Android 14+ o consentimento tem de existir antes do serviço).
 */
class ScreenShareService : Service() {
    companion object {
        private const val TAG = "briks-share"
        private const val CH = "briks-share"
        private const val EXTRA_CODE = "code"; private const val EXTRA_DATA = "data"
        private const val EXTRA_Q = "quality"; private const val EXTRA_AUDIO = "audio"
        @Volatile var running = false

        fun start(ctx: Context, resultCode: Int, data: Intent, quality: String, audio: Boolean) {
            val i = Intent(ctx, ScreenShareService::class.java).putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data).putExtra(EXTRA_Q, quality).putExtra(EXTRA_AUDIO, audio)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ScreenShareService::class.java)) }

        /** Quadro alvo: orçamento de pixels do nível pedido (720p ou 480p), proporção da tela, múltiplos de 16. */
        fun target(wPx: Int, hPx: Int, quality: String): Triple<Int, Int, Int> {
            val low = StreamHub.lowEnd
            val q = when (quality) { "480" -> 480; "720" -> if (low) 480 else 720; else -> if (low) 480 else 720 }
            val budget = if (q == 480) 854.0 * 480 else 1280.0 * 720
            val s = min(1.0, sqrt(budget / (wPx.toDouble() * hPx)))
            fun al(v: Double) = max(16, ((v / 16.0).roundToInt()) * 16)
            val kbps = if (q == 480) 900 else 2500
            return Triple(al(wPx * s), al(hPx * s), kbps)
        }
    }

    private var proj: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var enc: MediaCodec? = null
    private var input: Surface? = null
    private var th: Thread? = null
    private var audioRec: AudioRecord? = null
    private var audioTh: Thread? = null
    @Volatile private var alive = false
    private var w = 0; private var h = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i == null || alive) return START_NOT_STICKY
        notifyForeground()   // ANTES de getMediaProjection (obrigatório no Android 14+)
        val code = i.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION") val data: Intent? = i.getParcelableExtra(EXTRA_DATA)
        if (data == null || code != Activity.RESULT_OK) { fail("A captura de tela não foi permitida."); return START_NOT_STICKY }
        try { begin(code, data, i.getStringExtra(EXTRA_Q) ?: "auto", i.getBooleanExtra(EXTRA_AUDIO, false)) }
        catch (e: Exception) { Log.e(TAG, "falha ao iniciar a captura", e); fail("Não foi possível iniciar a transmissão: ${e.message}") }
        return START_NOT_STICKY
    }

    private fun notifyForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Transmissão de tela", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val stopI = PendingIntent.getBroadcast(this, 1, Intent(this, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(app.briks.mobile.R.drawable.ic_headset).setContentTitle("Briks está transmitindo sua tela").setContentText("Toque para abrir o Briks")
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null, "Parar", stopI).build()).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(7, n)
    }

    private fun begin(code: Int, data: Intent, quality: String, wantAudio: Boolean) {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("sem MediaProjection")
        proj = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { Log.i(TAG, "projeção encerrada pelo sistema"); stopSelf() } }, null)
        val dm = DisplayMetrics(); @Suppress("DEPRECATION") (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        val (tw, tht, kbps) = target(dm.widthPixels, dm.heightPixels, quality)
        w = tw; h = tht
        val fps = if (StreamHub.lowEnd) 15 else 30
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000); setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)   // o core anuncia 42e01f (Constrained Baseline)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 250_000)   // tela parada: repete o quadro (o receptor nunca fica sem imagem)
            if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        val e = try { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { it.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } }
        catch (ex: Exception) { f.removeKey(MediaFormat.KEY_PROFILE); MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { it.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) } }
        enc = e; input = e.createInputSurface(); e.start()
        vd = p.createVirtualDisplay("briks-share", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, null)
        alive = true; running = true
        val audioOk = wantAudio && Build.VERSION.SDK_INT >= 29 && startAudio(p); StreamHub.sharingAudio = audioOk
        // o core publica; P2P ou SFU é decidido por ele conforme o modo da sala
        Core.send("share.start", JSONObject().put("kind", "external").put("height", h).put("fps", fps).put("kbps", kbps).put("label", "Tela do celular")
            .put("codec", "h264").put("adaptive", false).put("audio", if (audioOk) "external" else "none"))
        th = Thread({ pump(e, fps) }, "briks-share-enc").also { it.start() }
    }

    private fun pump(e: MediaCodec, fps: Int) {
        val info = MediaCodec.BufferInfo(); var cfg: ByteArray? = null; var lastPoll = 0L
        while (alive) {
            try {
                if (System.currentTimeMillis() - lastPoll > 100) { lastPoll = System.currentTimeMillis()
                    if (Core.nativePollIdr()) e.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
                val i = e.dequeueOutputBuffer(info, 30_000)
                if (i < 0) continue
                val b = e.getOutputBuffer(i)
                if (b != null && info.size > 0) {
                    b.position(info.offset); b.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size); b.get(bytes)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) cfg = bytes
                    else {
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        val out = if (key && cfg != null && !startsWithSps(bytes)) cfg + bytes else bytes   // quadro-chave leva SPS/PPS (Annex-B)
                        Core.nativePushVideo(out, w, h)
                    }
                }
                e.releaseOutputBuffer(i, false)
            } catch (ex: Exception) { if (alive) { Log.e(TAG, "codificador", ex); fail("O codificador de vídeo falhou."); }; break }
        }
    }
    private fun startsWithSps(b: ByteArray): Boolean { var o = 0; if (b.size > 4 && b[0].toInt() == 0 && b[1].toInt() == 0 && b[2].toInt() == 1) o = 3 else if (b.size > 5 && b[2].toInt() == 0 && b[3].toInt() == 1) o = 4 else return false; return (b[o].toInt() and 0x1f) == 7 }

    /** Áudio do sistema (Android 10+): só o que os apps permitem capturar (mídia/jogos). */
    private fun startAudio(p: MediaProjection): Boolean {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        return try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(p).addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
            val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
            val rec = AudioRecord.Builder().setAudioFormat(fmt).setAudioPlaybackCaptureConfig(cfg).setBufferSizeInBytes(48000 * 4 / 5).build()
            rec.startRecording(); audioRec = rec
            audioTh = Thread({ val buf = ShortArray(960 * 2); while (alive) { val n = rec.read(buf, 0, buf.size); if (n > 0) Core.nativePushAudio(buf, n) else if (n < 0) break } }, "briks-share-audio").also { it.start() }
            true
        } catch (ex: Exception) { Log.w(TAG, "áudio do sistema indisponível", ex); false }
    }

    private fun fail(msg: String) {
        Log.w(TAG, msg)
        StreamHub.report(msg)
        stopSelf()
    }

    override fun onDestroy() {
        val was = alive || running
        alive = false; running = false
        try { audioRec?.stop() } catch (_: Exception) {}; try { audioRec?.release() } catch (_: Exception) {}
        try { vd?.release() } catch (_: Exception) {}
        try { enc?.stop() } catch (_: Exception) {}; try { enc?.release() } catch (_: Exception) {}
        try { input?.release() } catch (_: Exception) {}
        try { proj?.stop() } catch (_: Exception) {}
        proj = null; vd = null; enc = null; input = null
        if (was) Core.send("share.stop")
        super.onDestroy()
    }
}

class StopReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { ScreenShareService.stop(c) }
}
