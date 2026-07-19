package io.gaelium.wallet.security

import android.content.Context
import com.scottyab.rootbeer.RootBeer

fun interface RootCheck {
    fun isRooted(): Boolean
}

class RootDetector(context: Context) : RootCheck {
    private val rootBeer = RootBeer(context)

    override fun isRooted(): Boolean = rootBeer.isRooted
}
