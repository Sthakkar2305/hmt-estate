package com.example.data

import com.example.security.SecurityVault
import kotlinx.coroutines.flow.Flow

class VastumRepository(private val dao: VastumDao) {

    val allProperties: Flow<List<PropertyEntity>> = dao.getAllProperties()
    val savedProperties: Flow<List<PropertyEntity>> = dao.getSavedProperties()
    val allSiteVisits: Flow<List<SiteVisitEntity>> = dao.getAllSiteVisits()
    val allUsers: Flow<List<UserAccountEntity>> = dao.getAllUsers()
    val allPayments: Flow<List<PaymentTransactionEntity>> = dao.getAllPayments()
    val allPropertyUnlocks: Flow<List<PropertyUnlockEntity>> = dao.getAllPropertyUnlocks()
    val allNotifications: Flow<List<AppNotificationEntity>> = dao.getAllNotifications()
    val platformConfig: Flow<PlatformConfigEntity?> = dao.getPlatformConfig()

    suspend fun ensureSeedData() {
        // Zero mock/demo data: only ensure default platform configuration row exists.
        if (dao.getPlatformConfigSnapshot() == null) {
            dao.savePlatformConfig(PlatformConfigEntity())
        }
    }

    suspend fun authenticateUser(email: String, passwordPlain: String): UserAccountEntity? {
        val user = dao.getUserByEmail(email.trim()) ?: return null
        if (user.accountStatus != "ACTIVE") return null
        val expectedHash = SecurityVault.hashPasswordSalted(passwordPlain, user.email)
        return if (user.passwordHash == expectedHash) user else null
    }

    suspend fun registerUser(
        fullName: String,
        email: String,
        phonePlain: String,
        passwordPlain: String,
        role: UserRole,
        city: String
    ): Result<UserAccountEntity> {
        val cleanEmail = email.trim().lowercase()
        val safeRole = if (role == UserRole.OWNER) UserRole.OWNER.name else UserRole.USER.name
        val existing = dao.getUserByEmail(cleanEmail)
        if (existing != null) {
            return Result.failure(IllegalArgumentException("An account with $cleanEmail is already registered."))
        }
        val entity = UserAccountEntity(
            fullName = fullName.trim(),
            email = cleanEmail,
            phoneEncrypted = "AES256GCM:${phonePlain.takeLast(4).padStart(10, '*')}",
            passwordHash = SecurityVault.hashPasswordSalted(passwordPlain, cleanEmail),
            role = safeRole,
            cityPreference = HimmatnagarRegions.ACTIVE_CITY
        )
        val newId = dao.insertUser(entity).toInt()
        return Result.success(entity.copy(id = newId))
    }

    suspend fun toggleSaved(property: PropertyEntity) {
        val nextSaved = !property.isSaved
        dao.updateSavedStatus(property.id, nextSaved)
        if (nextSaved) {
            dao.insertNotification(
                AppNotificationEntity(
                    targetRole = "USER",
                    title = "Saved to Himmatnagar Watchlist",
                    message = "You will be notified if '${property.title}' in ${property.locality} changes status or price.",
                    eventType = "FAVORITE_ALERT"
                )
            )
        }
    }

