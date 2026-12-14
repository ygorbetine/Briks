package app.briks.mobile.stream

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import app.briks.mobile.Core
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Reprodutor da transmissão que se assiste. É do PROCESSO, não de uma Activity: a Surface entra e sai por [attach]/[detach]
 * (MediaCodec.setOutputSurface), então a tela cheia ([WatchActivity]) e a futura janela flutuante usam o mesmo decodificador.
 *
 * Caminho normal: o core entrega a unidade de acesso crua (`Core.onVideoAu`) -> MediaCodec por hardware -> Surface.
 * Reserva: se o MediaCodec não decodifica o codec/perfil, o gancho é desligado e o core decodifica por software e grava o arquivo
 * mapeado (`video/remote-<id>.bin`, mesmo formato do desktop); aqui ele é lido e desenhado na Surface.
 */
object StreamPlayer {
    private const val TAG = "briks-player"
    private val lock = Any()
    private var surface: Surface? = null
    private val dummyTex = SurfaceTexture(0).also { it.setDefaultBufferSize(16, 16) }
    private val dummy = Surface(dummyTex)

    private var codec: MediaCodec? = null
    private var mime = ""
    private var drain: Thread? = null
    private var needKey = true
    @Volatile var software = false; private set
    @Volatile var activeKey = ""   // peer cuja transmissão está tocando ("peer" ou "peer#2")
    @Volatile var videoW = 0; private set
    @Volatile var videoH = 0; private set
    @Volatile var frames = 0L; private set
    @Volatile var onSize: (Int, Int) -> Unit = { _, _ -> }
    @Volatile var onFailed: (String) -> Unit = {}
    @Volatile var binPath = ""

    fun attach(s: Surface) { synchronized(lock) { surface = s; try { codec?.setOutputSurface(s) } catch (e: Exception) { Log.w(TAG, "setOutputSurface", e) } }
        if (software) startBinReader() }
    fun detach(s: Surface? = null) { synchronized(lock) { if (s != null && s !== surface) return; surface = null; try { codec?.setOutputSurface(dummy) } catch (_: Exception) {} }
        stopBinReader() }

    /** Começa a tocar (o core já recebeu `share.watch on`). */
    fun begin(key: String) { synchronized(lock) { activeKey = key; needKey = true; frames = 0; videoW = 0; videoH = 0 }
        if (!software) Core.nativeSetVideoTap(true) }
    fun end() { synchronized(lock) { activeKey = ""; releaseCodec() }; stopBinReader() }

    /** Chamado pela thread de decodificação do core para CADA unidade de acesso. Vazia = recomeço (flush). */
    fun onAu(peer: String, codecId: Int, au: ByteArray) {
        if (activeKey.isEmpty() || software) return
        if (au.isEmpty()) { synchronized(lock) { needKey = true; try { codec?.flush() } catch (_: Exception) { releaseCodec() } }; return }
        val m = when (codecId) { 1 -> MediaFormat.MIMETYPE_VIDEO_VP8; 2 -> MediaFormat.MIMETYPE_VIDEO_VP9; else -> MediaFormat.MIMETYPE_VIDEO_AVC }
        val c: MediaCodec
        synchronized(lock) {
            if (codec == null || mime != m) { if (!open(m)) return }
            c = codec ?: return
        }
        try {
            val i = c.dequeueInputBuffer(15_000)
            if (i < 0) return   // decodificador atrasado: descarta (o core cuida do quadro-chave)
            val b = c.getInputBuffer(i) ?: return
            if (au.size > b.capacity()) { c.queueInputBuffer(i, 0, 0, 0, 0); return }
            b.clear(); b.put(au)
            c.queueInputBuffer(i, 0, au.size, System.nanoTime() / 1000, 0)
        } catch (e: Exception) { Log.e(TAG, "decodificação falhou", e); fallbackToSoftware("MediaCodec: ${e.message}") }
    }

