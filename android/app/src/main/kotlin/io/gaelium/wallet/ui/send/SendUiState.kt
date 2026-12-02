package io.gaelium.wallet.ui.send

/**
 * State of the Send screen form and broadcast lifecycle.
 *
 * Extended state:
 * - broadcastState now tracks the async broadcast lifecycle
 * - confirmation: preparation and confirmation of a transaction built
 *   BEFORE the dialog (see SendPlan); Confirm broadcasts exactly that one
 * - broadcastState: Idle / InProgress / Success(txid) / Failed(message)
 */
data class SendUiState(
    val walletLocked: Boolean = true,
    val recipient: String = "",
    val amountText: String = "",
    /** Confirmed coins that can be sent now (mature if mining rewards). */
    val availableSats: Long = 0,
    /** Not confirmed yet. Shown only if non-zero. */
    val pendingSats: Long = 0,
    /** Mining rewards not yet mature. Shown only if non-zero. */
    val maturingSats: Long = 0,
    /** Set when the coin list could not be read consistently (e.g. an overflow). */
    val balanceError: String? = null,
    /** Message shown after Max when coins remain beyond the per-transaction limit. */
    val maxInfo: String? = null,
    val validation: Validation = Validation.Idle,
    val confirmation: Confirmation = Confirmation.None,
    val broadcastState: BroadcastState = BroadcastState.Idle,
) {
    sealed interface Confirmation {
        data object None : Confirmation

        /** The transaction is being built (coins verified, signed). */
        data object Preparing : Confirmation

        /** Built: the dialog shows [plan]'s numbers; Confirm sends [plan]. */
        data class Ready(
            val plan: io.gaelium.wallet.tx.SendPlan,
            val warning: String?,
        ) : Confirmation

        /** Cannot be sent (fee above the limit, build failure): no Confirm. */
        data class Refused(val message: String) : Confirmation
    }

    sealed interface Validation {
        data object Idle : Validation
        data object Ok : Validation
        data class Invalid(val message: String) : Validation
    }

    sealed interface BroadcastState {
        data object Idle : BroadcastState
        data object InProgress : BroadcastState
        data class Success(val txid: String) : BroadcastState
        data class Failed(val message: String) : BroadcastState
    }

    val canContinue: Boolean get() = !walletLocked && validation is Validation.Ok
    val canConfirm: Boolean get() =
        broadcastState is BroadcastState.Idle && canContinue && confirmation is Confirmation.Ready
}
