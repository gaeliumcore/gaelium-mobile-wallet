package io.gaelium.wallet.network.pool

import android.content.Context

/**
 * Abstraction for persisting the sticky primary server index.
 *
 * The production implementation uses [SharedPreferences]; tests use an
 * in-memory fake. Only the index (0, 1, 2…) is persisted — not the
 * hostname — so adding servers at the end of the list is safe.
 */
interface ServerPoolPersistence {
    /** Returns the persisted primary index, or null if never assigned. */
    fun getPrimaryIndex(): Int?

    /** Persist [index] as the sticky primary for this device. */
    fun setPrimaryIndex(index: Int)
}

/**
 * Production [ServerPoolPersistence] backed by Android [SharedPreferences].
 */
class AndroidServerPoolPersistence(context: Context) : ServerPoolPersistence {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getPrimaryIndex(): Int? {
        val value = prefs.getInt(KEY_PRIMARY_INDEX, NOT_SET)
        return if (value == NOT_SET) null else value
    }

    override fun setPrimaryIndex(index: Int) {
        prefs.edit().putInt(KEY_PRIMARY_INDEX, index).apply()
    }

    private companion object {
        const val PREFS_NAME = "gaelium_server_pool"
        const val KEY_PRIMARY_INDEX = "primary_index"
        const val NOT_SET = -1
    }
}
