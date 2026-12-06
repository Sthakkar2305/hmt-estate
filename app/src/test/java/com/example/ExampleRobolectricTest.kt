package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.HimmatnagarRegions
import com.example.data.PropertyCategories
import com.example.data.PropertyEntity
import com.example.data.SiteVisitEntity
import com.example.data.UserRole
import com.example.data.VastumDatabase
import com.example.data.VastumRepository
import com.example.security.SecurityVault
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: VastumDatabase
    private lateinit var repository: VastumRepository
    private lateinit var securityVault: SecurityVault

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, VastumDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = VastumRepository(db.vastumDao())
        securityVault = SecurityVault(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `verify Himmatnagar exclusive region and zero mock data seeded on startup`() = runBlocking {
        val appName = context.getString(R.string.app_name)
        assertEquals("HMT Estate", appName)
        assertEquals("Himmatnagar", HimmatnagarRegions.ACTIVE_CITY)
        assertTrue(HimmatnagarRegions.isCityLive("Himmatnagar"))
        assertFalse(HimmatnagarRegions.isCityLive("Ahmedabad"))
        assertFalse(HimmatnagarRegions.isCityLive("Modasa"))
        assertEquals(9, PropertyCategories.ALL.size)

        repository.ensureSeedData()
        assertTrue(repository.allProperties.first().isEmpty())
        assertTrue(repository.allUsers.first().isEmpty())
        assertTrue(repository.allPayments.first().isEmpty())
    }

    @Test
    fun `verify security vault AES GCM encryption and Razorpay signature verification`() {
        val secretJwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.hmtestate_himmatnagar"
        val cipherText = securityVault.encryptText(secretJwt)
        val decrypted = securityVault.decryptText(cipherText)
        assertEquals(secretJwt, decrypted)

        val orderId = "order_HmtGJ99812"
        val paymentId = "pay_HmtGJ44190"
        val validSig = SecurityVault.generateRazorpaySignature(orderId, paymentId)
        assertTrue(SecurityVault.verifyRazorpaySignature(orderId, paymentId, validSig))
        assertFalse(SecurityVault.verifyRazorpaySignature(orderId, paymentId, "forged_signature_123"))
    }

    @Test
    fun `verify camera photo validation, 0 bathroom shop, rupee formatting, and IDOR guard`() = runBlocking {
        repository.ensureSeedData()
        val baseShop = PropertyEntity(
            ownerId = 2,
            ownerName = "Test Owner",
            ownerPhone = "+91 90000 00001",
            ownerEmail = "owner@example.com",
            title = "Sahakari Jin Ground Floor Shop",
            projectTitle = "Sahakari Plaza",
            builderName = "Test Owner",
            city = "Himmatnagar",
            locality = "Sahakari Jin",
            fullAddress = "Shop 12, Sahakari Jin Road",
            pinCode = "383001",
            latitude = 23.5969,
            longitude = 72.9698,
            listingMode = "BUY",
            propertyType = "Shops",
            bhkConfig = "Shops",
            bedrooms = 0,
            bathrooms = 0,
            priceInLakhs = 35.0,
            carpetAreaSqFt = 450,
            superBuiltUpSqFt = 540,
            facingDirection = "East",
            isVaastuCompliant = true,
            reraId = "",
            possessionStatus = "Ready to Move",
            floorInfo = "Ground Floor",
            furnishingStatus = "Unfurnished",
            parkingCount = 1,
            maintenancePerMonth = 500,
            amenitiesCsv = "Parking",
            highlights = "Corner shop on main road",
            landmarkDistance = "Sahakari Jin Circle",
            imageKey = "commercial",
            photoUrisCsv = "file:///tmp/cam_1.jpg",
            photoAnglesCsv = "Camera Photo 1"
        )
        val orderId = "order_Test100"
        val paymentId = "pay_Test100"
        val validSig = SecurityVault.generateRazorpaySignature(orderId, paymentId)

        // Shops require at least 2 photos -> 1 photo must fail
        val failOnePhoto = repository.createOwnerPropertyWithPayment(
            property = baseShop,
            planType = "Owner Registration",
            baseFeeInr = 1500,
            razorpayOrderId = orderId,
            razorpayPaymentId = paymentId,
            signature = validSig
        )
        assertTrue(failOnePhoto.isFailure)

        val validShop = baseShop.copy(
            photoUrisCsv = "file:///tmp/cam_1.jpg,file:///tmp/cam_2.jpg",
            photoAnglesCsv = "Camera Photo 1,Camera Photo 2"
        )
        val successResult = repository.createOwnerPropertyWithPayment(
            property = validShop,
            planType = "Owner Registration",
            baseFeeInr = 1500,
            razorpayOrderId = orderId,
            razorpayPaymentId = paymentId,
            signature = validSig
        )
        assertTrue(successResult.isSuccess)

        val allProps = repository.allProperties.first()
        val createdProp = allProps.first { it.title == "Sahakari Jin Ground Floor Shop" }
        assertEquals("Himmatnagar", createdProp.city)
        assertEquals(0, createdProp.bathrooms)
        assertEquals("ACTIVE", createdProp.moderationStatus)
        assertFalse(createdProp.formattedPrice().contains("Lakh", ignoreCase = true))

        val unauthorizedEdit = repository.updateExistingProperty(
            property = createdProp.copy(title = "Hacked Title"),
            currentUserId = 1,
            currentRole = UserRole.USER
        )
        assertFalse(unauthorizedEdit)
    }

    @Test
    fun `verify registration, authentication, and duplicate booking prevention`() = runBlocking {
        repository.ensureSeedData()
        val regResult = repository.registerUser(
            fullName = "Test Owner",
            email = "test.owner@example.com",
            phonePlain = "+91 90000 00002",
            passwordPlain = "StrongPassword123",
            role = UserRole.OWNER,
            city = "Himmatnagar"
        )
        assertTrue(regResult.isSuccess)

        val ownerAuth = repository.authenticateUser("test.owner@example.com", "StrongPassword123")
        assertNotNull(ownerAuth)
        assertEquals("OWNER", ownerAuth?.role)

        val visit = SiteVisitEntity(
            propertyId = 1,
            ownerId = 2,
            customerId = 1,
            propertyTitle = "Sahakari Jin Ground Floor Shop",
            localityAndCity = "Sahakari Jin, Himmatnagar",
            visitorAlias = "Buyer • Verified #101",
            visitDate = "Tomorrow",
            timeSlot = "10:00 AM - 11:30 AM",
            visitMode = "In-Person Visit",
            notes = "Site inspection"
        )
        val firstBooking = repository.bookSiteVisit(visit)
        assertTrue(firstBooking.isSuccess)

        val duplicateBooking = repository.bookSiteVisit(visit)
        assertTrue(duplicateBooking.isFailure)
    }

    @Test
    fun `verify encrypted portal session separation and cute notification templates`() {
        securityVault.clearSession()
        assertFalse(securityVault.hasActiveSession())

        securityVault.saveUserSession(
            userId = 42,
            fullName = "Patel Builders",
            email = "seller@hmtestate.in",
            role = UserRole.OWNER.name,
            accessToken = "tok_access_seller",
            refreshToken = "tok_refresh_seller"
        )
        assertTrue(securityVault.hasActiveSession())
        assertEquals(42, securityVault.getSavedUserId())
        assertEquals("Patel Builders", securityVault.getSavedUserName())
        assertEquals("seller@hmtestate.in", securityVault.getSavedUserEmail())
        assertEquals(UserRole.OWNER.name, securityVault.getSavedRole())

        val buyerAlert = com.example.notifications.EngagementNotificationManager.nextCuteTemplate(
            context,
            UserRole.USER
        )
        val sellerAlert = com.example.notifications.EngagementNotificationManager.nextCuteTemplate(
            context,
            UserRole.OWNER
        )
        assertTrue(buyerAlert.title.isNotBlank())
        assertTrue(sellerAlert.title.isNotBlank())
        assertFalse(buyerAlert.title == sellerAlert.title)

        securityVault.clearSession()
        assertFalse(securityVault.hasActiveSession())
    }

    @Test
    fun `verify Phase 5 fail-closed Keystore vault and Root CA pinning guard`() {
        // Unencrypted Base64 or malformed payload MUST fail closed (empty string), never decode raw Base64
        val forgedBase64 = java.util.Base64.getEncoder().encodeToString("forged_admin_token".toByteArray())
        assertEquals("", securityVault.decryptText(forgedBase64))
        assertEquals("", securityVault.decryptText("invalid_iv:invalid_cipher_tag"))

        // Valid AES-256-GCM round-trip for session + remote UUID + FCM token
        securityVault.saveUserSession(
            userId = 77,
            fullName = "Sabarkantha Owner",
            email = "owner77@hmtestate.in",
            role = UserRole.OWNER.name,
            accessToken = "jwt_access_phase5",
            refreshToken = "jwt_refresh_phase5",
            remoteUserUuid = "550e8400-e29b-41d4-a716-446655440000"
        )
        securityVault.saveFcmDeviceToken("fcm_token_himmatnagar_device_01")

        assertEquals("jwt_access_phase5", securityVault.getAccessToken())
        assertEquals("jwt_refresh_phase5", securityVault.getRefreshToken())
        assertEquals("550e8400-e29b-41d4-a716-446655440000", securityVault.getSavedRemoteUserUuid())
        assertEquals("fcm_token_himmatnagar_device_01", securityVault.getSavedFcmDeviceToken())

        // Verify OkHttp client builds cleanly both for default Vercel hosts and custom Root-CA pinned hosts
        val defaultClient = com.example.security.VastumApiService.createSecureHttpClient(securityVault)
        assertNotNull(defaultClient)
        val pinnedClient = com.example.security.VastumApiService.createSecureHttpClient(
            securityVault = securityVault,
            enableRootCaPinningForHost = "api.hmtestate.in"
        )
        assertNotNull(pinnedClient)
    }

    @Test
    fun `verify Phase 5 soft-delete synchronization and PostgreSQL source-of-truth reconciliation`() = runBlocking {
        val propA = PropertyEntity(
            remoteId = "uuid-prop-keep",
            ownerId = 2,
            ownerName = "Owner A",
            ownerPhone = "+91 98765 00001",
            ownerEmail = "a@hmtestate.in",
            title = "Mahavirnagar 3 BHK Flat",
            projectTitle = "Mahavir Heights",
            builderName = "Owner A",
            city = "Himmatnagar",
            locality = "Mahavirnagar",
            fullAddress = "Near Civil Circle, Mahavirnagar",
            pinCode = "383001",
            latitude = 23.5980,
            longitude = 72.9630,
            listingMode = "BUY",
            propertyType = "Flats",
            bhkConfig = "3 BHK",
            bedrooms = 3,
            bathrooms = 3,
            priceInLakhs = 45.0,
            carpetAreaSqFt = 1350,
            superBuiltUpSqFt = 1600,
            facingDirection = "East",
            isVaastuCompliant = true,
            reraId = "",
            possessionStatus = "Ready to Move",
            floorInfo = "3rd of 5 Floors",
            furnishingStatus = "Semi-Furnished",
            parkingCount = 1,
            maintenancePerMonth = 1200,
            amenitiesCsv = "Parking,Lift",
            highlights = "Prime Mahavirnagar flat",
            landmarkDistance = "Civil Circle",
            imageKey = "apartment",
            photoUrisCsv = "file:///tmp/a1.jpg,file:///tmp/a2.jpg,file:///tmp/a3.jpg,file:///tmp/a4.jpg",
            photoAnglesCsv = "Front,Hall,Kitchen,Bedroom"
        )
        val propB = propA.copy(
            remoteId = "uuid-prop-deleted-on-server",
            title = "Motipura Commercial Office"
        )
        db.vastumDao().insertProperty(propA)
        db.vastumDao().insertProperty(propB)
        assertEquals(2, repository.allProperties.first().size)

        // Reconcile against PostgreSQL snapshot where only uuid-prop-keep remains active
        val syncEngine = com.example.data.PrismaCloudSyncEngine(db.vastumDao(), securityVault)
        syncEngine.reconcileSoftDeletedRemoteProperties(
            activeRemoteIds = setOf("uuid-prop-keep"),
            explicitDeletedRemoteIds = setOf("uuid-prop-deleted-on-server")
        )

        val activeAfterReconcile = repository.allProperties.first()
        assertEquals(1, activeAfterReconcile.size)
        assertEquals("uuid-prop-keep", activeAfterReconcile.first().remoteId)

        // Snapshot still holds the soft-deleted row with non-null deletedAt timestamp
        val rawSnapshot = db.vastumDao().getAllPropertiesSnapshot()
        val softDeletedRow = rawSnapshot.first { it.remoteId == "uuid-prop-deleted-on-server" }
        assertNotNull(softDeletedRow.deletedAt)
    }

    @Test
    fun `verify Phase 5 FCM push payload parsing and Room notification persistence`() = runBlocking {
        val extras = android.os.Bundle().apply {
            putString("title", "Site Visit Confirmed in Mahavirnagar")
            putString("body", "Your 10:30 AM visit for Mahavir Heights is confirmed by the owner.")
            putString("eventType", "BOOKING_CONFIRMED")
            putString("targetRole", "USER")
        }
        val parsed = com.example.notifications.EngagementNotificationManager.parseFcmPayloadExtras(extras)
        assertNotNull(parsed)
        assertEquals("Site Visit Confirmed in Mahavirnagar", parsed?.title)
        assertEquals("BOOKING_CONFIRMED", parsed?.eventType)

        com.example.notifications.EngagementNotificationManager.postTransactionalPushNotification(
            context = context,
            title = parsed!!.title,
            message = parsed.message,
            eventType = parsed.eventType
        )
        db.vastumDao().insertNotification(
            com.example.data.AppNotificationEntity(
                targetRole = parsed.targetRole,
                title = parsed.title,
                message = parsed.message,
                eventType = parsed.eventType
            )
        )
        val savedNotifs = db.vastumDao().getAllNotifications().first()
        assertEquals(1, savedNotifs.size)
        assertEquals("Site Visit Confirmed in Mahavirnagar", savedNotifs.first().title)
    }
}

