package com.nexus.voice.notify

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.service.notification.NotificationListenerService

/** Everything the launcher knows about current notifications. Filled by [NotifyService]. */
object NotifyStore {

    data class Item(val app: String, val title: String, val text: String)

    private val items = mutableListOf<Item>()

    /** Acción "Responder" de una notificación viva: manda sin permiso de SMS. */
    class Reply(
        val app: String,
        val who: String,
        val at: Long,
        val intent: PendingIntent,
        val inputs: List<RemoteInput>,
    )

    private val replies = mutableListOf<Reply>()

    @Synchronized
    fun replaceReplies(list: List<Reply>) {
        replies.clear()
        replies.addAll(list)
    }

    /** Busca la respuesta más reciente de esa persona o app. */
    @Synchronized
    fun findReply(name: String): Reply? {
        val wanted = com.nexus.voice.local.LocalParser.normalize(name)
        if (wanted.isEmpty()) return null
        return replies.lastOrNull { r ->
            val who = com.nexus.voice.local.LocalParser.normalize(r.who)
            who.contains(wanted) || wanted.contains(who)
        }
    }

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
        val list = mutableListOf<NotifyStore.Item>()
        val replyList = mutableListOf<NotifyStore.Reply>()
        try {
            activeNotifications.orEmpty().forEach { sbn ->
                val extras = sbn.notification.extras
                val app = label(sbn.packageName)
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                list.add(NotifyStore.Item(app, title, text))
                replyOf(sbn, app, title)?.let { replyList.add(it) }
            }
        } catch (e: Exception) {
            // sin acceso o notificaciones raras: se queda lo anterior
        }
        NotifyStore.replace(list)
        NotifyStore.replaceReplies(replyList)
    }

    private fun replyOf(
        sbn: android.service.notification.StatusBarNotification,
        app: String,
        title: String,
    ): NotifyStore.Reply? {
        val actions = sbn.notification.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val free = inputs.firstOrNull { it.resultKey.contains("reply", true) } ?: inputs.firstOrNull()
            if (free == null || action.actionIntent == null) continue
            return NotifyStore.Reply(
                app = app,
                who = title,
                at = System.currentTimeMillis(),
                intent = action.actionIntent,
                inputs = inputs.toList(),
            )
        }
        return null
    }

    private fun label(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }
}
