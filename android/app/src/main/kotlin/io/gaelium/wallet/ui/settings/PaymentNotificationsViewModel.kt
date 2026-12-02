package io.gaelium.wallet.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.notify.PaymentWatchStore
import io.gaelium.wallet.notify.PaymentWorkScheduler
import io.gaelium.wallet.state.PaymentWatchBridge
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The permanent line under "Payment notifications": shown only when the
 * option is on AND a known autostart page resolves on this phone.
 */
fun autostartLineVisible(notificationsOn: Boolean, knownPageResolves: Boolean): Boolean =
    notificationsOn && knownPageResolves

/** Remembers that a one-time note was shown. */
interface NoteShownFlag {
    fun wasShown(): Boolean
    fun markShown()

    class InMemory : NoteShownFlag {
        private var shown = false
        override fun wasShown() = shown
        override fun markShown() {
            shown = true
        }
    }

    /** In the app's own preferences: no address, no key, nothing of the wallet. */
    class Preferences(context: android.content.Context) : NoteShownFlag {
        private val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        override fun wasShown() = prefs.getBoolean(KEY, false)
        override fun markShown() {
            prefs.edit().putBoolean(KEY, true).apply()
        }

        private companion object {
            const val PREFS = "gaelium_ui_notes"
            const val KEY = "payment_notifications_note_shown"
        }
    }
}

/**
 * "Payment notifications", off by default. On: the public addresses
 * of the accounts are kept and the periodic check is scheduled (the
 * screen asks for the notification permission first on Android 13+).
 * Off: the check is cancelled, then addresses and state are erased.
 */
class PaymentNotificationsViewModel(
    private val holder: WalletStateHolder,
    private val store: PaymentWatchStore,
    private val scheduler: PaymentWorkScheduler,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Whether the note on background checks was already shown. */
    private val noteShown: NoteShownFlag = NoteShownFlag.InMemory(),
) : ViewModel() {

    private val _showNote = MutableStateFlow(false)

    /** The note on background checks, shown once, the first time the option is turned on. */
    val showNote: StateFlow<Boolean> = _showNote.asStateFlow()

    fun noteDismissed() {
        _showNote.value = false
    }


    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch { _enabled.value = withContext(ioDispatcher) { store.isEnabled() } }
    }

    /** Called once the permission is granted (or not needed). */
    fun enable() {
        val unlocked = holder.state.value as? WalletState.Unlocked ?: return
        val accounts = PaymentWatchBridge.accountsOf(unlocked.wallet)
        viewModelScope.launch {
            withContext(ioDispatcher) { store.enable(accounts) }
            scheduler.schedule()
            _enabled.value = true
            _message.value = null
            if (!noteShown.wasShown()) {
                noteShown.markShown()
                _showNote.value = true
            }
        }
    }

    fun disable() {
        viewModelScope.launch {
            scheduler.cancel()
            withContext(ioDispatcher) { store.disable() }
            _enabled.value = false
            _message.value = null
        }
    }

    fun permissionDenied() {
        _message.value = PERMISSION_DENIED
    }

    /** The option is on but the phone does not let the app show notifications. */
    fun notificationsBlocked() {
        _message.value = PERMISSION_DENIED
    }

    companion object {
        const val TITLE = "Payment notifications"
        const val ON = "On"
        const val OFF = "Off"
        const val EXPLANATION =
            "The public addresses of your accounts stay on this phone to check for payments " +
                "while the wallet is locked, and they cannot be used to spend."
        const val NOTE_TITLE = "Payment notifications"
        const val NOTE_TEXT =
            "Your phone may delay background checks to save battery, so a notification can arrive " +
                "when you unlock your phone rather than right away. On some phones (Xiaomi, Redmi, POCO, " +
                "Huawei, Honor, OPPO, vivo), also allow this app to start automatically in your phone settings."
        const val NOTE_OPEN_SETTINGS = "Open settings"
        const val AUTOSTART_LINE = "Notifications arriving late? Allow this app to start automatically."
        const val AUTOSTART_OPEN_SETTINGS = "Open settings"
        const val NOTE_OK = "OK"
        const val PERMISSION_DENIED =
            "Notifications are not allowed for Gaelium Wallet. Allow them in the phone settings."

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                PaymentNotificationsViewModel(
                    holder = app.walletStateHolder,
                    store = app.paymentWatchStore,
                    scheduler = app.paymentWorkScheduler,
                    noteShown = NoteShownFlag.Preferences(app),
                )
            }
        }
    }
}
