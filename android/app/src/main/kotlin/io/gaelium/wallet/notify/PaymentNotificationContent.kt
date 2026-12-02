package io.gaelium.wallet.notify

import androidx.core.app.NotificationCompat
import io.gaelium.wallet.util.GaelFormatter

/**
 * What a payment notification shows. The full version (amount, account)
 * is VISIBILITY_PRIVATE; on a locked screen Android shows only the public
 * version, which says nothing but that a payment arrived.
 */
data class PaymentNotificationSpec(
    val id: Int,
    val title: String,
    val text: String,
    val visibility: Int,
    val publicTitle: String,
    val publicText: String,
)

object PaymentNotificationContent {
    const val CHANNEL_ID = "payments_received"
    const val CHANNEL_NAME = "Payments received"
    const val CHANNEL_DESCRIPTION = "A notification when a payment arrives on one of your accounts"

    const val TITLE = "Payment received"
    const val PUBLIC_TITLE = "Gaelium Wallet"
    const val PUBLIC_TEXT = "Payment received"

    fun of(payment: ReceivedPayment): PaymentNotificationSpec = PaymentNotificationSpec(
        id = (payment.txid + payment.address).hashCode(),
        title = TITLE,
        text = text(payment),
        visibility = NotificationCompat.VISIBILITY_PRIVATE,
        publicTitle = PUBLIC_TITLE,
        publicText = PUBLIC_TEXT,
    )

    /** "Received 250 GAEL on Mining (pending)". */
    fun text(payment: ReceivedPayment): String {
        val suffix = when {
            payment.miningReward -> " (mining reward)"
            payment.pending -> " (pending)"
            else -> ""
        }
        return "Received ${exactGael(payment.amountSats)} GAEL on ${payment.accountName}$suffix"
    }

    /** Every satoshi, without trailing zeros: 25000000001 -> "250.00000001", 25000000000 -> "250". */
    fun exactGael(sats: Long): String = GaelFormatter.formatGaelFull(sats).trimEnd('0').trimEnd('.')
}
