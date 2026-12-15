package app.briks.mobile.call

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.briks.mobile.MainActivity
import app.briks.mobile.R
import app.briks.mobile.overlay.OverlayHub

/**
 * Serviço em primeiro plano da chamada de voz: mantém o processo (e o microfone) vivos com a tela apagada ou o app em segundo plano.
 * Sobe ao entrar numa sala e para ao sair. A notificação mostra a sala e tem os botões "Mudo" e "Sair".
 */
class CallService : Service() {
    companion object {
        @Volatile var running = false
        private const val CH = "briks_call"; private const val ID = 4108
        private const val A_MUTE = "app.briks.mobile.call.MUTE"; private const val A_LEAVE = "app.briks.mobile.call.LEAVE"
        @Volatile var room = ""

        fun start(ctx: Context, roomName: String) {
            room = roomName
            try { ctx.startForegroundService(Intent(ctx, CallService::class.java)) } catch (_: Exception) {}
        }
        fun stop(ctx: Context) { running = false; ctx.stopService(Intent(ctx, CallService::class.java)) }
        /** Atualiza o texto/estado do mudo na notificação. */
        fun refresh(ctx: Context) { if (running) (ctx.getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(ID, build(ctx)) }

        private fun build(ctx: Context): Notification {
            val host = OverlayHub.host
            val muted = host?.micOn == false
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            fun act(a: String, label: String, req: Int): Notification.Action {
                val pi = PendingIntent.getService(ctx, req, Intent(ctx, CallService::class.java).setAction(a), flags)
                return Notification.Action.Builder(null, label, pi).build()
            }
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else @Suppress("DEPRECATION") Notification.Builder(ctx)
            return b.setSmallIcon(R.drawable.ic_headset).setContentTitle("Briks · em chamada")
                .setContentText(if (room.isEmpty()) "Toque para voltar" else (if (muted) "Mudo · " else "") + "Sala $room · toque para voltar")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_CALL)
                .addAction(act(A_MUTE, if (muted) "Ligar microfone" else "Mudo", 1)).addAction(act(A_LEAVE, "Sair", 2)).build()
        }
    }

    private var wake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Chamada de voz", NotificationManager.IMPORTANCE_LOW))
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(ID, build(this))
        } catch (_: Exception) { stopSelf(); return }
        running = true
        // CPU acordada: sem isto o áudio da sala trava depois de alguns minutos com a tela apagada
        wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "briks:call").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
    }

    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        val host = OverlayHub.host
        when (i?.action) {
            A_MUTE -> { host?.let { h -> h.activity.runOnUiThread { h.setMic(!h.micOn); refresh(this) } } }
            A_LEAVE -> { host?.let { h -> h.activity.runOnUiThread { h.leaveRoom() } }; stopSelf() }
            else -> refresh(this)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { running = false; try { wake?.release() } catch (_: Exception) {}; super.onDestroy() }
}
