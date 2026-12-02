package io.gaelium.wallet.security

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import io.gaelium.wallet.state.WalletState
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Automatic lock on return. Seen on a phone: unlocked, Home button, screen off 6 to 10
 * minutes, back by the icon, the wallet was open. The countdown was a
 * delay() on the main dispatcher (Handler.postDelayed, uptimeMillis time
 * base, stopped in deep sleep, and nothing runs in a frozen process), and
 * onStart cancelled it before it expired.
 *
 * Here the background countdown NEVER runs (a test dispatcher that is never
 * advanced, as in a frozen or sleeping process): only the elapsed time read
 * at the return decides.
 */
class AutoLockOnReturnTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000_000L
    private val frozen = CoroutineScope(StandardTestDispatcher())
    private val owner = object : LifecycleOwner {
        override val lifecycle: Lifecycle get() = throw UnsupportedOperationException()
    }

    private fun unlockedHolder() = WalletStateHolder(tmp.root, Dispatchers.Unconfined).apply { bootstrapLegacyDev() }

    private fun observer(holder: WalletStateHolder) =
        AppLifecycleObserver(holder, frozen, timeoutMs = FIVE_MIN, now = { now })

    private fun awayFor(holder: WalletStateHolder, ms: Long): WalletState {
        val o = observer(holder)
        o.onStop(owner)
        now += ms
        o.onStart(owner)
        return holder.state.value
    }

    @Test
    fun `back after 4 min 59 s the wallet stays open`() {
        val holder = unlockedHolder()
        assertTrue(awayFor(holder, FIVE_MIN - 1_000) is WalletState.Unlocked)
    }

    @Test
    fun `back after exactly 5 min the wallet is locked`() {
        val holder = unlockedHolder()
        assertEquals(WalletState.Locked, awayFor(holder, FIVE_MIN))
    }

    @Test
    fun `back after 10 min the wallet is locked although no timer ran`() {
        val holder = unlockedHolder()
        assertEquals(WalletState.Locked, awayFor(holder, 2 * FIVE_MIN))
    }

    @Test
    fun `every return is measured from the last departure`() {
        val holder = unlockedHolder()
        val o = observer(holder)
        o.onStop(owner); now += 4 * 60_000; o.onStart(owner)
        o.onStop(owner); now += 4 * 60_000; o.onStart(owner)
        assertTrue("two short absences do not add up", holder.state.value is WalletState.Unlocked)
        o.onStop(owner); now += FIVE_MIN; o.onStart(owner)
        assertEquals(WalletState.Locked, holder.state.value)
    }

    @Test
    fun `a clock that goes backwards locks`() {
        val holder = unlockedHolder()
        assertEquals(WalletState.Locked, awayFor(holder, -1))
    }

    @Test
    fun `a recreated process starts locked`() = runBlocking {
        val password = "recreated-process-pw"
        val before = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        before.createNew("w", password.toCharArray())
        assertTrue(before.state.value is WalletState.Unlocked)

        // The process is killed in the background; a new one reads the same files.
        val after = WalletStateHolder(tmp.root, Dispatchers.Unconfined)
        assertTrue(after.hasPersisted())
        val o = observer(after)
        o.onStart(owner) // first start of the new process, no departure recorded
        assertEquals(WalletState.Locked, after.state.value)
    }

    /**
     * A notification opens the launcher activity (AndroidPaymentNotifier),
     * so the process comes back through the same onStart as the icon and
     * the recent apps list: same rule.
     */
    @Test
    fun `back by a notification follows the same rule`() {
        val short = unlockedHolder()
        assertTrue(awayFor(short, FIVE_MIN - 1) is WalletState.Unlocked)
        val long = WalletStateHolder(tmp.newFolder(), Dispatchers.Unconfined).apply { bootstrapLegacyDev() }
        assertEquals(WalletState.Locked, awayFor(long, 6 * 60_000))
    }

    @Test
    fun `the clock alone`() {
        val c = AutoLockClock({ now }, FIVE_MIN)
        assertFalse("no departure, nothing to lock", c.onForeground())
        c.onBackground(); now += FIVE_MIN - 1
        assertFalse(c.onForeground())
        c.onBackground(); now += FIVE_MIN
        assertTrue(c.onForeground())
        assertFalse("a departure counts once", c.onForeground())
    }

    private companion object {
        const val FIVE_MIN = 5L * 60 * 1000
    }
}
