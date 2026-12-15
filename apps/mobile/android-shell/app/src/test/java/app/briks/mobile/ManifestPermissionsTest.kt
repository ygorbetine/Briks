package app.briks.mobile

import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Falha se o código usa uma API que exige permissão e o AndroidManifest não a declara (ex.: WakeLock sem WAKE_LOCK derrubou o CallService). */
class ManifestPermissionsTest {
    private val main = listOf("src/main", "app/src/main").map { File(it) }.first { File(it, "AndroidManifest.xml").exists() }
    private val manifest = File(main, "AndroidManifest.xml").readText()
    private val sources = File(main, "java").walkTopDown().filter { it.extension == "kt" }.map { it.readText() }.toList()

    private fun uses(re: String) = sources.any { Regex(re).containsMatchIn(it) }
    private fun declared(p: String) = manifest.contains("android.permission.$p\"")

    @Test fun permissionsForUsedApisAreDeclared() {
        val rules = listOf(
            "newWakeLock\\(" to "WAKE_LOCK", "startForeground\\(|startForegroundService\\(" to "FOREGROUND_SERVICE",
            "getSystemService\\(Context\\.VIBRATOR|Vibrator|VibratorManager" to "VIBRATE", "AudioRecord\\(|AudioSource\\.|setCommunicationDevice|nativeStart" to "RECORD_AUDIO",
            "setCommunicationDevice|startBluetoothSco|isBluetoothScoOn" to "MODIFY_AUDIO_SETTINGS", "TYPE_BLUETOOTH_SCO|TYPE_BLE_HEADSET" to "BLUETOOTH_CONNECT",
            "canDrawOverlays|TYPE_APPLICATION_OVERLAY" to "SYSTEM_ALERT_WINDOW", "ConnectivityManager|NetworkCapabilities" to "ACCESS_NETWORK_STATE",
            "WifiManager" to "ACCESS_WIFI_STATE", "createScreenCaptureIntent|getMediaProjection" to "FOREGROUND_SERVICE_MEDIA_PROJECTION",
            "POST_NOTIFICATIONS|NotificationManager" to "POST_NOTIFICATIONS", "CameraManager|Camera2|ImageCapture|MediaStore\\.ACTION_IMAGE_CAPTURE" to "CAMERA")
        val missing = rules.filter { (re, p) -> uses(re) && !declared(p) }.map { it.second }
        if (missing.isNotEmpty()) fail("APIs em uso sem permissão no AndroidManifest: $missing")
    }

    @Test fun foregroundServiceTypesHavePermissions() {
        for (m in Regex("foregroundServiceType=\"([a-zA-Z|]+)\"").findAll(manifest)) for (t in m.groupValues[1].split("|")) {
            val perm = "FOREGROUND_SERVICE_" + t.replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()
            if (!declared(perm)) fail("serviço do tipo $t sem permissão $perm")
        }
        if (!declared("FOREGROUND_SERVICE")) fail("falta FOREGROUND_SERVICE")
    }
}
