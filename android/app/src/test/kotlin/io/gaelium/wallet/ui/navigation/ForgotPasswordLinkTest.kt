package io.gaelium.wallet.ui.navigation

import io.gaelium.wallet.ui.replace.ReplaceTarget
import io.gaelium.wallet.ui.unlock.FORGOT_PASSWORD_LINK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Forgot your password? Restore from backup" under the
 * password field leads to the existing restore path, so first to "Replace
 * the current wallet?". Compose UI does not run in JVM tests: the route
 * is checked as data, the wiring in the sources.
 */
class ForgotPasswordLinkTest {

    private fun source(path: String) = File("src/main/kotlin/io/gaelium/wallet/$path").readText()

    @Test
    fun `the link text`() {
        assertEquals("Forgot your password? Restore from backup", FORGOT_PASSWORD_LINK)
    }

    @Test
    fun `the route is the replace screen for a restore, then the restore screen`() {
        assertEquals("replace/restore", UNLOCK_RESTORE_ROUTE)
        val target = ReplaceTarget.fromRouteName(UNLOCK_RESTORE_ROUTE.removePrefix("replace/"))
        assertEquals(ReplaceTarget.RESTORE, target)
        assertEquals(Destinations.RESTORE, routeAfterReplace(ReplaceTarget.RESTORE))
        assertTrue(source("ui/replace/ReplaceWalletScreen.kt").contains("\"Replace the current wallet?\""))
    }

    @Test
    fun `the link sits under the password field and calls the restore path`() {
        val screen = source("ui/unlock/UnlockScreen.kt")
        val field = screen.indexOf("PasswordTextField(")
        val link = screen.indexOf("Text(FORGOT_PASSWORD_LINK")
        val unlockButton = screen.indexOf("viewModel.unlock(chars)")
        assertTrue("link after the field", field in 0 until link)
        assertTrue("link before the Unlock button", link < unlockButton)
        val button = screen.lastIndexOf("TextButton(", link)
        assertTrue(screen.substring(button, link).contains("onClick = onRestoreFromBackup"))
    }

    @Test
    fun `both unlock screens of the graph navigate to that route`() {
        val graph = source("ui/navigation/NavGraph.kt")
        assertEquals(2, Regex("""onRestoreFromBackup = \{\s*navController\.navigate\(UNLOCK_RESTORE_ROUTE\)""").findAll(graph).count())
    }
}