    private fun open(m: String): Boolean {
        releaseCodec()
        try {
            val f = MediaFormat.createVideoFormat(m, 1280, 720)
            f.setInteger(MediaFormat.KEY_MAX_WIDTH, 1920); f.setInteger(MediaFormat.KEY_MAX_HEIGHT, 1920)
            f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(f)
            if (name == null) { fallbackToSoftware("sem decodificador de $m"); return false }
            val c = MediaCodec.createByCodecName(name)
            c.configure(f, surface ?: dummy, null, 0); c.start()
            codec = c; mime = m
            Log.i(TAG, "decodificador $name ($m)")
            drain = Thread({ drainLoop(c) }, "briks-player-out").also { it.start() }
            return true
        } catch (e: Exception) { Log.e(TAG, "abrir decodificador", e); fallbackToSoftware("MediaCodec: ${e.message}"); return false }
    }

    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (codec === c) {
            try {
                val i = c.dequeueOutputBuffer(info, 20_000)
                when {
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { val f = c.outputFormat
                        val w = f.getInteger(MediaFormat.KEY_WIDTH); val h = f.getInteger(MediaFormat.KEY_HEIGHT)
                        val cw = if (f.containsKey("crop-right")) f.getInteger("crop-right") - f.getInteger("crop-left") + 1 else w
                        val ch = if (f.containsKey("crop-bottom")) f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1 else h
                        videoW = cw; videoH = ch; onSize(cw, ch) }
                    i >= 0 -> { frames++; c.releaseOutputBuffer(i, surface != null) }
                }
            } catch (e: Exception) { if (codec === c) Log.w(TAG, "saída", e); break }
        }
    }

    private fun releaseCodec() { val c = codec; codec = null
        try { c?.stop() } catch (_: Exception) {}; try { c?.release() } catch (_: Exception) {}
        drain?.let { try { it.join(300) } catch (_: Exception) {} }; drain = null }

    private fun fallbackToSoftware(why: String) {
        if (software) return
        Log.w(TAG, "decodificação por software: $why")
        synchronized(lock) { software = true; releaseCodec() }
        Core.nativeSetVideoTap(false)
        onFailed(why)   // quem assiste manda "share.watch" de novo para o core recomeçar já em software
    }
    /** Volta ao hardware na próxima transmissão. */
    fun resetFallback() { software = false }

    // ---------------------------------------------------------------- reserva: arquivo mapeado -> Surface
    @Volatile private var binRun = false
    private var binThread: Thread? = null
    private fun startBinReader() {
        if (binRun || binPath.isEmpty()) return
        binRun = true
        binThread = Thread({
            var last = 0L; var bmp: Bitmap? = null
            try {
                while (binRun) {
                    val f = File(binPath)
                    if (!f.exists()) { Thread.sleep(100); continue }
                    RandomAccessFile(f, "r").use { raf ->
                        val map = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, minOf(raf.length(), 64L + 3840L * 2160 * 4)).order(ByteOrder.LITTLE_ENDIAN)
                        while (binRun) {
                            val n = map.getLong(16); val seq = map.getInt(4)
                            val w = map.getInt(8); val h = map.getInt(12)
                            if (n == last || seq and 1 == 1 || w <= 0 || h <= 0 || 64 + w * h * 4 > map.capacity()) { Thread.sleep(8); continue }
                            if (bmp == null || bmp!!.width != w || bmp!!.height != h) { bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); videoW = w; videoH = h; onSize(w, h) }
                            val bytes = ByteArray(w * h * 4); map.position(64); map.get(bytes)
                            if (map.getInt(4) != seq) continue
                            bmp!!.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(bytes)); last = n; frames++
                            val s = synchronized(lock) { surface } ?: continue
                            try { val cv = s.lockCanvas(null); cv.drawBitmap(bmp!!, null, Rect(0, 0, cv.width, cv.height), null); s.unlockCanvasAndPost(cv) } catch (_: Exception) {}
                        }
                    }
                }
            } catch (e: Exception) { Log.w(TAG, "leitor do arquivo", e) }
        }, "briks-player-bin").also { it.start() }
    }
    private fun stopBinReader() { binRun = false; binThread = null }
}
