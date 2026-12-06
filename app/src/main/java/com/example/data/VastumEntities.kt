package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.R

enum class UserRole(val label: String) {
    USER("Buyer / Tenant"),
    OWNER("Property Owner"),
    ADMIN("Platform Admin")
}

object HimmatnagarRegions {
    const val ACTIVE_CITY = "Himmatnagar"
    const val DISTRICT = "Sabarkantha"
    const val STATE = "Gujarat"

    val HIMMATNAGAR_LOCALITIES = listOf(
        "All Himmatnagar Areas",
        "Mahavirnagar",
        "Mehtapura",
        "Sahakari Jin",
        "Motipura",
        "Vijapur Road",
        "Shamlaji Highway (NH-48)",
        "Idar Road",
        "Berna Road",
        "Kanknol & Gadhoda Road",
        "Civil Circle & Tower Chowk",
        "GIDC Himmatnagar"
    )

    val COMING_SOON_GUJARAT_CITIES = listOf(
        "Ahmedabad",
        "Gandhinagar",
        "Modasa",
        "Idar",
        "Mehsana",
        "Palanpur",
        "Vadodara",
        "Surat",
        "Rajkot"
    )

    val ALL_SELECTABLE_CITIES = listOf(ACTIVE_CITY) + COMING_SOON_GUJARAT_CITIES

    fun isCityLive(city: String): Boolean =
        city.equals(ACTIVE_CITY, ignoreCase = true)
}

object PropertyCategories {
    val ALL = listOf(
        "Residential homes",
        "Apartments and flats",
        "Shops",
        "Commercial spaces",
        "Offices",
        "Showrooms",
        "Industrial properties",
        "Plots and land",
        "Other properties"
    )

    fun requiresBedrooms(category: String): Boolean {
        return category == "Residential homes" || category == "Apartments and flats"
    }

    fun isPlotOrLand(category: String): Boolean {
        return category == "Plots and land"
    }

    fun requiredMinPhotos(category: String): Int {
        return if (category.equals("Shops", ignoreCase = true)) 2 else 3
    }
}

@Entity(tableName = "users")
data class UserAccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val fullName: String,
    val email: String,
    val phoneEncrypted: String,
    val passwordHash: String,
    val role: String, // "USER", "OWNER", "ADMIN"
    val isEmailVerified: Boolean = true,
    val accountStatus: String = "ACTIVE", // "ACTIVE", "SUSPENDED"
    val cityPreference: String = HimmatnagarRegions.ACTIVE_CITY,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "properties")
data class PropertyEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val remoteId: String = "",
    val ownerId: Int = 2,
    val ownerName: String = "",
    val ownerPhone: String = "",
    val ownerEmail: String = "",
    val title: String,
    val projectTitle: String,
    val builderName: String,
    val state: String = "Gujarat",
    val city: String = HimmatnagarRegions.ACTIVE_CITY,
    val locality: String,
    val fullAddress: String = "",
    val pinCode: String = "383001",
    val latitude: Double = 23.5969,
    val longitude: Double = 72.9698,
    val listingMode: String, // "BUY" (For Sale) or "RENT" (For Rent)
    val propertyType: String, // One of PropertyCategories.ALL
    val bhkConfig: String,
    val bedrooms: Int = 0,
    val bathrooms: Int = 0,
    val priceInLakhs: Double, // Internal numeric storage = rupees / 100000.0
    val securityDepositLakhs: Double = 0.0,
    val isNegotiable: Boolean = true,
    val carpetAreaSqFt: Int,
    val superBuiltUpSqFt: Int,
    val facingDirection: String,
    val isVaastuCompliant: Boolean,
    val reraId: String,
    val possessionStatus: String,
    val floorInfo: String,
    val furnishingStatus: String, // "Unfurnished", "Semi-Furnished", "Fully Furnished"
    val parkingCount: Int,
    val maintenancePerMonth: Int,
    val amenitiesCsv: String,
    val highlights: String,
    val landmarkDistance: String,
    val imageKey: String, // "HERO", "APARTMENT", "VILLA", "PENTHOUSE"
    val photoUrisCsv: String = "",
    val photoAnglesCsv: String = "",
    val moderationStatus: String = "ACTIVE", // "PENDING_PAYMENT", "PENDING_APPROVAL", "ACTIVE", "REJECTED", "EXPIRED", "DEACTIVATED"
    val rejectionReason: String = "",
    val isVerified: Boolean = true,
    val isFeatured: Boolean = false,
    val isSaved: Boolean = false,
    val isUserListed: Boolean = false,
    val viewsCount: Int = 0,
    val deletedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun drawableResId(): Int = when (imageKey) {
        "HERO" -> R.drawable.img_hero_vastum_1796299280524
        "VILLA" -> R.drawable.img_prop_villa_1796299282575
        "PENTHOUSE" -> R.drawable.img_prop_penthouse_1796299282920
        else -> R.drawable.img_prop_apartment_1796299280231
    }

    fun photoUriList(): List<String> =
        photoUrisCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun totalPhotoCount(): Int {
        val captured = photoUriList().size
        return if (captured > 0) captured else galleryDrawables().size
    }

    fun priceInRupees(): Long = kotlin.math.round(priceInLakhs * 100000.0).toLong().coerceAtLeast(0L)

    fun securityDepositInRupees(): Long = kotlin.math.round(securityDepositLakhs * 100000.0).toLong().coerceAtLeast(0L)

    fun galleryDrawables(): List<Pair<String, Int>> {
        val angles = photoAnglesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val pool = listOf(
            drawableResId(),
            R.drawable.img_prop_apartment_1796299280231,
            R.drawable.img_prop_villa_1796299282575,
            R.drawable.img_prop_penthouse_1796299282920,
            R.drawable.img_hero_vastum_1796299280524
        ).distinct()
        return angles.mapIndexed { index, label ->
            label to pool[index % pool.size]
        }.ifEmpty {
            listOf(
                "Front View" to drawableResId(),
                "Interior View" to R.drawable.img_prop_apartment_1796299280231,
                "Courtyard & Amenities" to R.drawable.img_hero_vastum_1796299280524
            )
        }
    }

    fun formattedPrice(): String {
        val rupees = priceInRupees()
        val formatted = formatIndianRupees(rupees)
        return if (listingMode == "RENT") "$formatted / mo" else formatted
    }

    fun pricePerSqFt(): String {
        if (listingMode == "RENT" || carpetAreaSqFt <= 0) return "Carpet $carpetAreaSqFt sq.ft"
        val perSqFt = priceInRupees() / carpetAreaSqFt
        return "${formatIndianRupees(perSqFt)} / sq.ft"
    }

    fun amenitiesList(): List<String> =
        amenitiesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

