package io.gaelium.wallet.ui.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.gaelium.wallet.GaeliumApplication
import io.gaelium.wallet.state.WalletStateHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Decides the boot routing: should the user see the Splash (create/import)
 * or the Unlock screen (wallet exists on disk)?
 */
class SplashViewModel(
    walletStateHolder: WalletStateHolder,
) : ViewModel() {

    private val _decision = MutableStateFlow<SplashDecision?>(null)
    val decision: StateFlow<SplashDecision?> = _decision.asStateFlow()

    init {
        _decision.value = if (walletStateHolder.hasPersisted()) {
            SplashDecision.GoToUnlock
        } else {
            SplashDecision.GoToSplash
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as GaeliumApplication
                SplashViewModel(walletStateHolder = app.walletStateHolder)
            }
        }
    }
}

sealed interface SplashDecision {
    data object GoToSplash : SplashDecision
    data object GoToUnlock : SplashDecision
}
