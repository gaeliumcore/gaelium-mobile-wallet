package io.gaelium.wallet.state

import android.content.Context

/**
 * Remembers WHICH account is active between two launches, by
 * its INDEX only: never its address, never its key. An index that no
 * longer exists (file changed meanwhile) falls back to account 1.
 */
interface ActiveAccountStore {
    /** The stored index, or null if none was stored. */
    fun load(): Int?

    fun save(index: Int)

    /** Kept in memory only (tests, or before the app context exists). */
    class InMemory(private var index: Int? = null) : ActiveAccountStore {
        override fun load(): Int? = index
        override fun save(index: Int) { this.index = index }
    }
}

/** [ActiveAccountStore] in the app's private SharedPreferences. */
class AndroidActiveAccountStore(context: Context) : ActiveAccountStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): Int? = prefs.getInt(KEY_INDEX, NOT_SET).takeIf { it != NOT_SET }

    override fun save(index: Int) {
        prefs.edit().putInt(KEY_INDEX, index).apply()
    }

    private companion object {
        const val PREFS_NAME = "gaelium_accounts"
        const val KEY_INDEX = "active_account_index"
        const val NOT_SET = -1
    }
}
