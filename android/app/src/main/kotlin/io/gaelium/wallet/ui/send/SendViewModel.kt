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
import io.gaelium.wallet.tx.RawTransactionSource
import io.gaelium.wallet.tx.TransactionBuilder
import io.gaelium.wallet.tx.UtxoParentVerifier
import io.gaelium.wallet.electrum.Utxo
import io.gaelium.wallet.tx.CachingRawTransactionSource
import io.gaelium.wallet.tx.CoinScanner
import io.gaelium.wallet.tx.CoinSelection
import io.gaelium.wallet.tx.CoinSelector
import io.gaelium.wallet.tx.CoinSummary
import io.gaelium.wallet.tx.FeePolicy
import io.gaelium.wallet.tx.MaxSelection
import io.gaelium.wallet.tx.TipHeightSource
import io.gaelium.wallet.tx.InconsistentServerDataException
import io.gaelium.wallet.tx.TransactionBroadcaster
import io.gaelium.wallet.tx.UtxoSource
import io.gaelium.wallet.tx.planVerifiedSend
import io.gaelium.wallet.util.GaelFormatter
import io.gaelium.wallet.electrum.ElectrumException
import kotlinx.coroutines.CancellationException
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
    private val rawTransactionSource: RawTransactionSource = RawTransactionSource { txid ->
        electrumClient.getTransactionHex(txid)
    },
    private val utxoSource: UtxoSource = UtxoSource { address ->
        electrumClient.listUnspentForAddress(address, GaeliumMainNetParams.instance)
    },
    private val tipSource: TipHeightSource = TipHeightSource { electrumClient.getBlockchainHeaders().height },
    private val broadcaster: TransactionBroadcaster = TransactionBroadcaster { hex ->
        electrumClient.broadcastTransaction(hex)
    },
    private val coinbaseMemory: io.gaelium.wallet.tx.CoinbaseMemory = io.gaelium.wallet.tx.CoinbaseMemory.None,
    /** Payment notifications: txids the app broadcasts are never notified as payments received. */
    private val sentTxids: io.gaelium.wallet.notify.SentTxidRecorder = io.gaelium.wallet.notify.SentTxidRecorder.None,
    /** The unconfirmed change of our own sends is spendable; null keeps it Pending. */
    private val ownChange: io.gaelium.wallet.tx.OwnChangeRule? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SendUiState())
    val uiState: StateFlow<SendUiState> = _uiState.asStateFlow()

    private val params = GaeliumMainNetParams.instance

    private var balanceJob: Job? = null
    private var prepareJob: Job? = null

    /** Last coin summary shown (Available / Pending / Maturing), used by Max. */
    private var lastSummary: CoinSummary? = null

    /** Set by Max; cleared as soon as the amount is edited. */
    private var maxSelection: MaxSelection? = null

    private fun scanner(parents: RawTransactionSource) = CoinScanner(utxoSource, tipSource, parents, params, coinbaseMemory, ownChange)

    init {
        viewModelScope.launch {
            walletStateHolder.state.collect { walletState ->
                balanceJob?.cancel()
                prepareJob?.cancel()
                when (walletState) {
                    is WalletState.Locked -> {
                        lastSummary = null
                        maxSelection = null
                        _uiState.update {
                            SendUiState(walletLocked = true)
                        }
                    }
                    is WalletState.Unlocked -> {
                        // New session or another active account: what
                        // was computed for the former one is dropped.
                        lastSummary = null
                        maxSelection = null
                        _uiState.update {
                            it.copy(
                                walletLocked = false,
                                maxInfo = null,
                                confirmation = SendUiState.Confirmation.None,
                            )
                        }
                        balanceJob = viewModelScope.launch {
                            loadBalance(walletState.wallet, walletState.activeAccount)
                        }
                    }
                }
            }
        }
    }

    /**
     * Loads the coins of [wallet]'s source address, sorted into Available to
     * send / Pending / Maturing. The result is discarded if the wallet
     * was locked or replaced in the meantime ([WalletStateHolder.isUnlockedWith]),
     * so a locked form never shows a balance again.
     */
    private suspend fun loadBalance(wallet: io.gaelium.wallet.wallet.Wallet, account: Int) {
        try {
            val summary = scanner(rawTransactionSource).scan(wallet.addressOf(account))
            if (!walletStateHolder.isUnlockedWith(wallet, account)) return
            lastSummary = summary
            _uiState.update {
                it.copy(
                    availableSats = summary.spendableSats,
                    pendingSats = summary.pendingSats,
                    maturingSats = summary.maturingSats,
                    balanceError = null,
                )
            }
            revalidate()
        } catch (e: CancellationException) {
            throw e
        } catch (_: InconsistentServerDataException) {
            // Inconsistent coin list (wrong parent, amount out of range): say it.
            if (!walletStateHolder.isUnlockedWith(wallet, account)) return
            lastSummary = null
            _uiState.update {
                it.copy(availableSats = 0, pendingSats = 0, maturingSats = 0, balanceError = io.gaelium.wallet.tx.Amounts.DISPLAY_MESSAGE)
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

    /**
     * A QR code was scanned on the Send screen: [ScannedAddress.clean]
     * (gaelium: prefix and ?parameters removed, as on iOS) sits BETWEEN the
     * scanner and the field; the result goes to the field complete, never
     * shortened, and through the same validation as a typed address.
     */
    fun onAddressScanned(payload: String) {
        onRecipientChange(io.gaelium.wallet.ui.scanqr.ScannedAddress.clean(payload))
    }

    /**
     * The field keeps EXACTLY what was typed: nothing is ever
     * cleaned silently. Before, every character other than a digit or "."
     * was dropped, so "1,5" became "15". The reading is [AmountParser].
     */
    fun onAmountChange(newValue: String) {
        if (maxSelection != null && newValue != _uiState.value.amountText) {
            maxSelection = null
            _uiState.update { it.copy(maxInfo = null) }
        }
        _uiState.update { it.copy(amountText = newValue) }
        revalidate()
    }

    /**
     * "Max": the [FeePolicy.MAX_INPUTS_PER_TX] largest spendable coins,
     * amount = their sum minus the fee. If more coins remain, say so.
     */
    fun onMaxClicked() {
        val summary = lastSummary ?: return
        val max = CoinSelector.selectMax(summary.spendable) ?: return
        maxSelection = max
        _uiState.update {
            it.copy(
                amountText = satsToPlainGael(max.amountSats),
                maxInfo = if (max.remainingCoins > 0) maxRemainingMessage(max.remainingCoins) else null,
            )
        }
        revalidate()
    }

    /**
     * "Send": build the real transaction BEFORE the confirmation dialog
     * (coins verified against their parents, signed), so that the dialog
     * shows its real fee and total, and Confirm sends exactly it.
     */
    fun onContinueClicked() {
        val state = _uiState.value
        if (!state.canContinue) return
        if (state.confirmation != SendUiState.Confirmation.None) return
        if (state.broadcastState != SendUiState.BroadcastState.Idle) return
        val unlocked = walletStateHolder.state.value as? WalletState.Unlocked ?: return
        val wallet = unlocked.wallet
        val account = unlocked.activeAccount
        val amountSats = gaelToSats(state.amountText) ?: return
        val recipient = try {
            Address.fromString(params, state.recipient)
        } catch (_: Exception) {
            return
        }

        _uiState.update { it.copy(confirmation = SendUiState.Confirmation.Preparing) }
        prepareJob = viewModelScope.launch {
            val result = prepare(wallet, account, recipient, amountSats)
            // Discard a result that arrives after a lock, a wallet change or an account change.
            if (!walletStateHolder.isUnlockedWith(wallet, account)) return@launch
            _uiState.update { it.copy(confirmation = result) }
        }
    }

    private suspend fun prepare(
        wallet: io.gaelium.wallet.wallet.Wallet,
        account: Int,
        recipient: Address,
        amountSats: Long,
    ): SendUiState.Confirmation = try {
        // The ACTIVE account: its coins, its key, its address for the change.
        val sourceKey = wallet.keyAt(account)
        // One cache for this preparation: a recent coin's parent fetched by
        // the scan is not fetched again by the verification (which still
        // recomputes every txid).
        val parents = CachingRawTransactionSource(rawTransactionSource)
        val summary = scanner(parents).scan(sourceKey.address.toString())
        val max = maxSelection?.takeIf { it.amountSats == amountSats }
        val choice: Pair<List<Utxo>?, String?> = when {
            summary.spendable.isEmpty() ->
                null to if (summary.waitingForBlock.isNotEmpty()) WAITING_FOR_BLOCK_MESSAGE else NO_COINS_MESSAGE
            max != null -> {
                // Max: the same largest coins, unless the coins changed meanwhile.
                val fresh = CoinSelector.selectMax(summary.spendable)
                if (fresh == null || fresh.amountSats != amountSats) null to MAX_CHANGED_MESSAGE
                else fresh.coins to null
            }
            else -> when (val selection = CoinSelector.selectForAmount(summary.spendable, amountSats)) {
                is CoinSelection.Selected -> selection.coins to null
                // Refused BEFORE any construction or verification.
                is CoinSelection.TooManyCoins -> null to TOO_MANY_COINS_MESSAGE
                CoinSelection.Insufficient -> null to insufficientMessage(summary, amountSats)
            }
        }
        val chosen = choice.first
        if (chosen == null) {
            SendUiState.Confirmation.Refused(choice.second ?: PREPARE_FAILED_MESSAGE)
        } else {
            val plan = planVerifiedSend(
                utxos = chosen,
                sourceKey = sourceKey,
                wallet = wallet,
                recipient = recipient,
                amountSats = amountSats,
                verifier = UtxoParentVerifier(parents, params),
                builder = TransactionBuilder(params),
                account = account,
            )
            when (val decision = FeePolicy.evaluate(plan.feeSats, plan.amountSats)) {
                FeePolicy.Decision.Refused -> SendUiState.Confirmation.Refused(feeTooHighMessage(plan.feeSats))
                is FeePolicy.Decision.Warn -> SendUiState.Confirmation.Ready(
                    plan,
                    highFeeWarning(decision.percent, plan.inputCount),
                )
                FeePolicy.Decision.Ok -> SendUiState.Confirmation.Ready(plan, null)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: InconsistentServerDataException) {
        SendUiState.Confirmation.Refused(InconsistentServerDataException.USER_MESSAGE)
    } catch (e: ElectrumException.NetworkError) {
        // The existing network error, as is.
        SendUiState.Confirmation.Refused(e.message ?: PREPARE_FAILED_MESSAGE)
    } catch (_: IllegalArgumentException) {
        // TransactionBuilder: inputs do not cover the outputs and the fee.
        SendUiState.Confirmation.Refused(INSUFFICIENT_FUNDS_MESSAGE)
    } catch (_: Exception) {
        SendUiState.Confirmation.Refused(PREPARE_FAILED_MESSAGE)
    }

    fun onConfirmDismissed() {
        prepareJob?.cancel()
        _uiState.update { it.copy(confirmation = SendUiState.Confirmation.None) }
    }

    /**
     * The user confirmed: broadcast EXACTLY the transaction shown in the
     * dialog. Nothing is rebuilt and the coin list is not queried again.
     * The fee limit and the wallet are checked once more here, so that a
     * call outside the dialog cannot send a refused transaction.
     */
    fun onConfirmClicked() {
        val state = _uiState.value
        val ready = state.confirmation as? SendUiState.Confirmation.Ready ?: return
        if (state.broadcastState != SendUiState.BroadcastState.Idle) return
        val plan = ready.plan
        if (FeePolicy.evaluate(plan.feeSats, plan.amountSats) == FeePolicy.Decision.Refused) {
            _uiState.update {
                it.copy(confirmation = SendUiState.Confirmation.Refused(feeTooHighMessage(plan.feeSats)))
            }
            return
        }
        if (!walletStateHolder.isUnlockedWith(plan.wallet, plan.account)) return

        _uiState.update {
            it.copy(
                broadcastState = SendUiState.BroadcastState.InProgress,
                confirmation = SendUiState.Confirmation.None,
            )
        }

        viewModelScope.launch {
            // Remembered BEFORE the broadcast, so that neither the payment
            // nor its change is ever notified. The transaction is not touched.
            try {
                sentTxids.record(plan.transaction.txId.toString())
            } catch (_: Exception) {
                // Only a notification at stake: the send goes on.
            }
            val newState = try {
                val txid = broadcaster.broadcast(plan.hex)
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
            balanceJob?.cancel()
            balanceJob = viewModelScope.launch {
                loadBalance(state.wallet, state.activeAccount)
            }
        }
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

        val amountSats = when (val parsed = AmountParser.parseGael(amountText)) {
            is AmountParser.Result.Ok -> parsed.sats
            is AmountParser.Result.Refused -> return SendUiState.Validation.Invalid(AmountParser.message(parsed.reason))
        }
        if (amountSats > availableSats) {
            // Our own change held back by the chain limit would cover it after the next block.
            val waiting = lastSummary?.waitingForBlock?.let { coins -> io.gaelium.wallet.tx.Amounts.sumOf(coins) { it.value } } ?: 0L
            val coveredAfterBlock = waiting > 0 && amountSats <= io.gaelium.wallet.tx.Amounts.add(availableSats, waiting)
            return SendUiState.Validation.Invalid(
                if (coveredAfterBlock) WAITING_FOR_BLOCK_MESSAGE else "Amount exceeds available balance",
            )
        }
        if (amountSats < TransactionBuilder.DUST_THRESHOLD_SATS) {
            return SendUiState.Validation.Invalid(
                "Amount is below the dust threshold (${TransactionBuilder.DUST_THRESHOLD_SATS} sats)",
            )
        }

        return SendUiState.Validation.Ok
    }

    companion object {
        internal const val TOO_MANY_COINS_MESSAGE =
            "This payment would need more than ${FeePolicy.MAX_INPUTS_PER_TX} coins. " +
                "Send a smaller amount, or use Max several times."
        internal const val MAX_CHANGED_MESSAGE = "Your coins changed since Max was computed. Tap Max again."

        internal fun maxRemainingMessage(remaining: Int): String =
            "Max uses your ${FeePolicy.MAX_INPUTS_PER_TX} largest coins. " +
                "$remaining more ${if (remaining == 1) "coin remains" else "coins remain"}: " +
                "you can send again for the rest."

        /** Sats as a plain GAEL decimal for the amount field (no separators). */
        internal fun satsToPlainGael(sats: Long): String =
            BigDecimal.valueOf(sats).movePointLeft(8).stripTrailingZeros().toPlainString()

        /** Enough only with our own change held back by the chain limit. */
        internal const val WAITING_FOR_BLOCK_MESSAGE = "Waiting for the next block. Try again in a few minutes."

        private fun insufficientMessage(summary: CoinSummary, amountSats: Long): String =
            if (summary.waitingForBlock.isNotEmpty() &&
                CoinSelector.selectForAmount(summary.spendable + summary.waitingForBlock, amountSats) !is CoinSelection.Insufficient
            ) {
                WAITING_FOR_BLOCK_MESSAGE
            } else {
                INSUFFICIENT_FUNDS_MESSAGE
            }

        internal const val NO_COINS_MESSAGE = "No coins available to spend on this wallet."
        internal const val INSUFFICIENT_FUNDS_MESSAGE =
            "Not enough funds to cover the amount and the network fee."
        internal const val PREPARE_FAILED_MESSAGE = "The transaction could not be prepared. Nothing was sent."

        internal fun feeTooHighMessage(feeSats: Long): String =
            "The network fee would be ${GaelFormatter.formatGaelFull(feeSats)} GAEL, " +
                "above the 1 GAEL limit. Nothing was sent."

        internal fun highFeeWarning(percent: Long, coins: Int): String =
            "High fee: the network fee is $percent % of the amount " +
                "($coins ${if (coins == 1) "coin" else "coins"} spent)."
        /**
         * A user-entered GAEL amount in satoshis, exactly, or null if it is
         * refused ("." or "," as decimal separator, see [AmountParser]).
         */
        internal fun gaelToSats(text: String): Long? = AmountParser.gaelToSats(text)

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                SendViewModel(
                    walletStateHolder = app.walletStateHolder,
                    electrumClient = app.electrumClient,
                    coinbaseMemory = app.coinbaseMemory,
                    sentTxids = { txid -> app.paymentWatchStore.recordSent(txid) },
                    ownChange = io.gaelium.wallet.ui.common.CoinSummarySource.ownChangeRule(
                        app.electrumClient,
                        app.walletStateHolder,
                    ),
                )
            }
        }
    }
}
