package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.HimmatnagarRegions
import com.example.data.PropertyCategories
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
    fun `verify Himmatnagar exclusive region and Coming Soon Gujarat cities`() = runBlocking {
        val appName = context.getString(R.string.app_name)
        assertEquals("HMT Estate", appName)
        assertEquals("Himmatnagar", HimmatnagarRegions.ACTIVE_CITY)
        assertTrue(HimmatnagarRegions.isCityLive("Himmatnagar"))
        assertFalse(HimmatnagarRegions.isCityLive("Ahmedabad"))
        assertFalse(HimmatnagarRegions.isCityLive("Modasa"))
        assertEquals(9, PropertyCategories.ALL.size)

        repository.ensureSeedData()
        val seededProperties = repository.allProperties.first()
        assertTrue(seededProperties.isNotEmpty())
        assertTrue(seededProperties.all { it.city == "Himmatnagar" })
    }

    @Test
    fun `verify security vault AES GCM encryption and Razorpay signature verification`() {
        val secretJwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.vastum_himmatnagar"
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
    fun `verify 3-photo mandatory rule, Razorpay payment verification, and IDOR guard`() = runBlocking {
        repository.ensureSeedData()
        val sampleProp = VastumRepository.initialIndianProperties().first().copy(
            id = 0,
            ownerId = 2,
            title = "Test Sahakari Jin Showroom",
            photoAnglesCsv = "Front View,Interior View" // Only 2 photos -> must fail
        )
        val orderId = "order_Test100"
        val paymentId = "pay_Test100"
        val validSig = SecurityVault.generateRazorpaySignature(orderId, paymentId)

        val failTwoPhotos = repository.createOwnerPropertyWithPayment(
            property = sampleProp,
            planType = "Standard Listing",
            baseFeeInr = 499,
            razorpayOrderId = orderId,
            razorpayPaymentId = paymentId,
            signature = validSig
        )
        assertTrue(failTwoPhotos.isFailure)

        val validProp = sampleProp.copy(
            photoAnglesCsv = "Front View,Back View,Left Side,Interior View"
        )
        val successResult = repository.createOwnerPropertyWithPayment(
            property = validProp,
            planType = "Standard Listing",
            baseFeeInr = 499,
            razorpayOrderId = orderId,
            razorpayPaymentId = paymentId,
            signature = validSig
        )
        assertTrue(successResult.isSuccess)

        val allProps = repository.allProperties.first()
        val createdProp = allProps.first { it.title == "Test Sahakari Jin Showroom" }
        assertEquals("Himmatnagar", createdProp.city)
        assertEquals("PENDING_APPROVAL", createdProp.moderationStatus)
        val unauthorizedEdit = repository.updateExistingProperty(
            property = createdProp.copy(title = "Hacked Title"),
            currentUserId = 1,
            currentRole = UserRole.USER
        )
        assertFalse(unauthorizedEdit)
    }

    @Test
    fun `verify duplicate booking prevention and authentication role separation`() = runBlocking {
        repository.ensureSeedData()
        val ownerAuth = repository.authenticateUser("rajesh.owner@vastum.in", "Vastum@123")
        assertNotNull(ownerAuth)
        assertEquals("OWNER", ownerAuth?.role)

        val visit = SiteVisitEntity(
            propertyId = 1,
            ownerId = 2,
            customerId = 1,
            propertyTitle = "4 BHK Royal Duplex Bungalow in Mahavirnagar",
            localityAndCity = "Mahavirnagar, Himmatnagar",
            visitorAlias = "Aarav • Verified Buyer #101",
            visitDate = "12/12/2026 (Sat)",
            timeSlot = "10:00 AM - 11:30 AM",
            visitMode = "In-Person Guided Visit",
            notes = "Site inspection"
        )
        val firstBooking = repository.bookSiteVisit(visit)
        assertTrue(firstBooking.isSuccess)

        val duplicateBooking = repository.bookSiteVisit(visit)
        assertTrue(duplicateBooking.isFailure)
    }
}
