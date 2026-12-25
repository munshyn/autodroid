package com.husny.autodroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock

/**
 * Whether Android Auto will show the app in the car: only what it takes for an app of the Play Store. KingInstaller has that written down for
 * an app that isn't; a computer (adb) or a plain update undo it. Then the app says so, in itself and as the car connects.
 */
internal object Install {
    private const val STORE = "com.android.vending"
    private const val ADB = "com.android.shell"
    private const val KING = "com.example.kinginstaller"

    /** [from] is on record as the installer, [by] asked for the install. */
    class Origin(val from: String?, val by: String?, val at: Long)

    // A new install starts the app anew, so once is enough.
    private var known: Origin? = null

    fun origin(ctx: Context): Origin = known ?: ctx.packageManager.run {
        val at = getPackageInfo(ctx.packageName, 0).lastUpdateTime
        runCatching {
            if (Build.VERSION.SDK_INT < 30) @Suppress("DEPRECATION") Origin(getInstallerPackageName(ctx.packageName), null, at)
            else getInstallSourceInfo(ctx.packageName).run { Origin(installingPackageName, initiatingPackageName, at) }
        }.getOrDefault(Origin(null, null, at)).also { known = it }
    }

    /** [ignored]: the time of the install that the user wants to hear no more of. */
    fun wrong(o: Origin, ignored: Long) = o.at != ignored && (o.from != STORE || o.by == ADB)
    fun wrong(ctx: Context) = wrong(origin(ctx), Settings.store(ctx).getLong(IGNORED, 0))
    fun ignore(ctx: Context) = Settings.store(ctx).edit().putLong(IGNORED, origin(ctx).at).apply()

    /** What went wrong, and what to do. */
    fun texts(by: String?, hasKing: Boolean, maker: String?) = when {
        by == ADB -> R.string.from_computer to R.string.from_computer_how
        !hasKing -> R.string.wrong_install to R.string.wrong_install_how
        // Redmi and POCO are Xiaomi's too. Their Android has switches of its own that Shizuku needs.
        maker.equals("xiaomi", ignoreCase = true) -> R.string.king_failed to R.string.king_failed_xiaomi
        else -> R.string.king_failed to R.string.king_failed_how
    }
    fun texts(ctx: Context) = texts(origin(ctx).by, hasKing(ctx), Build.MANUFACTURER)

    fun hasKing(ctx: Context) = ctx.packageManager.getLaunchIntentForPackage(KING) != null
    /** Opens KingInstaller, or the page to get it from. */
    fun king(ctx: Context): Intent = ctx.packageManager.getLaunchIntentForPackage(KING) ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/fcaronte/KingInstaller/releases"))

    private var warned: Long? = null

    /** The car connects: a notification, if the app won't show there. Android Auto connects in several ways at once, so not again for 10 minutes. */
    fun warn(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (warned.let { it != null && now - it < 600_000 } || !wrong(ctx)) return
        warned = now
        val (title, text) = texts(ctx)
        ctx.notice(1, "install", R.string.channel_install, NotificationManager.IMPORTANCE_HIGH, R.drawable.ic_flag, ctx.getString(title), ctx.getString(text)) {
            setContentIntent(ctx.opens(LoginActivity::class.java))
        }
    }

    private const val IGNORED = "installIgnoredAt"
}

/** A notification that a tap takes away. Without the permission for it nothing happens. */
internal fun Context.notice(id: Int, channel: String, name: Int, importance: Int, icon: Int, title: String, text: String, more: Notification.Builder.() -> Unit) =
    getSystemService(NotificationManager::class.java).run {
        createNotificationChannel(NotificationChannel(channel, getString(name), importance))
        notify(id, Notification.Builder(this@notice, channel).setSmallIcon(icon).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).apply(more).build())
    }
