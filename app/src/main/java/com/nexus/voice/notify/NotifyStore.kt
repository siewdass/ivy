package com.nexus.voice.notify

import android.app.Notification
import android.service.notification.NotificationListenerService

/** Everything the launcher knows about current notifications. Filled by [NotifyService]. */
object NotifyStore {

    data class Item(val app: String, val title: String, val text: String)

    private val items = mutableListOf<Item>()

    @Synchronized
    fun replace(list: List<Item>) {
        items.clear()
        items.addAll(list)
    }

    @Synchronized
    fun snapshot(): List<Item> = items.toList()

    /** One spoken line, for the voice action. */
    fun summary(): String {
        val all = snapshot()
        if (all.isEmpty()) return "no tienes notificaciones"
        val head = all.take(5).joinToString("; ") { "${it.app}: ${it.title}" }
        return "tienes ${all.size} notificaciones. $head"
    }
}

/** Keeps [NotifyStore] in sync with the active notifications. Needs the user to grant access. */
class NotifyService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        refresh()
    }

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) {
        refresh()
    }

    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification) {
        refresh()
    }

    private fun refresh() {
        val list = try {
            activeNotifications.orEmpty().map { sbn ->
                val extras = sbn.notification.extras
                NotifyStore.Item(
                    app = label(sbn.packageName),
                    title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                    text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
        NotifyStore.replace(list)
    }

    private fun label(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }
}