fun formatIndianRupees(amountInr: Long): String {
    val safeAmount = amountInr.coerceAtLeast(0L)
    val raw = safeAmount.toString()
    if (raw.length <= 3) return "₹$raw"
    val lastThree = raw.takeLast(3)
    val rest = raw.dropLast(3)
    val groupedRest = StringBuilder()
    var count = 0
    for (i in rest.length - 1 downTo 0) {
        groupedRest.append(rest[i])
        count++
        if (count == 2 && i > 0) {
            groupedRest.append(',')
            count = 0
        }
    }
    return "₹${groupedRest.reverse()},$lastThree"
}

@Entity(tableName = "site_visits")
data class SiteVisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val remoteId: String = "",
    val propertyId: Int,
    val ownerId: Int = 2,
    val customerId: Int = 1,
    val propertyTitle: String,
    val localityAndCity: String,
    val visitorAlias: String,
    val visitDate: String,
    val timeSlot: String,
    val visitMode: String,
    val notes: String,
    val ownerResponseNote: String = "",
    val status: String = "Pending",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "payments")
data class PaymentTransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val ownerId: Int,
    val propertyId: Int,
    val propertyTitle: String,
    val planType: String,
    val transactionCategory: String = "OWNER_REGISTRATION", // "OWNER_REGISTRATION" (₹1500) or "BUYER_UNLOCK" (₹89)
    val payerName: String = "",
    val payerPhone: String = "",
    val paymentMode: String = "RAZORPAY", // "RAZORPAY" or "TEST_BYPASS"
    val baseAmountInr: Int,
    val gstAmountInr: Int,
    val totalAmountInr: Int,
    val razorpayOrderId: String,
    val razorpayPaymentId: String,
    val razorpaySignatureHash: String,
    val invoiceNumber: String,
    val status: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "property_unlocks")
data class PropertyUnlockEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val remoteId: String = "",
    val propertyId: Int,
    val propertyTitle: String,
    val locality: String,
    val ownerId: Int,
    val ownerName: String,
    val ownerPhone: String,
    val buyerId: Int,
    val buyerName: String,
    val buyerEmail: String,
    val buyerPhone: String,
    val amountPaidInr: Int = 89,
    val paymentMode: String = "TEST_BYPASS",
    val transactionId: String,
    val status: String = "UNLOCKED",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "notifications")
data class AppNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val targetRole: String,
    val title: String,
    val message: String,
    val eventType: String,
    val isRead: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "platform_config")
data class PlatformConfigEntity(
    @PrimaryKey val id: Int = 1,
    val standardListingFeeInr: Int = 1500,
    val featuredListingFeeInr: Int = 1500,
    val buyerUnlockFeeInr: Int = 89,
    val renewalFeeInr: Int = 500,
    val listingValidityDays: Int = 60,
    val promoDiscountPercent: Int = 0,
    val promoCode: String = "HIMMATNAGAR20",
    val testingBypassEnabled: Boolean = true,
    val vercelBackendUrl: String = com.example.security.EnvConfig.backendBaseUrl,
    val razorpayKeyId: String = com.example.security.EnvConfig.razorpayKeyId
)
