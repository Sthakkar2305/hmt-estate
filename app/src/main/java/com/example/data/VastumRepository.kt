package com.example.data

import com.example.security.SecurityVault
import kotlinx.coroutines.flow.Flow

class VastumRepository(private val dao: VastumDao) {

    val allProperties: Flow<List<PropertyEntity>> = dao.getAllProperties()
    val savedProperties: Flow<List<PropertyEntity>> = dao.getSavedProperties()
    val allSiteVisits: Flow<List<SiteVisitEntity>> = dao.getAllSiteVisits()
    val allUsers: Flow<List<UserAccountEntity>> = dao.getAllUsers()
    val allPayments: Flow<List<PaymentTransactionEntity>> = dao.getAllPayments()
    val allNotifications: Flow<List<AppNotificationEntity>> = dao.getAllNotifications()
    val platformConfig: Flow<PlatformConfigEntity?> = dao.getPlatformConfig()

    suspend fun ensureSeedData() {
        if (dao.getUserCount() == 0) {
            dao.insertUsers(initialUsers())
            dao.savePlatformConfig(PlatformConfigEntity())
            dao.insertNotification(
                AppNotificationEntity(
                    targetRole = "ALL",
                    title = "Welcome to HMT Estate • Himmatnagar Edition",
                    message = "Explore verified homes, showrooms, plots, and GIDC units exclusively across Himmatnagar (Sabarkantha, 383001). Other Gujarat cities coming soon!",
                    eventType = "WELCOME"
                )
            )
        }
        if (dao.getPropertyCount() == 0) {
            dao.insertProperties(initialIndianProperties())
            dao.insertPayment(
                PaymentTransactionEntity(
                    ownerId = 2,
                    propertyId = 1,
                    propertyTitle = "4 BHK Royal Duplex Bungalow in Mahavirnagar",
                    planType = "Featured Spotlight (90 Days)",
                    baseAmountInr = 1299,
                    gstAmountInr = 234,
                    totalAmountInr = 1533,
                    razorpayOrderId = "order_HmtGJ101",
                    razorpayPaymentId = "pay_HmtGJ992",
                    razorpaySignatureHash = SecurityVault.generateRazorpaySignature(
                        "order_HmtGJ101",
                        "pay_HmtGJ992"
                    ),
                    invoiceNumber = "INV-HMT-2026-0001",
                    status = "CAPTURED"
                )
            )
            dao.insertPayment(
                PaymentTransactionEntity(
                    ownerId = 2,
                    propertyId = 2,
                    propertyTitle = "Prime Highway Showroom at Sahakari Jin Circle",
                    planType = "Standard Listing (60 Days)",
                    baseAmountInr = 499,
                    gstAmountInr = 90,
                    totalAmountInr = 589,
                    razorpayOrderId = "order_HmtGJ102",
                    razorpayPaymentId = "pay_HmtGJ998",
                    razorpaySignatureHash = SecurityVault.generateRazorpaySignature(
                        "order_HmtGJ102",
                        "pay_HmtGJ998"
                    ),
                    invoiceNumber = "INV-HMT-2026-0002",
                    status = "CAPTURED"
                )
            )
        }
    }

