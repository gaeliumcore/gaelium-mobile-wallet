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
import java.io.File

/**
 * The note on background checks, shown once, and
 * "Open settings" (the maker's autostart page if a known one resolves,
 * otherwise the app's info page). No new permission.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PaymentNotificationsNoteTest {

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

    private fun settings(flag: NoteShownFlag): PaymentNotificationsViewModel {
        val holder = WalletStateHolder(tmp.root, dispatcher).apply { bootstrapLegacyDev() }
        return PaymentNotificationsViewModel(holder, PaymentWatchStore(tmp.root), scheduler, dispatcher, flag)
    }

    @Test
    fun `the note is shown the first time the option is turned on, and only then`() {
        val flag = NoteShownFlag.InMemory()
        val vm = settings(flag)
        assertFalse(vm.showNote.value)
        vm.enable()
        assertTrue(vm.showNote.value)
        vm.noteDismissed()
        vm.disable()
        vm.enable()
        assertFalse("never again", vm.showNote.value)
        // Another screen, same flag (the app's preferences): not again either.
        val again = settings(flag)
        again.enable()
        assertFalse(again.showNote.value)
    }

    @Test
    fun `the texts`() {
        assertEquals("Payment notifications", PaymentNotificationsViewModel.NOTE_TITLE)
        assertEquals(
            "Your phone may delay background checks to save battery, so a notification can arrive when you " +
                "unlock your phone rather than right away. On some phones (Xiaomi, Redmi, POCO, Huawei, Honor, " +
                "OPPO, vivo), also allow this app to start automatically in your phone settings.",
            PaymentNotificationsViewModel.NOTE_TEXT,
        )
        assertEquals("Open settings", PaymentNotificationsViewModel.NOTE_OPEN_SETTINGS)
        assertEquals("OK", PaymentNotificationsViewModel.NOTE_OK)
    }

    @Test
    fun `a known autostart page that resolves comes first, the app info page is always last`() {
        val xiaomi = AutostartSettings.KNOWN.first { it.packageName == "com.miui.securitycenter" }
        assertEquals(
            listOf(xiaomi, SettingsTarget.AppDetails),
            AutostartSettings.targets { it == xiaomi },
        )
    }

    @Test
    fun `no known page resolves, the app info page`() {
        assertEquals(listOf(SettingsTarget.AppDetails), AutostartSettings.targets { false })
    }

    @Test
    fun `a page that refuses to open falls back to the next, then the app info page`() {
        val tried = mutableListOf<SettingsTarget>()
        val refused = AutostartSettings.KNOWN.take(2)
        val started = AutostartSettings.open(refused + SettingsTarget.AppDetails) { target ->
            tried += target
            when (target) {
                refused[0] -> throw android.content.ActivityNotFoundException()
                refused[1] -> throw SecurityException("not exported")
                else -> Unit
            }
        }
        assertTrue(started)
        assertEquals(refused + SettingsTarget.AppDetails, tried)
    }

    @Test
    fun `no permission is added for this`() {
        val merged = File("build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml").readText()
        val permissions = Regex("""<uses-permission[^>]*android:name="([^"]+)"""").findAll(merged).map { it.groupValues[1] }.toSet()
        assertFalse(permissions.any { it.contains("IGNORE_BATTERY_OPTIMIZATIONS") })
        assertFalse(permissions.any { it.startsWith("android.permission.FOREGROUND_SERVICE") })
        assertEquals(
            setOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.CAMERA",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.USE_BIOMETRIC",
                "android.permission.USE_FINGERPRINT",
                "android.permission.WAKE_LOCK",
                "android.permission.RECEIVE_BOOT_COMPLETED",
            ),
            permissions.filter { it.startsWith("android.permission.") }.toSet(),
        )
        // Every package of the known pages is visible to resolveActivity (Android 11+).
        AutostartSettings.KNOWN.map { it.packageName }.toSet().forEach {
            assertTrue(it, merged.contains("<package android:name=\"$it\""))
        }
    }
}
