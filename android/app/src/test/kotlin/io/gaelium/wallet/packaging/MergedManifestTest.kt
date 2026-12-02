package io.gaelium.wallet.packaging

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * WorkManager declares FOREGROUND_SERVICE and its foreground
 * service, the app never runs foreground work. Both are removed from the
 * merged manifest (the one packaged in the APK); this test fails if either
 * comes back. The merged manifest is produced before the unit tests run.
 */
class MergedManifestTest {

    private val merged = File("build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml")

    private fun permissions(xml: String): List<String> =
        Regex("<uses-permission[^>]*android:name=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.toList()

    @Test
    fun `the merged manifest has no foreground service permission nor service`() {
        assertTrue("merged manifest not found at $merged", merged.isFile)
        val xml = merged.readText()
        val perms = permissions(xml)
        assertFalse(perms.toString(), perms.any { it.startsWith("android.permission.FOREGROUND_SERVICE") })
        assertFalse(xml.contains("androidx.work.impl.foreground.SystemForegroundService"))
        assertFalse(xml.contains("android:foregroundServiceType"))
        // Kept on purpose: periodic work across reboots, and its wake lock.
        assertTrue(perms.contains("android.permission.WAKE_LOCK"))
        assertTrue(perms.contains("android.permission.RECEIVE_BOOT_COMPLETED"))
        assertTrue(perms.contains("android.permission.POST_NOTIFICATIONS"))
    }

    @Test
    fun `the app never asks for foreground work`() {
        val hits = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }
            .filter { f -> Regex("setForeground|ForegroundInfo|startForeground").containsMatchIn(f.readText()) }
            .map { it.name }.toList()
        assertTrue("foreground work in $hits", hits.isEmpty())
    }
}
