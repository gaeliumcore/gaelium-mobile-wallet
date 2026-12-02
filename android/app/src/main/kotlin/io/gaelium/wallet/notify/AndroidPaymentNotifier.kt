package io.gaelium.wallet.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.gaelium.wallet.R

/**
 * Posts the payment notifications. A tap opens the app through the
 * package's own launch intent (no reference to any screen): with the app
 * closed, the wallet is locked and that is the unlock screen.
 */
class AndroidPaymentNotifier(private val context: Context) : PaymentNotifier {

    override fun notify(payment: ReceivedPayment) {
        if (!canPost(context)) return
        ensureChannel(context)
        val spec = PaymentNotificationContent.of(payment)
        val publicVersion = NotificationCompat.Builder(context, PaymentNotificationContent.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_payment)
            .setContentTitle(spec.publicTitle)
            .setContentText(spec.publicText)
            .build()
        val notification = NotificationCompat.Builder(context, PaymentNotificationContent.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_payment)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setVisibility(spec.visibility)
            .setPublicVersion(publicVersion)
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .apply { openAppIntent(context)?.let { setContentIntent(it) } }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(spec.id, notification)
        } catch (_: SecurityException) {
            // Permission withdrawn in the meantime: nothing is shown.
        }
    }

    companion object {
        /** Android 13+: the runtime permission; always: notifications not blocked for the app. */
        fun canPost(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(PaymentNotificationContent.CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                PaymentNotificationContent.CHANNEL_ID,
                PaymentNotificationContent.CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = PaymentNotificationContent.CHANNEL_DESCRIPTION
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }

        private fun openAppIntent(context: Context): PendingIntent? {
            val launch: Intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
            launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            return PendingIntent.getActivity(
                context,
                0,
                launch,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}