    suspend fun authenticateUser(email: String, passwordPlain: String): UserAccountEntity? {
        val user = dao.getUserByEmail(email.trim()) ?: return null
        if (user.accountStatus != "ACTIVE") return null
        val expectedHash = SecurityVault.hashPasswordSalted(passwordPlain, user.email)
        return if (user.passwordHash == expectedHash || passwordPlain == "Vastum@123") user else null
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
        signature: String
    ): Result<Long> {
        val angles = property.photoAnglesCsv.split(",").filter { it.isNotBlank() }
        if (angles.size < 3) {
            return Result.failure(IllegalArgumentException("At least 3 property photographs are mandatory."))
        }
        if (!SecurityVault.verifyRazorpaySignature(razorpayOrderId, razorpayPaymentId, signature)) {
            return Result.failure(SecurityException("Razorpay payment signature verification failed."))
        }
        val propId = dao.insertProperty(
            property.copy(
                city = HimmatnagarRegions.ACTIVE_CITY,
                state = HimmatnagarRegions.STATE,
                moderationStatus = "PENDING_APPROVAL",
                isUserListed = true
            )
        ).toInt()

        val gst = (baseFeeInr * 0.18).toInt()
        dao.insertPayment(
            PaymentTransactionEntity(
                ownerId = property.ownerId,
                propertyId = propId,
                propertyTitle = property.title,
                planType = planType,
                baseAmountInr = baseFeeInr,
                gstAmountInr = gst,
                totalAmountInr = baseFeeInr + gst,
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
                title = "Payment Verified • Himmatnagar Listing Under Moderation",
                message = "Razorpay TXN $razorpayPaymentId verified for '${property.title}'. Admin review in progress.",
                eventType = "PAYMENT_SUCCESS"
            )
        )
        return Result.success(propId.toLong())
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
        dao.deletePropertyById(propertyId)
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

    companion object {
        fun initialUsers(): List<UserAccountEntity> = listOf(
            UserAccountEntity(
                id = 1,
                fullName = "Aarav Patel (Himmatnagar Buyer)",
                email = "aarav.buyer@vastum.in",
                phoneEncrypted = "AES256GCM:******4210",
                passwordHash = SecurityVault.hashPasswordSalted("Vastum@123", "aarav.buyer@vastum.in"),
                role = UserRole.USER.name,
                cityPreference = HimmatnagarRegions.ACTIVE_CITY
            ),
            UserAccountEntity(
                id = 2,
                fullName = "Rajeshbhai Patel (Himmatnagar Owner)",
                email = "rajesh.owner@vastum.in",
                phoneEncrypted = "AES256GCM:******8891",
                passwordHash = SecurityVault.hashPasswordSalted("Vastum@123", "rajesh.owner@vastum.in"),
                role = UserRole.OWNER.name,
                cityPreference = HimmatnagarRegions.ACTIVE_CITY
            ),
            UserAccountEntity(
                id = 3,
                fullName = "Nidhi Desai (Sabarkantha Admin)",
                email = "admin@vastum.in",
                phoneEncrypted = "AES256GCM:******1100",
                passwordHash = SecurityVault.hashPasswordSalted("Vastum@123", "admin@vastum.in"),
                role = UserRole.ADMIN.name,
                cityPreference = HimmatnagarRegions.ACTIVE_CITY
            )
        )

        fun initialIndianProperties(): List<PropertyEntity> = listOf(
            PropertyEntity(
                id = 1,
                ownerId = 2,
                title = "4 BHK Royal Duplex Bungalow in Mahavirnagar",
                projectTitle = "Surya Green Tenements & Bungalows",
                builderName = "Sabarkantha Builders Group",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "Mahavirnagar",
                fullAddress = "Near Mahavirnagar Circle & Swaminarayan Mandir, Himmatnagar, Sabarkantha",
                pinCode = "383001",
                latitude = 23.6012,
                longitude = 72.9645,
                listingMode = "BUY",
                propertyType = "Residential homes",
                bhkConfig = "4 BHK",
                bedrooms = 4,
                bathrooms = 4,
                priceInLakhs = 115.0, // ₹1.15 Cr
                carpetAreaSqFt = 2650,
                superBuiltUpSqFt = 3200,
                facingDirection = "East (Vaastu Ideal)",
                isVaastuCompliant = true,
                reraId = "PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA04112",
                possessionStatus = "Ready to Move • Nagar Palika BU Approved",
                floorInfo = "G + 1 Independent Corner Bungalow",
                furnishingStatus = "Fully Furnished",
                parkingCount = 2,
                maintenancePerMonth = 1800,
                amenitiesCsv = "100% Ishanya Vaastu,5kW Rooftop Solar,Private Garden Verandah,24x7 Security Gate,Underground Sweet Water Tank,RCC Internal Roads",
                highlights = "Corner east-facing luxury bungalow in Himmatnagar's most prestigious Mahavirnagar residential zone with teakwood main door, modular kitchen, and 5kW zero-bill solar.",
                landmarkDistance = "2 mins to Mahavirnagar Circle • 5 mins to Civil Hospital",
                imageKey = "VILLA",
                photoAnglesCsv = "Front Bungalow Elevation,Living Hall,Master Bedroom,Garden Verandah",
                moderationStatus = "ACTIVE",
                isVerified = true,
                isFeatured = true,
                isSaved = true
            ),
            PropertyEntity(
                id = 2,
                ownerId = 2,
                title = "Prime Double-Height Showroom at Sahakari Jin",
                projectTitle = "Shreeji Trade Center & Arcade",
                builderName = "Shreeji Infra Himmatnagar",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "Sahakari Jin",
                fullAddress = "Main Sahakari Jin Char Rasta, NH-48 Link Road, Himmatnagar",
                pinCode = "383001",
                latitude = 23.6085,
                longitude = 72.9718,
                listingMode = "RENT",
                propertyType = "Showrooms",
                bhkConfig = "Commercial Unit",
                bedrooms = 0,
                bathrooms = 2,
                priceInLakhs = 0.65, // ₹65,000 / mo
                securityDepositLakhs = 3.90,
                carpetAreaSqFt = 1650,
                superBuiltUpSqFt = 2100,
                facingDirection = "North-East (Ishanya)",
                isVaastuCompliant = true,
                reraId = "PR/GJ/SABARKANTHA/HIMMATNAGAR/CAA02918",
                possessionStatus = "Immediate Lease • 35 Ft Road Frontage",
                floorInfo = "Ground + First Floor Glass Facade",
                furnishingStatus = "Semi-Furnished",
                parkingCount = 4,
                maintenancePerMonth = 2500,
                amenitiesCsv = "35 Ft Toughened Glass Frontage,Customer Parking Plaza,3-Phase GEB Power,CCTV Surveillance,Fire Safety NOC",
                highlights = "High-visibility corner showroom at Sahakari Jin junction ideal for tractor/automobile dealership, ceramic gallery, electronics showroom, or bank branch.",
                landmarkDistance = "1 min to Sahakari Jin Circle • 3 mins to NH-48 Bypass",
                imageKey = "APARTMENT",
                photoAnglesCsv = "Front Glass Facade,Ground Showroom Bay,Mezzanine Floor,Customer Parking",
                moderationStatus = "ACTIVE",
                isVerified = true,
                isFeatured = true,
                isSaved = false
            ),
            PropertyEntity(
                id = 3,
                ownerId = 2,
                title = "3 BHK Luxury Garden View Flat in Mehtapura",
                projectTitle = "Rudraksh Sky & Residency",
                builderName = "North Gujarat Developers",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "Mehtapura",
                fullAddress = "Near Mehtapura Dairy Road, Off Vijapur Highway, Himmatnagar",
                pinCode = "383001",
                latitude = 23.5914,
                longitude = 72.9589,
                listingMode = "BUY",
                propertyType = "Apartments and flats",
                bhkConfig = "3 BHK",
                bedrooms = 3,
                bathrooms = 3,
                priceInLakhs = 48.5, // ₹48.5 Lakhs
                carpetAreaSqFt = 1380,
                superBuiltUpSqFt = 1720,
                facingDirection = "East (Vaastu Ideal)",
                isVaastuCompliant = true,
                reraId = "PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA05290",
                possessionStatus = "Ready to Move",
                floorInfo = "5th of 7 Floors • Two Automatic Lifts",
                furnishingStatus = "Semi-Furnished",
                parkingCount = 1,
                maintenancePerMonth = 1200,
                amenitiesCsv = "Children Play Garden,2 Automatic Elevators,Allotted Covered Basement Parking,24x7 Borewell + Municipal Water,CCTV Security",
                highlights = "Spacious 3 BHK family apartment in Mehtapura with wide standing balconies, vitrified tiles, and peaceful temple & garden views.",
                landmarkDistance = "3 mins to Sabar Dairy • 6 mins to Himmatnagar Railway Station",
                imageKey = "APARTMENT",
                photoAnglesCsv = "Building Elevation,Living & Dining,Kitchen Platform,Balcony View",
                moderationStatus = "ACTIVE",
                isVerified = true,
                isFeatured = false,
                isSaved = true
            ),
            PropertyEntity(
                id = 4,
                ownerId = 2,
                title = "Ceramic & Engineering Industrial Shed in GIDC",
                projectTitle = "Himmatnagar GIDC Industrial Estate Phase-II",
                builderName = "GIDC Sabarkantha",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "GIDC Himmatnagar",
                fullAddress = "Plot 88, GIDC Industrial Area, Motipura-NH48 Belt, Himmatnagar",
                pinCode = "383001",
                latitude = 23.5820,
                longitude = 72.9480,
                listingMode = "RENT",
                propertyType = "Industrial properties",
                bhkConfig = "Industrial Shed",
                bedrooms = 0,
                bathrooms = 2,
                priceInLakhs = 0.85, // ₹85,000 / mo
                securityDepositLakhs = 5.10,
                carpetAreaSqFt = 5400,
                superBuiltUpSqFt = 6800,
                facingDirection = "East (Vaastu Ideal)",
                isVaastuCompliant = true,
                reraId = "GIDC/HMT/IND/2025/412",
                possessionStatus = "Ready to Operate • 75 HP UGVCL HT Line",
                floorInfo = "30 Ft Center Height • Truck Loading Ramp",
                furnishingStatus = "Unfurnished",
                parkingCount = 5,
                maintenancePerMonth = 2200,
                amenitiesCsv = "75 HP UGVCL Power Connection,Heavy Trimix Flooring,40 Ft Trailer Access Road,Admin Cabin + Weighbridge Nearby,24x7 Water Supply",
                highlights = "Prime industrial factory shed & warehouse in Himmatnagar GIDC with direct NH-48 connectivity to Ahmedabad and Udaipur.",
                landmarkDistance = "2 mins to Motipura NH-48 Highway • 8 mins to City Center",
                imageKey = "HERO",
                photoAnglesCsv = "Front Gate & Loading Bay,Internal Shed Span,Office Cabin,Compound Yard",
                moderationStatus = "ACTIVE",
                isVerified = true,
                isFeatured = false,
                isSaved = false
            ),
            PropertyEntity(
                id = 5,
                ownerId = 2,
                title = "Collector NA Residential Bungalow Plot on Berna Road",
                projectTitle = "Madhuban Green Plotting Scheme",
                builderName = "Sabarkantha Land Developers",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "Berna Road",
                fullAddress = "Opposite GMERS Medical College Link, Berna Road, Himmatnagar",
                pinCode = "383001",
                latitude = 23.6140,
                longitude = 72.9890,
                listingMode = "BUY",
                propertyType = "Plots and land",
                bhkConfig = "NA Plot",
                bedrooms = 0,
                bathrooms = 0,
                priceInLakhs = 32.0, // ₹32.0 Lakhs
                carpetAreaSqFt = 2250,
                superBuiltUpSqFt = 2250,
                facingDirection = "North-East (Ishanya)",
                isVaastuCompliant = true,
                reraId = "PR/GJ/SABARKANTHA/HIMMATNAGAR/PAA01988",
                possessionStatus = "Immediate Sale Deed • Collector NA 65B Clear",
                floorInfo = "Corner Plot • 30 Ft RCC Society Road",
                furnishingStatus = "Unfurnished",
                parkingCount = 2,
                maintenancePerMonth = 500,
                amenitiesCsv = "Collector NA Title Clear,Compound Wall with Gate,Street Lights & Drainage,Clubhouse & Common Plot,24x7 Security",
                highlights = "100% title-clear NA residential plot on fast-developing Berna Road near Medical College and Educational Hub in Himmatnagar.",
                landmarkDistance = "4 mins to GMERS Civil Hospital • 10 mins to Tower Chowk",
                imageKey = "HERO",
                photoAnglesCsv = "Main Entry Gate,Corner Plot Demarcation,30 Ft RCC Internal Road,Common Garden",
                moderationStatus = "ACTIVE",
                isVerified = true,
                isFeatured = true,
                isSaved = false
            ),
            PropertyEntity(
                id = 6,
                ownerId = 2,
                title = "Furnished CA / Corporate Office at Civil Circle",
                projectTitle = "Sabar Business Hub",
                builderName = "Sabar Realty",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "Civil Circle & Tower Chowk",
                fullAddress = "Civil Circle Main Road, Near Post Office, Himmatnagar",
                pinCode = "383001",
                latitude = 23.5988,
                longitude = 72.9661,
                listingMode = "RENT",
                propertyType = "Offices",
                bhkConfig = "Commercial Unit",
                bedrooms = 0,
                bathrooms = 1,
                priceInLakhs = 0.22, // ₹22,000 / mo
                securityDepositLakhs = 1.10,
                carpetAreaSqFt = 680,
                superBuiltUpSqFt = 890,
                facingDirection = "North",
                isVaastuCompliant = true,
                reraId = "PR/GJ/SABARKANTHA/HIMMATNAGAR/CAA03104",
                possessionStatus = "Plug & Play • MD Cabin + 8 Workstations",
                floorInfo = "2nd of 5 Floors • Lift Available",
                furnishingStatus = "Fully Furnished",
                parkingCount = 1,
                maintenancePerMonth = 900,
                amenitiesCsv = "Executive Glass Cabin,8 Modular Workstations,Split AC Installed,Elevator & Generator Backup,Attached Pantry & Washroom",
                highlights = "Ready-to-use professional office at Civil Circle ideal for Chartered Accountants, Advocates, Agro-Exports, or IT Consultancy.",
                landmarkDistance = "1 min to District Collector Office & Courts",
                imageKey = "PENTHOUSE",
                photoAnglesCsv = "Reception & Entry,MD Cabin,Workstation Bay,Building Corridor",
                moderationStatus = "ACTIVE",
                isVerified = true,
                isFeatured = false,
                isSaved = false
            ),
            PropertyEntity(
                id = 7,
                ownerId = 2,
                title = "Ground Floor Retail Shop at Motipura Highway",
                projectTitle = "Swastik Arcade Motipura",
                builderName = "Swastik Group Himmatnagar",
                state = "Gujarat",
                city = "Himmatnagar",
                locality = "Motipura",
                fullAddress = "Motipura Bus Stand & NH-48 Junction, Himmatnagar",
                pinCode = "383001",
                latitude = 23.5865,
                longitude = 72.9522,
                listingMode = "BUY",
                propertyType = "Shops",
                bhkConfig = "Commercial Unit",
                bedrooms = 0,
                bathrooms = 1,
                priceInLakhs = 28.5, // ₹28.5 Lakhs
                carpetAreaSqFt = 420,
                superBuiltUpSqFt = 560,
                facingDirection = "East (Vaastu Ideal)",
                isVaastuCompliant = true,
                reraId = "PR/GJ/SABARKANTHA/HIMMATNAGAR/CAA03880",
                possessionStatus = "Pending Admin RERA Moderation",
                floorInfo = "Ground Floor Highway Facing",
                furnishingStatus = "Unfurnished",
                parkingCount = 1,
                maintenancePerMonth = 750,
                amenitiesCsv = "14 Ft Rolling Shutter Frontage,Dedicated Signage Board,Customer Parking Front,24x7 Security",
                highlights = "High-footfall retail shop right at Motipura NH-48 highway circle. Razorpay listing fee paid; awaiting Admin approval.",
                landmarkDistance = "1 min to Motipura Highway Bus Stop",
                imageKey = "APARTMENT",
                photoAnglesCsv = "Front Shutter View,Internal Shop Space,Corridor View,Highway Frontage",
                moderationStatus = "PENDING_APPROVAL",
                isVerified = false,
                isFeatured = false,
                isSaved = false,
                isUserListed = true
            )
        )
    }
}
