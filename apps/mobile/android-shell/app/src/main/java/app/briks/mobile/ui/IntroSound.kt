package app.briks.mobile.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import app.briks.mobile.R

/**
 * Som de abertura (o mesmo "abertura.wav" do Briks desktop), tocado uma vez ao abrir o app.
 * Respeita o modo silencioso/vibrar e o volume de mídia zerado; pode ser desligado em Ajustes > Personalização.
 * Prepara em segundo plano (prepareAsync): não atrasa a primeira tela.
 */
object IntroSound {
    private const val PREFS = "briks_ui"; private const val KEY = "intro_sound"
    private var player: MediaPlayer? = null

    fun enabled(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    fun setEnabled(c: Context, on: Boolean) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply(); if (!on) stop() }

    fun play(c: Context) {
        if (!enabled(c) || player != null) return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL || am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return
        try {
            val fd = c.resources.openRawResourceFd(R.raw.abertura) ?: return
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length); fd.close()
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ -> stop(); true }
            player = mp
            mp.prepareAsync()
        } catch (_: Exception) { stop() }
    }

    fun stop() { try { player?.release() } catch (_: Exception) {}; player = null }
}
