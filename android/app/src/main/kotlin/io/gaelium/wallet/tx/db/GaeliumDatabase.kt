package io.gaelium.wallet.tx.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [TransactionEntity::class], version = 1, exportSchema = false)
abstract class GaeliumDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao

    companion object {
        @Volatile
        private var INSTANCE: GaeliumDatabase? = null

        fun getInstance(context: Context): GaeliumDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GaeliumDatabase::class.java,
                    "gaelium.db",
                ).build().also { INSTANCE = it }
            }
    }
}
