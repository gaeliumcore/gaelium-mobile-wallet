package io.gaelium.wallet.ui.settings

import io.gaelium.wallet.notify.PaymentWatchStore
import io.gaelium.wallet.notify.PaymentWorkScheduler
import io.gaelium.wallet.state.WalletStateHolder
import io.gaelium.wallet.state.bootstrapLegacyDev
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A permanent line under "Payment notifications" leads back to the
 * autostart page, since the first note is shown only once. Visible only when the
 * option is on and a known page resolves; same list and same fallback as the note.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutostartLineTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val scheduler = object : PaymentWorkScheduler {
        override fun schedule() {}
        override fun cancel() {}
    }

    private val xiaomi = AutostartSettings.KNOWN.first { it.packageName == "com.miui.securitycenter" }
    private val xiaomiOnly: (SettingsTarget.Component) -> Boolean = { it == xiaomi }
    private val nothing: (SettingsTarget.Component) -> Boolean = { false }

    private fun settings(flag: NoteShownFlag = NoteShownFlag.InMemory()): PaymentNotificationsViewModel {
        val holder = WalletStateHolder(tmp.root, dispatcher).apply { bootstrapLegacyDev() }
        return PaymentNotificationsViewModel(holder, PaymentWatchStore(tmp.root), scheduler, dispatcher, flag)
    }

    @Test
    fun `the line is visible when notifications are on and a known page resolves`() {
        val vm = settings()
        vm.enable()
        assertTrue(vm.enabled.value)
        assertTrue(AutostartSettings.hasKnownPage(xiaomiOnly))
        assertTrue(autostartLineVisible(vm.enabled.value, AutostartSettings.hasKnownPage(xiaomiOnly)))
        assertEquals(
            "Notifications arriving late? Allow this app to start automatically.",
            PaymentNotificationsViewModel.AUTOSTART_LINE,
        )
        assertEquals("Open settings", PaymentNotificationsViewModel.AUTOSTART_OPEN_SETTINGS)
    }

    @Test
    fun `the line is hidden in the three other cases`() {
        val vm = settings()
        // Off, a page resolves.
        assertFalse(vm.enabled.value)
        assertFalse(autostartLineVisible(vm.enabled.value, AutostartSettings.hasKnownPage(xiaomiOnly)))
        // Off, no page.
        assertFalse(AutostartSettings.hasKnownPage(nothing))
        assertFalse(autostartLineVisible(vm.enabled.value, AutostartSettings.hasKnownPage(nothing)))
        // On, no page (the app info page alone does not count).
        vm.enable()
        assertTrue(vm.enabled.value)
        assertFalse(autostartLineVisible(vm.enabled.value, AutostartSettings.hasKnownPage(nothing)))
        // Turned off again: hidden.
        vm.disable()
        assertFalse(autostartLineVisible(vm.enabled.value, AutostartSettings.hasKnownPage(xiaomiOnly)))
    }

    @Test
    fun `every known page counts, and only the known ones`() {
        AutostartSettings.KNOWN.forEach { page ->
            assertTrue(page.toString(), AutostartSettings.hasKnownPage { it == page })
        }
        assertFalse(AutostartSettings.hasKnownPage { it.packageName == "com.example.other" })
    }

    @Test
    fun `the button opens the page that resolves, by its exact component`() {
        val started = mutableListOf<SettingsTarget>()
        assertTrue(AutostartSettings.openWith(xiaomiOnly) { started += it })
        assertEquals(listOf<SettingsTarget>(xiaomi), started)
        val component = started.single() as SettingsTarget.Component
        assertEquals("com.miui.securitycenter", component.packageName)
        assertEquals("com.miui.permcenter.autostart.AutoStartManagementActivity", component.className)
    }

    @Test
    fun `the button keeps the note fallback, the app info page last`() {
        val huawei = AutostartSettings.KNOWN.filter { it.packageName == "com.huawei.systemmanager" }
        val tried = mutableListOf<SettingsTarget>()
        val opened = AutostartSettings.openWith({ it in huawei }) { target ->
            tried += target
            if (target is SettingsTarget.Component) throw android.content.ActivityNotFoundException()
        }
        assertTrue(opened)
        assertEquals(huawei + SettingsTarget.AppDetails, tried)
    }

    @Test
    fun `the one-time note is unchanged`() {
        val vm = settings()
        vm.enable()
        assertTrue(vm.showNote.value)
        vm.noteDismissed()
        vm.disable()
        vm.enable()
        assertFalse("still once", vm.showNote.value)
        assertEquals("Open settings", PaymentNotificationsViewModel.NOTE_OPEN_SETTINGS)
        assertEquals("OK", PaymentNotificationsViewModel.NOTE_OK)
    }
}
