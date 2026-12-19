package app.monolauncher

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Az értesítések száma alkalmazásonként. Csak a darabszámot tárolja, a tartalmat nem olvassa. */
object NotifState {
    var counts by mutableStateOf<Map<String, Int>>(emptyMap())
}

/**
 * Opcionális: az értesítési pöttyökhöz. A felhasználó a rendszer beállításaiban kapcsolhatja be.
 * Az értesítések szövegét nem olvassa és nem tárolja, csak megszámolja, melyik apptól van értesítés.
 */
class NotifService : NotificationListenerService() {
    override fun onListenerConnected() {
        refresh()
    }

    override fun onListenerDisconnected() {
        NotifState.counts = emptyMap()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refresh()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refresh()
    }

    private fun refresh() {
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return
        NotifState.counts = list
            .filter { !it.isOngoing && (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
            .groupingBy { it.packageName }
            .eachCount()
    }
}

/**
 * Opcionális: a dupla koppintással történő képernyő-zároláshoz.
 * Nem figyel eseményeket és nem olvassa a képernyő tartalmát, egyetlen dolgot tud: zárolni a képernyőt.
 */
class LockService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    companion object {
        @Volatile
        var instance: LockService? = null

        fun lock(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
    }
}
