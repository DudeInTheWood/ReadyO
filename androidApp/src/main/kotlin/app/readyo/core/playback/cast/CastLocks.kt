package app.readyo.core.playback.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager

/** Keeps the phone and its Wi-Fi awake while a Cast device streams a file from it. */
internal class CastLocks(context: Context) {
    private val wake =
        context
            .getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadyO:cast")
            .apply { setReferenceCounted(false) }

    @Suppress("DEPRECATION") // The replacement mode only applies while the screen is on.
    private val wifi =
        context.applicationContext
            .getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ReadyO:cast")
            .apply { setReferenceCounted(false) }

    @android.annotation.SuppressLint("WakelockTimeout")
    fun setHeld(held: Boolean) {
        if (held == wake.isHeld) return
        if (held) {
            wake.acquire()
            wifi.acquire()
        } else {
            wake.release()
            wifi.release()
        }
    }
}