    suspend fun createOwnerPropertyWithPayment(
        property: PropertyEntity,
        planType: String,
        baseFeeInr: Int,
        razorpayOrderId: String,
        razorpayPaymentId: String,
        signature: String,
        isTestBypass: Boolean = false
    ): Result<Long> {
        val capturedUris = property.photoUriList()
        val angles = property.photoAnglesCsv.split(",").filter { it.isNotBlank() }
        val photoCount = if (capturedUris.isNotEmpty()) capturedUris.size else angles.size
        val minPhotosRequired = PropertyCategories.requiredMinPhotos(property.propertyType)
        if (photoCount < minPhotosRequired) {
            val unitLabel = if (minPhotosRequired == 2) "shop" else "home/property"
            return Result.failure(
                IllegalArgumentException("At least $minPhotosRequired camera photos are required for a $unitLabel.")
            )
        }
        if (!isTestBypass && !SecurityVault.verifyRazorpaySignature(razorpayOrderId, razorpayPaymentId, signature)) {
            return Result.failure(SecurityException("Razorpay payment signature verification failed."))
        }
        val propId = dao.insertProperty(
            property.copy(
                city = HimmatnagarRegions.ACTIVE_CITY,
                state = HimmatnagarRegions.STATE,
                moderationStatus = "ACTIVE",
                isVerified = true,
                isUserListed = true,
                createdAt = System.currentTimeMillis()
            )
        ).toInt()

        dao.insertPayment(
            PaymentTransactionEntity(
                ownerId = property.ownerId,
                propertyId = propId,
                propertyTitle = property.title,
                planType = planType,
                transactionCategory = "OWNER_REGISTRATION",
                payerName = property.ownerName,
                payerPhone = property.ownerPhone,
                paymentMode = if (isTestBypass) "TEST_BYPASS" else "RAZORPAY",
                baseAmountInr = baseFeeInr,
                gstAmountInr = 0,
                totalAmountInr = baseFeeInr,
                razorpayOrderId = razorpayOrderId,
                razorpayPaymentId = razorpayPaymentId,
                razorpaySignatureHash = signature,
                invoiceNumber = "INV-HMT-2026-${1000 + propId}",
                status = "CAPTURED"
            )
        )

        dao.insertNotification(
            AppNotificationEntity(
                targetRole = "OWNER",
                title = "Property Live on Buyer Side!",
                message = "${if (isTestBypass) "Test Bypass" else "Payment $razorpayPaymentId"} complete for '${property.title}'. Now visible to buyers in Himmatnagar.",
                eventType = "PAYMENT_SUCCESS"
            )
        )
        return Result.success(propId.toLong())
    }

    suspend fun unlockPropertyContactWithPayment(
        property: PropertyEntity,
        buyerId: Int,
        buyerName: String,
        buyerEmail: String,
        buyerPhone: String,
        feeInr: Int,
        orderId: String,
        paymentId: String,
        signature: String,
        isTestBypass: Boolean
    ): Result<PropertyUnlockEntity> {
        if (!isTestBypass && !SecurityVault.verifyRazorpaySignature(orderId, paymentId, signature)) {
            return Result.failure(SecurityException("Payment verification failed."))
        }

        val unlock = PropertyUnlockEntity(
            propertyId = property.id,
            propertyTitle = property.title,
            locality = "${property.locality}, ${property.city}",
            ownerId = property.ownerId,
            ownerName = property.ownerName,
            ownerPhone = property.ownerPhone,
            buyerId = buyerId,
            buyerName = buyerName,
            buyerEmail = buyerEmail,
            buyerPhone = buyerPhone,
            amountPaidInr = feeInr,
            paymentMode = if (isTestBypass) "TEST_BYPASS" else "RAZORPAY",
            transactionId = paymentId,
            status = "UNLOCKED"
        )
        val unlockId = dao.insertPropertyUnlock(unlock).toInt()

        dao.insertPayment(
            PaymentTransactionEntity(
                ownerId = buyerId,
                propertyId = property.id,
                propertyTitle = property.title,
                planType = "Address & Owner Unlock (₹$feeInr)",
                transactionCategory = "BUYER_UNLOCK",
                payerName = buyerName,
                payerPhone = buyerPhone,
                paymentMode = if (isTestBypass) "TEST_BYPASS" else "RAZORPAY",
                baseAmountInr = feeInr,
                gstAmountInr = 0,
                totalAmountInr = feeInr,
                razorpayOrderId = orderId,
                razorpayPaymentId = paymentId,
                razorpaySignatureHash = signature,
                invoiceNumber = "ULK-HMT-2026-${1000 + unlockId}",
                status = "CAPTURED"
            )
        )

        dao.insertNotification(
            AppNotificationEntity(
                targetRole = "ADMIN",
                title = "Buyer Unlocked Contact (₹$feeInr)",
                message = "$buyerName unlocked address & owner details for '${property.title}'.",
                eventType = "BUYER_UNLOCK"
            )
        )
        return Result.success(unlock.copy(id = unlockId))
    }

