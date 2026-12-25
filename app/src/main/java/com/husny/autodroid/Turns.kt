package com.husny.autodroid

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

// Android Auto shows no turns while another navigation app, such as this one, is in front. They are in the notification that Google Maps and
// Waze have up during a route, for which the user has to allow this app to read notifications.

internal data class Turn(val far: String, val what: String, val arrow: Icon? = null, val app: String = "")

/** What the notification says: how far, and what to do there. */
internal fun turn(app: String, category: String?, title: CharSequence?, text: CharSequence?): Turn? {
    if (app !in Turns.APPS || category != Notification.CATEGORY_NAVIGATION) return null
    val head = title?.trim().toString().takeIf { title != null }.orEmpty()
    val body = text?.trim().toString().takeIf { text != null }.orEmpty()
    return when {
        head.isEmpty() && body.isEmpty() -> null
        head.isEmpty() || head.length <= 12 && (head[0].isDigit() || head[0] in "¼½¾") -> Turn(head, body)
        else -> Turn("", if (body.isEmpty()) head else "$head, $body") // before the first turn Maps has an instruction where the distance goes
    }
}

/** The turns that are up now. Main thread only. */
internal object Turns {
    val APPS = setOf("com.google.android.apps.maps", "com.waze")
    private val up = LinkedHashMap<String, Turn>()
    var changed: (() -> Unit)? = null

    /** The one that came last, if two apps have a route. */
    val now get() = up.values.lastOrNull()

    fun set(key: String, turn: Turn?) {
        val before = up.remove(key)
        if (turn != null) up[key] = turn else before ?: return
        changed?.invoke()
    }

    fun clear() {
        up.clear()
        changed?.invoke()
    }

    fun allowed(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(ctx, NavListener::class.java))
}

/** Android runs this while the user allows the app to read notifications. */
class NavListener : NotificationListenerService() {
    override fun onListenerConnected() { runCatching { activeNotifications.forEach(::onNotificationPosted) } }
    override fun onListenerDisconnected() = Turns.clear()
    override fun onNotificationRemoved(n: StatusBarNotification) = Turns.set(n.key, null)

    override fun onNotificationPosted(n: StatusBarNotification) = n.notification.run {
        Turns.set(n.key, turn(n.packageName, category, extras.getCharSequence(Notification.EXTRA_TITLE), extras.getCharSequence(Notification.EXTRA_TEXT))?.copy(arrow = getLargeIcon(), app = n.packageName))
    }
}

/** The kinds of turn there are icons for. Waze sends no arrow: its words tell. */
internal enum class Way(val icon: Int) {
    ARRIVE(R.drawable.ic_flag), ROUNDABOUT(R.drawable.ic_roundabout_right), BACK(R.drawable.ic_u_turn_left),
    KEEP_LEFT(R.drawable.ic_turn_slight_left), KEEP_RIGHT(R.drawable.ic_turn_slight_right), LEFT(R.drawable.ic_turn_left), RIGHT(R.drawable.ic_turn_right),
    STRAIGHT(R.drawable.ic_straight);

    companion object {
        // Maps and Waze speak the phone's language. A star stands for any ending; else it has to be the whole word, or the name of a street would do.
        private val ARRIVED = say("chegou, chegada ao destino, arriv*, llegado, llegada, arrivat*, arrivé*, прибыли, прибытие, وصلت")
        private val CIRCLE = say("rotatória, rotatoria, rotunda, roundabout, traffic circle, rotonda, glorieta, rond-point, кругов*, по кругу, кольц*, دوار, الدوار")
        private val TURN_BACK = say("faça o retorno, faca o retorno, retorne, meia-volta, meia volta, u-turn, uturn, u turn, cambio de sentido, vuelta en u, demi-tour, inversione, inverti*, развернит*, разворот*, للخلف, استدر")
        private val KEEP = say("mantenha*, saída, saida, saia, keep, exit, ramp*, mantén*, manten*, salida, restez, serrez, sortie, tieni*, uscita, держит*, съезд*, ابق, الزم, مخرج, المخرج")
        private val TO_LEFT = say("esquerda, left, izquierda, gauche, sinistra, налево, левее, влево, слева, левой, يسار*, اليسار, لليسار")
        private val TO_RIGHT = say("direita, right, derecha, droite, destra, направо, правее, вправо, справа, правой, يمين*, اليمين, لليمين")

        private fun say(words: String) = Regex(words.split(", ").joinToString("|", "(?<![\\p{L}\\p{N}])(?:", ")") {
            Regex.escape(it.removeSuffix("*")) + if (it.endsWith("*")) "" else "(?![\\p{L}\\p{N}])"
        })

        fun of(words: String): Way {
            val text = words.lowercase()
            if (ARRIVED in text) return ARRIVE
            if (CIRCLE in text) return ROUNDABOUT
            if (TURN_BACK in text) return BACK
            // "Left, then right": the first is the one that comes.
            val left = TO_LEFT.find(text)?.range?.first
            val right = TO_RIGHT.find(text)?.range?.first
            val keep = KEEP in text
            return when {
                left == null && right == null -> STRAIGHT
                right == null || left != null && left < right -> if (keep) KEEP_LEFT else LEFT
                else -> if (keep) KEEP_RIGHT else RIGHT
            }
        }

        private operator fun Regex.contains(text: String) = containsMatchIn(text)
    }
}
