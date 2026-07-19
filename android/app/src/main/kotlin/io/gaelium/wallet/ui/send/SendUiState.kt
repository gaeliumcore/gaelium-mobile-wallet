package io.gaelium.wallet.ui.send

/**
 * State of the Send screen form and broadcast lifecycle.
 *
 * Extended state:
 * - broadcastState now tracks the async broadcast lifecycle
 * - confirmVisible: shows the confirm dialog
 * - broadcastState: Idle / InProgress / Success(txid) / Failed(message)
 */
data class SendUiState(
    val walletLocked: Boolean = true,
    val recipient: String = "",
    val amountText: String = "",
    val availableSats: Long = 0,
    val estimatedFeeSats: Long = 0,
    val validation: Validation = Validation.Idle,
    val confirmVisible: Boolean = false,
    val broadcastState: BroadcastState = BroadcastState.Idle,
) {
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
    val canConfirm: Boolean get() = broadcastState is BroadcastState.Idle && canContinue
}
