package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        PropertyEntity::class,
        SiteVisitEntity::class,
        UserAccountEntity::class,
        PaymentTransactionEntity::class,
        PropertyUnlockEntity::class,
        AppNotificationEntity::class,
        PlatformConfigEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class VastumDatabase : RoomDatabase() {
    abstract fun vastumDao(): VastumDao

    companion object {
        @Volatile
        private var INSTANCE: VastumDatabase? = null

        fun getInstance(context: Context): VastumDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    VastumDatabase::class.java,
                    "vastum_estate_marketplace.db"
                ).fallbackToDestructiveMigration(true).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