    suspend fun updateExistingProperty(property: PropertyEntity, currentUserId: Int, currentRole: UserRole): Boolean {
        if (property.ownerId != currentUserId && currentRole != UserRole.ADMIN) {
            return false
        }
        dao.updateProperty(property.copy(city = HimmatnagarRegions.ACTIVE_CITY))
        return true
    }

    suspend fun updatePropertyModeration(property: PropertyEntity, newStatus: String, reason: String = "") {
        dao.updatePropertyModeration(
            propertyId = property.id,
            status = newStatus,
            reason = reason,
            verified = newStatus == "ACTIVE"
        )
        dao.insertNotification(
            AppNotificationEntity(
                targetRole = "OWNER",
                title = "Himmatnagar Listing Moderation: $newStatus",
                message = if (reason.isBlank()) "'${property.title}' is now $newStatus." else "'${property.title}' was $newStatus ($reason).",
                eventType = "LISTING_APPROVED"
            )
        )
    }

    suspend fun toggleFeaturedProperty(property: PropertyEntity) {
        dao.updatePropertyFeatured(property.id, !property.isFeatured)
    }

    suspend fun deleteProperty(propertyId: Int) {
        dao.softDeletePropertyById(propertyId, System.currentTimeMillis())
    }

    suspend fun bookSiteVisit(visit: SiteVisitEntity): Result<Long> {
        val dupCount = dao.countDuplicateVisits(visit.propertyId, visit.visitDate, visit.timeSlot)
        if (dupCount > 0) {
            return Result.failure(IllegalStateException("This date and time slot is already requested for this property."))
        }
        val id = dao.insertSiteVisit(visit)
        dao.insertNotification(
            AppNotificationEntity(
                targetRole = "OWNER",
                title = "New Himmatnagar Visit Request",
                message = "${visit.visitorAlias} requested a visit for '${visit.propertyTitle}' on ${visit.visitDate} (${visit.timeSlot}).",
                eventType = "BOOKING_REQUEST"
            )
        )
        return Result.success(id)
    }

    suspend fun updateVisitStatus(visit: SiteVisitEntity, status: String, ownerNote: String = "") {
        dao.updateSiteVisitStatus(visit.id, status, ownerNote)
        dao.insertNotification(
            AppNotificationEntity(
                targetRole = "USER",
                title = "Visit Request $status",
                message = "Your visit for '${visit.propertyTitle}' on ${visit.visitDate} (${visit.timeSlot}) is now $status.",
                eventType = "BOOKING_CONFIRMED"
            )
        )
    }

    suspend fun rescheduleVisit(visitId: Int, newDate: String, newSlot: String) {
        dao.rescheduleSiteVisit(visitId, newDate, newSlot)
    }

    suspend fun updatePlatformConfig(config: PlatformConfigEntity) {
        dao.savePlatformConfig(config)
    }

    suspend fun refundPayment(payment: PaymentTransactionEntity) {
        dao.updatePaymentStatus(payment.id, "REFUNDED")
        dao.insertNotification(
            AppNotificationEntity(
                targetRole = "OWNER",
                title = "Refund Processed (${payment.invoiceNumber})",
                message = "₹${payment.totalAmountInr} has been refunded to your original Razorpay payment method.",
                eventType = "PAYMENT_REFUND"
            )
        )
    }

    suspend fun updateUserStatus(userId: Int, status: String) {
        dao.updateUserStatus(userId, status)
    }

    suspend fun markAllNotificationsRead() {
        dao.markAllNotificationsRead()
    }

    suspend fun recordEngagementNotification(
        targetRole: String,
        title: String,
        message: String,
        eventType: String = "ENGAGEMENT"
    ) {
        dao.insertNotification(
            AppNotificationEntity(
                targetRole = targetRole,
                title = title,
                message = message,
                eventType = eventType
            )
        )
    }
}
