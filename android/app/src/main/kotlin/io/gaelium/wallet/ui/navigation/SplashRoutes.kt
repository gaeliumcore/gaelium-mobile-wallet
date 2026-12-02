package io.gaelium.wallet.ui.navigation

import io.gaelium.wallet.ui.replace.ReplaceTarget

/**
 * Where a start-screen action (create, import, restore) leads,
 * extracted unchanged from the graph so that it can be unit-tested
 * on its own: with a wallet on the phone, ALWAYS the replacement screen
 * first; without one, the action's own screen.
 */
internal fun splashActionRoute(hasPersisted: Boolean, target: ReplaceTarget): String =
    if (hasPersisted) {
        Destinations.replace(target)
    } else {
        when (target) {
            ReplaceTarget.CREATE -> Destinations.CREATE
            ReplaceTarget.IMPORT -> Destinations.IMPORT
            ReplaceTarget.RESTORE -> Destinations.RESTORE
        }
    }
