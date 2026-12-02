package io.gaelium.wallet.ui.settings

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** A screen of the phone settings that "Open settings" can open. */
sealed interface SettingsTarget {
    /** A maker's autostart page, by its explicit component. */
    data class Component(val packageName: String, val className: String) : SettingsTarget

    /** Settings.ACTION_APPLICATION_DETAILS_SETTINGS for this app. */
    data object AppDetails : SettingsTarget
}

/**
 * "Open settings" in the payment notifications note.
 *
 * Some makers stop apps that are not allowed to start automatically
 * (dontkillmyapp.com). Their autostart pages are not public Android APIs:
 * the components below are the ones commonly used for them (list of the
 * AutoStarter library, Apache 2.0). The first one that resolves on this
 * phone is opened; if none does, or opening it fails, the app's info page.
 *
 * Nothing here needs a permission: no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
 * no service. The packages are declared in <queries> of the manifest so
 * that resolveActivity can see them from Android 11 on (package visibility).
 */
object AutostartSettings {

    /** Xiaomi, Redmi, POCO (MIUI, HyperOS); Huawei, Honor; OPPO (ColorOS); vivo (Funtouch, OriginOS). */
    val KNOWN: List<SettingsTarget.Component> = listOf(
        SettingsTarget.Component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        SettingsTarget.Component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        SettingsTarget.Component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        SettingsTarget.Component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        SettingsTarget.Component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        SettingsTarget.Component("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        SettingsTarget.Component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        SettingsTarget.Component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        SettingsTarget.Component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
    )

    /**
     * The targets to try, in order: the known autostart pages that resolve,
     * then the app's info page, always last.
     */
    fun targets(resolves: (SettingsTarget.Component) -> Boolean): List<SettingsTarget> =
        KNOWN.filter(resolves) + SettingsTarget.AppDetails

    /**
     * Tries [targets] in order with [start]; the first that starts wins.
     * True if one started.
     */
    fun open(targets: List<SettingsTarget>, start: (SettingsTarget) -> Unit): Boolean {
        for (target in targets) {
            try {
                start(target)
                return true
            } catch (_: ActivityNotFoundException) {
                // Next one.
            } catch (_: SecurityException) {
                // Not exported on this phone: next one.
            }
        }
        return false
    }

    /** True if at least one known autostart page resolves on this phone. */
    fun hasKnownPage(resolves: (SettingsTarget.Component) -> Boolean): Boolean = KNOWN.any(resolves)

    /**
     * "Open settings", from the note and from the permanent line:
     * the targets for [resolves], tried in order with [start].
     */
    fun openWith(resolves: (SettingsTarget.Component) -> Boolean, start: (SettingsTarget) -> Unit): Boolean =
        open(targets(resolves), start)

    /** Whether a known page resolves on this phone, exported. */
    fun hasKnownPage(context: Context): Boolean = hasKnownPage(resolver(context))

    /** From the screen. */
    fun openFrom(context: Context) {
        openWith(resolver(context)) { context.startActivity(intentFor(context, it)) }
    }

    /** A known page resolves on this phone, to an exported activity. */
    private fun resolver(context: Context): (SettingsTarget.Component) -> Boolean {
        val pm = context.packageManager
        return { component ->
            val info = try {
                pm.resolveActivity(intentFor(context, component), 0)
            } catch (_: Exception) {
                null
            }
            info?.activityInfo?.exported == true
        }
    }

    internal fun intentFor(context: Context, target: SettingsTarget): Intent = when (target) {
        is SettingsTarget.Component -> Intent().setComponent(ComponentName(target.packageName, target.className))
        SettingsTarget.AppDetails -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
