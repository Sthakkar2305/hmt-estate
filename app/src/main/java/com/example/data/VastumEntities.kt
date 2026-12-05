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
        "Kanknol &Gadhoda Road",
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
    val ownerId: Int = 2,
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
    val bedrooms: Int = 3,
    val bathrooms: Int = 3,
    val priceInLakhs: Double, // For BUY: in Lakhs (100 = 1.00 Cr). For RENT: monthly rent in Lakhs (e.g. 0.25 = ₹25,000/mo)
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
    val photoAnglesCsv: String = "Front View,Interior Living,Master Suite,Exterior Elevation",
    val moderationStatus: String = "ACTIVE", // "PENDING_PAYMENT", "PENDING_APPROVAL", "ACTIVE", "REJECTED", "EXPIRED", "DEACTIVATED"
    val rejectionReason: String = "",
    val isVerified: Boolean = true,
    val isFeatured: Boolean = false,
    val isSaved: Boolean = false,
    val isUserListed: Boolean = false,
    val viewsCount: Int = 128,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun drawableResId(): Int = when (imageKey) {
        "HERO" -> R.drawable.img_hero_vastum_1796299280524
        "VILLA" -> R.drawable.img_prop_villa_1796299282575
        "PENTHOUSE" -> R.drawable.img_prop_penthouse_1796299282920
        else -> R.drawable.img_prop_apartment_1796299280231
    }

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
        return if (listingMode == "RENT") {
            val monthlyRupees = (priceInLakhs * 100000).toInt()
            if (monthlyRupees >= 100000) {
                String.format("₹%.2f L / mo", priceInLakhs)
            } else {
                "₹%,d / mo".format(monthlyRupees)
            }
        } else {
            if (priceInLakhs >= 100.0) {
                String.format("₹%.2f Cr", priceInLakhs / 100.0)
            } else {
                String.format("₹%.1f Lakhs", priceInLakhs)
            }
        }
    }

    fun pricePerSqFt(): String {
        if (listingMode == "RENT" || carpetAreaSqFt <= 0) return "Carpet $carpetAreaSqFt sq.ft"
        val totalRupees = priceInLakhs * 100000.0
        val perSqFt = (totalRupees / carpetAreaSqFt).toInt()
        return "₹%,d / sq.ft".format(perSqFt)
    }

    fun amenitiesList(): List<String> =
        amenitiesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "site_visits")
data class SiteVisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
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
    val standardListingFeeInr: Int = 499,
    val featuredListingFeeInr: Int = 1299,
    val renewalFeeInr: Int = 299,
    val listingValidityDays: Int = 60,
    val promoDiscountPercent: Int = 20,
    val promoCode: String = "HIMMATNAGAR20",
    val vercelBackendUrl: String = com.example.security.EnvConfig.backendBaseUrl,
    val razorpayKeyId: String = com.example.security.EnvConfig.razorpayKeyId
)
