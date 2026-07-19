package io.gaelium.wallet.ui.send

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.electrum.ElectrumClient
import io.gaelium.wallet.network.GaeliumMainNetParams
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.tx.SpendableUtxo
import io.gaelium.wallet.tx.TransactionBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.bitcoinj.core.Address
import java.math.BigDecimal

class SendViewModel(
    private val walletStateHolder: WalletStateHolder,
    private val electrumClient: ElectrumClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SendUiState())
    val uiState: StateFlow<SendUiState> = _uiState.asStateFlow()

    private val params = GaeliumMainNetParams.instance

    private var balanceJob: Job? = null

    init {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                balanceJob?.cancel()
                when (walletState) {
                    is WalletState.Locked -> {
                        _uiState.update {
                            SendUiState(walletLocked = true)
                        }
                    }
                    is WalletState.Unlocked -> {
                        _uiState.update { it.copy(walletLocked = false) }
                        balanceJob = viewModelScope.launch {
                            loadBalance(walletState.wallet.defaultReceiveAddress)
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadBalance(address: String) {
        try {
            val balance = electrumClient.getBalanceForAddress(
                address = address,
                params = params,
            )
            _uiState.update {
                it.copy(
                    availableSats = balance.confirmed,
                    estimatedFeeSats = TransactionBuilder.estimateSize(1, 2).toLong(),
                )
            }
            revalidate()
        } catch (_: Exception) {
            // Silently keep availableSats = 0. Screen shows "insufficient funds".
        }
    }

    fun onRecipientChange(newValue: String) {
        _uiState.update { it.copy(recipient = newValue.trim()) }
        revalidate()
    }

    fun onAmountChange(newValue: String) {
        val cleaned = newValue.filter { it.isDigit() || it == '.' }
        _uiState.update { it.copy(amountText = cleaned) }
        revalidate()
    }

    fun onContinueClicked() {
        if (_uiState.value.canContinue) {
            _uiState.update { it.copy(confirmVisible = true) }
        }
    }

    fun onConfirmDismissed() {
        _uiState.update { it.copy(confirmVisible = false) }
    }

    /**
     * The user confirmed the transaction in the dialog. Build, sign and
     * broadcast the transaction. State transitions:
     *   Idle -> InProgress -> Success | Failed
     */
    fun onConfirmClicked() {
        if (!_uiState.value.canConfirm) return

        _uiState.update {
            it.copy(
                broadcastState = SendUiState.BroadcastState.InProgress,
                confirmVisible = false,
            )
        }

        viewModelScope.launch {
            val newState = try {
                val txid = broadcastNow()
                SendUiState.BroadcastState.Success(txid)
            } catch (e: Exception) {
                SendUiState.BroadcastState.Failed(
                    e.message ?: "Broadcast failed"
                )
            }
            _uiState.update { it.copy(broadcastState = newState) }
        }
    }

    fun onResultDismissed() {
        _uiState.update {
            it.copy(
                broadcastState = SendUiState.BroadcastState.Idle,
                recipient = "",
                amountText = "",
                validation = SendUiState.Validation.Idle,
            )
        }
        val state = walletStateHolder.state.value
        if (state is WalletState.Unlocked) {
            viewModelScope.launch {
                loadBalance(state.wallet.defaultReceiveAddress)
            }
        }
    }

    private suspend fun broadcastNow(): String {
        val walletState = walletStateHolder.state.value
        check(walletState is WalletState.Unlocked) { "Wallet is not unlocked" }
        val wallet = walletState.wallet

        val uiState = _uiState.value
        val amountSats = gaelToSats(uiState.amountText)
            ?: error("Invalid amount: ${uiState.amountText}")

        // Use the default receive key for signing (single-key wallet in v0).
        val sourceKey = wallet.keyAt(wallet.defaultReceiveIndex)

        // Query UTXOs of the active address.
        val utxos = electrumClient.listUnspentForAddress(
            address = sourceKey.address.toString(),
            params = params,
        )
        require(utxos.isNotEmpty()) { "No UTXOs available on source address" }

        val spendable = utxos.map { u ->
            SpendableUtxo(
                txHash = u.tx_hash,
                txPos = u.tx_pos,
                valueSats = u.value,
                key = sourceKey,
            )
        }

        val builder = TransactionBuilder(params)
        val recipient = Address.fromString(params, uiState.recipient)
        val changeAddress = sourceKey.address

        val tx = builder.build(
            inputs = spendable,
            destinations = listOf(recipient to amountSats),
            changeAddress = changeAddress,
        )

        val hex = builder.toHex(tx)
        return electrumClient.broadcastTransaction(hex)
    }

    private fun revalidate() {
        val state = _uiState.value
        val v = validate(
            recipient = state.recipient,
            amountText = state.amountText,
            availableSats = state.availableSats,
        )
        _uiState.update { it.copy(validation = v) }
    }

    private fun validate(
        recipient: String,
        amountText: String,
        availableSats: Long,
    ): SendUiState.Validation {
        if (recipient.isEmpty() && amountText.isEmpty()) {
            return SendUiState.Validation.Idle
        }

        val addressOk = try {
            val addr = Address.fromString(params, recipient)
            addr.toString().startsWith("G")
        } catch (_: Exception) {
            false
        }
        if (!addressOk) {
            return SendUiState.Validation.Invalid("Recipient is not a valid Gaelium address")
        }

        val amountSats = gaelToSats(amountText)
        if (amountSats == null || amountSats <= 0) {
            return SendUiState.Validation.Invalid("Amount must be a positive number")
        }
        if (amountSats > availableSats) {
            return SendUiState.Validation.Invalid("Amount exceeds available balance")
        }
        if (amountSats < TransactionBuilder.DUST_THRESHOLD_SATS) {
            return SendUiState.Validation.Invalid(
                "Amount is below the dust threshold (${TransactionBuilder.DUST_THRESHOLD_SATS} sats)",
            )
        }

        return SendUiState.Validation.Ok
    }

    companion object {
        private val SATS_PER_GAEL = BigDecimal("100000000")

        /**
         * Convert a user-entered GAEL amount string to satoshis using
         * BigDecimal for exact decimal arithmetic (no floating-point loss).
         * Returns null if the string is not a valid positive decimal.
         */
        internal fun gaelToSats(text: String): Long? {
            val bd = text.toBigDecimalOrNull() ?: return null
            if (bd.signum() <= 0) return null
            return try {
                bd.multiply(SATS_PER_GAEL).longValueExact()
            } catch (_: ArithmeticException) {
                null
            }
        }

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                SendViewModel(
                    walletStateHolder = app.walletStateHolder,
                    electrumClient = app.electrumClient,
                )
            }
        }
    }
}
