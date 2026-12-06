package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VastumDao {
    // Properties (Excludes soft-deleted records where deletedAt IS NOT NULL)
    @Query("SELECT * FROM properties WHERE deletedAt IS NULL ORDER BY isFeatured DESC, isUserListed DESC, createdAt DESC")
    fun getAllProperties(): Flow<List<PropertyEntity>>

    @Query("SELECT * FROM properties")
    suspend fun getAllPropertiesSnapshot(): List<PropertyEntity>

    @Query("SELECT * FROM properties WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getPropertyByRemoteId(remoteId: String): PropertyEntity?

    @Query("SELECT * FROM properties WHERE isSaved = 1 AND deletedAt IS NULL ORDER BY createdAt DESC")
    fun getSavedProperties(): Flow<List<PropertyEntity>>

    @Query("SELECT COUNT(*) FROM properties WHERE deletedAt IS NULL")
    suspend fun getPropertyCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProperties(properties: List<PropertyEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProperty(property: PropertyEntity): Long

    @Update
    suspend fun updateProperty(property: PropertyEntity)

    @Query("UPDATE properties SET isSaved = :isSaved WHERE id = :propertyId")
    suspend fun updateSavedStatus(propertyId: Int, isSaved: Boolean)

    @Query("UPDATE properties SET moderationStatus = :status, rejectionReason = :reason, isVerified = :verified WHERE id = :propertyId")
    suspend fun updatePropertyModeration(propertyId: Int, status: String, reason: String = "", verified: Boolean = true)

    @Query("UPDATE properties SET isFeatured = :featured WHERE id = :propertyId")
    suspend fun updatePropertyFeatured(propertyId: Int, featured: Boolean)

    @Query("UPDATE properties SET deletedAt = :deletedAtEpochMs, moderationStatus = 'DEACTIVATED' WHERE id = :propertyId")
    suspend fun softDeletePropertyById(propertyId: Int, deletedAtEpochMs: Long = System.currentTimeMillis())

    @Query("UPDATE properties SET deletedAt = :deletedAtEpochMs, moderationStatus = 'DEACTIVATED' WHERE remoteId = :remoteId")
    suspend fun softDeletePropertyByRemoteId(remoteId: String, deletedAtEpochMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM properties WHERE id = :propertyId")
    suspend fun deletePropertyById(propertyId: Int)

    // Bookings / Site Visits
    @Query("SELECT * FROM site_visits ORDER BY createdAt DESC")
    fun getAllSiteVisits(): Flow<List<SiteVisitEntity>>

    @Query("SELECT COUNT(*) FROM site_visits WHERE propertyId = :propertyId AND visitDate = :visitDate AND timeSlot = :timeSlot AND status IN ('Pending', 'Confirmed')")
    suspend fun countDuplicateVisits(propertyId: Int, visitDate: String, timeSlot: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSiteVisit(visit: SiteVisitEntity): Long

    @Query("UPDATE site_visits SET status = :status, ownerResponseNote = :note WHERE id = :visitId")
    suspend fun updateSiteVisitStatus(visitId: Int, status: String, note: String = "")

    @Query("UPDATE site_visits SET visitDate = :newDate, timeSlot = :newSlot, status = 'Pending' WHERE id = :visitId")
    suspend fun rescheduleSiteVisit(visitId: Int, newDate: String, newSlot: String)

    @Query("DELETE FROM site_visits WHERE id = :visitId")
    suspend fun deleteSiteVisit(visitId: Int)

    // Users
    @Query("SELECT * FROM users ORDER BY createdAt DESC")
    fun getAllUsers(): Flow<List<UserAccountEntity>>

    @Query("SELECT * FROM users WHERE LOWER(email) = LOWER(:email) LIMIT 1")
    suspend fun getUserByEmail(email: String): UserAccountEntity?

    @Query("SELECT COUNT(*) FROM users")
    suspend fun getUserCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsers(users: List<UserAccountEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: UserAccountEntity): Long

    @Query("UPDATE users SET accountStatus = :status WHERE id = :userId")
    suspend fun updateUserStatus(userId: Int, status: String)

    @Query("UPDATE users SET fullName = :fullName, cityPreference = :city WHERE id = :userId")
    suspend fun updateUserProfile(userId: Int, fullName: String, city: String)

    @Query("DELETE FROM users WHERE id = :userId")
    suspend fun deleteUserById(userId: Int)

    // Payments
    @Query("SELECT * FROM payments ORDER BY createdAt DESC")
    fun getAllPayments(): Flow<List<PaymentTransactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPayment(payment: PaymentTransactionEntity): Long

    @Query("UPDATE payments SET status = :status WHERE id = :paymentId")
    suspend fun updatePaymentStatus(paymentId: Int, status: String)

    // Property Unlocks (₹89 Buyer Contact & Address Unlocks)
    @Query("SELECT * FROM property_unlocks ORDER BY createdAt DESC")
    fun getAllPropertyUnlocks(): Flow<List<PropertyUnlockEntity>>

    @Query("SELECT COUNT(*) FROM property_unlocks WHERE propertyId = :propertyId AND buyerId = :buyerId AND status = 'UNLOCKED'")
    suspend fun isPropertyUnlockedForBuyer(propertyId: Int, buyerId: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPropertyUnlock(unlock: PropertyUnlockEntity): Long

    // Notifications
    @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
    fun getAllNotifications(): Flow<List<AppNotificationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotification(notification: AppNotificationEntity): Long

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :notificationId")
    suspend fun markNotificationRead(notificationId: Int)

    @Query("UPDATE notifications SET isRead = 1")
    suspend fun markAllNotificationsRead()

    // Platform Config
    @Query("SELECT * FROM platform_config WHERE id = 1")
    fun getPlatformConfig(): Flow<PlatformConfigEntity?>

    @Query("SELECT * FROM platform_config WHERE id = 1 LIMIT 1")
    suspend fun getPlatformConfigSnapshot(): PlatformConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlatformConfig(config: PlatformConfigEntity)
}
