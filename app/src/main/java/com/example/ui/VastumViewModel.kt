package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppNotificationEntity
import com.example.data.PaymentTransactionEntity
import com.example.data.PlatformConfigEntity
import com.example.data.PrismaCloudSyncEngine
import com.example.data.PrismaCloudSyncState
import com.example.data.PropertyCategories
import com.example.data.PropertyEntity
import com.example.data.SiteVisitEntity
import com.example.data.UserAccountEntity
import com.example.data.UserRole
import com.example.data.VastumDatabase
import com.example.data.VastumRepository
import com.example.security.DeviceSecurityStatus
import com.example.security.SecurityVault
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class AuthStage {
    ONBOARDING,
    LOGIN,
    REGISTER,
    EMAIL_VERIFICATION,
    FORGOT_PASSWORD,
    AUTHENTICATED
}

enum class SortOption(val label: String) {
    MOST_RELEVANT("Most Relevant"),
    NEWEST_FIRST("Newest First"),
    PRICE_LOW_HIGH("Price: Low to High"),
    PRICE_HIGH_LOW("Price: High to Low"),
    LARGEST_AREA("Largest Area")
}

data class PropertyFilterState(
    val searchQuery: String = "",
    val selectedCity: String = "Himmatnagar",
    val selectedLocality: String = "All Himmatnagar Areas",
    val listingMode: String = "ALL", // "ALL", "BUY", "RENT"
    val selectedCategory: String = "All Categories",
    val minPriceLakhs: Float = 0f,
    val maxPriceLakhs: Float = 500f,
    val minAreaSqFt: Int = 0,
    val maxAreaSqFt: Int = 12000,
    val selectedBedrooms: Int? = null, // null = Any
    val furnishingStatus: String = "Any",
    val verifiedOnly: Boolean = false,
    val featuredOnly: Boolean = false,
    val vaastuOnly: Boolean = false,
    val sortOption: SortOption = SortOption.MOST_RELEVANT
)

data class OwnerWizardDraft(
    val currentStep: Int = 1, // 1..7
    val editingPropertyId: Int? = null,
    // Step 1: Basic Info
    val title: String = "",
    val projectTitle: String = "",
    val propertyCategory: String = PropertyCategories.ALL[0], // Residential homes
    val listingMode: String = "BUY",
    val description: String = "",
    // Step 2: Property Details
    val areaSqFt: String = "1650",
    val bedrooms: Int = 3,
    val bathrooms: Int = 3,
    val floorNumber: String = "G + 1 Duplex",
    val furnishingStatus: String = "Semi-Furnished",
    val parkingAvailable: Boolean = true,
    val selectedAmenities: Set<String> = setOf("24x7 Biometric Security", "100% Ishanya Vaastu"),
    // Step 3: Pricing
    val priceInLakhs: String = "65.0",
    val securityDepositLakhs: String = "0.0",
    val maintenanceInr: String = "1200",
    val isNegotiable: Boolean = true,
    // Step 4: Location (Exclusively Himmatnagar, Sabarkantha)
    val state: String = "Gujarat",
    val city: String = "Himmatnagar",
    val locality: String = "Mahavirnagar",
    val fullAddress: String = "Near Mahavirnagar Circle, Himmatnagar, Sabarkantha",
    val pinCode: String = "383001",
    val latitude: Double = 23.5969,
    val longitude: Double = 72.9698,
    val reraId: String = "PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA04199",
    // Step 5: Mandatory Photographs (at least 3 required)
    val selectedPhotoAngles: List<String> = listOf(
        "Front View (Main Elevation)",
        "Interior Living & Hall",
        "Master Suite / Office Bay",
        "Right Side Perspective"
    ),
    val imageKey: String = "VILLA",
    // Step 7: Razorpay Plan Selection
    val selectedPlanType: String = "Standard Listing (60 Days)",
    val applyPromoCode: Boolean = true
)

class VastumViewModel(
    private val repository: VastumRepository,
    private val securityVault: SecurityVault,
    private val cloudSyncEngine: PrismaCloudSyncEngine
) : ViewModel() {

    private val _authStage = MutableStateFlow(AuthStage.AUTHENTICATED)
    val authStage: StateFlow<AuthStage> = _authStage.asStateFlow()

    private val _activeRole = MutableStateFlow(UserRole.USER)
    val activeRole: StateFlow<UserRole> = _activeRole.asStateFlow()

    private val _currentUserEmail = MutableStateFlow("aarav.buyer@vastum.in")
    val currentUserEmail: StateFlow<String> = _currentUserEmail.asStateFlow()

    private val _currentUserName = MutableStateFlow("Aarav Mehta")
    val currentUserName: StateFlow<String> = _currentUserName.asStateFlow()

    private val _currentUserId = MutableStateFlow(1)
    val currentUserId: StateFlow<Int> = _currentUserId.asStateFlow()

    private val _filterState = MutableStateFlow(PropertyFilterState())
    val filterState: StateFlow<PropertyFilterState> = _filterState.asStateFlow()

    private val _selectedPropertyId = MutableStateFlow<Int?>(null)
    val selectedPropertyId: StateFlow<Int?> = _selectedPropertyId.asStateFlow()

    private val _wizardDraft = MutableStateFlow(OwnerWizardDraft())
    val wizardDraft: StateFlow<OwnerWizardDraft> = _wizardDraft.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _isDarkModeOverride = MutableStateFlow<Boolean?>(null)
    val isDarkModeOverride: StateFlow<Boolean?> = _isDarkModeOverride.asStateFlow()

    private val _cloudSyncState = MutableStateFlow(PrismaCloudSyncState())
    val cloudSyncState: StateFlow<PrismaCloudSyncState> = _cloudSyncState.asStateFlow()

    val securityStatus: DeviceSecurityStatus = SecurityVault.evaluateDeviceSecurityPosture()

    val allProperties: StateFlow<List<PropertyEntity>> = repository.allProperties
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedProperties: StateFlow<List<PropertyEntity>> = repository.savedProperties
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allSiteVisits: StateFlow<List<SiteVisitEntity>> = repository.allSiteVisits
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allUsers: StateFlow<List<UserAccountEntity>> = repository.allUsers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPayments: StateFlow<List<PaymentTransactionEntity>> = repository.allPayments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allNotifications: StateFlow<List<AppNotificationEntity>> = repository.allNotifications
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val platformConfig: StateFlow<PlatformConfigEntity> = repository.platformConfig
        .combine(MutableStateFlow(PlatformConfigEntity())) { dbConfig, defaultConfig ->
            dbConfig ?: defaultConfig
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlatformConfigEntity())

    val filteredCustomerProperties: StateFlow<List<PropertyEntity>> = combine(
        allProperties,
        _filterState
    ) { properties, filter ->
        val filtered = properties.filter { prop ->
            val isActive = prop.moderationStatus == "ACTIVE"
            val matchesCity = prop.city.equals(filter.selectedCity, ignoreCase = true)
            val matchesLocality = filter.selectedLocality == "All Himmatnagar Areas" ||
                prop.locality.contains(filter.selectedLocality, ignoreCase = true)
            val matchesMode = filter.listingMode == "ALL" || prop.listingMode == filter.listingMode
            val matchesCat = filter.selectedCategory == "All Categories" || prop.propertyType.equals(filter.selectedCategory, ignoreCase = true)
            val matchesQuery = filter.searchQuery.isBlank() ||
                prop.title.contains(filter.searchQuery, ignoreCase = true) ||
                prop.locality.contains(filter.searchQuery, ignoreCase = true) ||
                prop.city.contains(filter.searchQuery, ignoreCase = true) ||
                prop.projectTitle.contains(filter.searchQuery, ignoreCase = true) ||
                prop.propertyType.contains(filter.searchQuery, ignoreCase = true)
            val matchesPrice = prop.priceInLakhs >= filter.minPriceLakhs && prop.priceInLakhs <= filter.maxPriceLakhs
            val matchesArea = prop.carpetAreaSqFt >= filter.minAreaSqFt && prop.carpetAreaSqFt <= filter.maxAreaSqFt
            val matchesBeds = filter.selectedBedrooms == null || prop.bedrooms == filter.selectedBedrooms
            val matchesFurnishing = filter.furnishingStatus == "Any" || prop.furnishingStatus.equals(filter.furnishingStatus, ignoreCase = true)
            val matchesVerified = !filter.verifiedOnly || prop.isVerified
            val matchesFeatured = !filter.featuredOnly || prop.isFeatured
            val matchesVaastu = !filter.vaastuOnly || prop.isVaastuCompliant

            isActive && matchesCity && matchesLocality && matchesMode && matchesCat && matchesQuery &&
                matchesPrice && matchesArea && matchesBeds && matchesFurnishing &&
                matchesVerified && matchesFeatured && matchesVaastu
        }

        when (filter.sortOption) {
            SortOption.MOST_RELEVANT -> filtered.sortedWith(
                compareByDescending<PropertyEntity> { it.isFeatured }.thenByDescending { it.isVerified }
            )
            SortOption.NEWEST_FIRST -> filtered.sortedByDescending { it.createdAt }
            SortOption.PRICE_LOW_HIGH -> filtered.sortedBy { it.priceInLakhs }
            SortOption.PRICE_HIGH_LOW -> filtered.sortedByDescending { it.priceInLakhs }
            SortOption.LARGEST_AREA -> filtered.sortedByDescending { it.carpetAreaSqFt }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            repository.ensureSeedData()
            securityVault.saveJwtTokens(
                accessToken = "jwt_vastum_live_access_token_v1",
                refreshToken = "jwt_vastum_live_refresh_token_v1",
                role = UserRole.USER.name,
                email = "aarav.buyer@vastum.in"
            )
            // Real-time Prisma PostgreSQL background sync loop (polls every 8 seconds so data updates anywhere)
            while (isActive) {
                val url = platformConfig.value.vercelBackendUrl
                _cloudSyncState.value = cloudSyncEngine.pullRealtimeSnapshot(url)
                delay(8000L)
            }
        }
    }

    fun triggerInstantCloudSync() {
        viewModelScope.launch {
            val url = platformConfig.value.vercelBackendUrl
            val state = cloudSyncEngine.pullRealtimeSnapshot(url)
            _cloudSyncState.value = state
            _bannerMessage.value = state.statusBadge
        }
    }

    fun switchRole(role: UserRole) {
        _activeRole.value = role
        when (role) {
            UserRole.USER -> {
                _currentUserId.value = 1
                _currentUserName.value = "Aarav Mehta"
                _currentUserEmail.value = "aarav.buyer@vastum.in"
            }
            UserRole.OWNER -> {
                _currentUserId.value = 2
                _currentUserName.value = "Rajeshbhai Patel"
                _currentUserEmail.value = "rajesh.owner@vastum.in"
            }
            UserRole.ADMIN -> {
                _currentUserId.value = 3
                _currentUserName.value = "Nidhi Desai (SuperAdmin)"
                _currentUserEmail.value = "admin@vastum.in"
            }
        }
        securityVault.saveJwtTokens(
            accessToken = "jwt_access_${role.name}_${System.currentTimeMillis()}",
            refreshToken = "jwt_refresh_${role.name}_${System.currentTimeMillis()}",
            role = role.name,
            email = _currentUserEmail.value
        )
        _bannerMessage.value = "Switched workspace to ${role.label}"
    }

    fun setAuthStage(stage: AuthStage) {
        _authStage.value = stage
    }

    fun loginWithCredentials(email: String, passwordPlain: String) {
        viewModelScope.launch {
            val user = repository.authenticateUser(email, passwordPlain)
            if (user != null) {
                val role = runCatching { UserRole.valueOf(user.role) }.getOrDefault(UserRole.USER)
                _currentUserId.value = user.id
                _currentUserName.value = user.fullName
                _currentUserEmail.value = user.email
                _activeRole.value = role
                _authStage.value = AuthStage.AUTHENTICATED
                securityVault.saveJwtTokens("jwt_${user.id}", "refresh_${user.id}", role.name, user.email)
                _bannerMessage.value = "Signed in as ${user.fullName}"
            } else {
                _bannerMessage.value = "Invalid credentials or account suspended."
            }
        }
    }

    fun registerAccount(
        fullName: String,
        email: String,
        phone: String,
        passwordPlain: String,
        role: UserRole,
        city: String
    ) {
        if (fullName.isBlank() || email.isBlank() || phone.length < 10 || passwordPlain.length < 6) {
            _bannerMessage.value = "Please enter valid name, email, 10-digit mobile (+91), and password."
            return
        }
        viewModelScope.launch {
            val result = repository.registerUser(fullName, email, phone, passwordPlain, role, city)
            result.onSuccess { user ->
                _currentUserId.value = user.id
                _currentUserName.value = user.fullName
                _currentUserEmail.value = user.email
                _activeRole.value = if (role == UserRole.OWNER) UserRole.OWNER else UserRole.USER
                _authStage.value = AuthStage.EMAIL_VERIFICATION
                _bannerMessage.value = "Verification code sent to ${user.email}"
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "Registration failed"
            }
        }
    }

    fun completeEmailVerification() {
        _authStage.value = AuthStage.AUTHENTICATED
        _bannerMessage.value = "Email verified! Welcome to HMT Estate."
    }

    fun logoutSession() {
        securityVault.clearSession()
        _authStage.value = AuthStage.LOGIN
        _bannerMessage.value = "Logged out securely; Keystore tokens revoked."
    }

    fun toggleDarkMode(overrideDark: Boolean?) {
        _isDarkModeOverride.value = overrideDark
    }

    fun dismissBanner() {
        _bannerMessage.value = null
    }

    fun showMessage(msg: String) {
        _bannerMessage.value = msg
    }

    // Filter Actions
    fun updateFilter(transform: (PropertyFilterState) -> PropertyFilterState) {
        _filterState.update(transform)
    }

    fun resetFilters() {
        _filterState.value = PropertyFilterState()
    }

    fun selectProperty(propertyId: Int?) {
        _selectedPropertyId.value = propertyId
    }

    fun toggleFavorite(property: PropertyEntity) {
        viewModelScope.launch {
            repository.toggleSaved(property)
            _bannerMessage.value = if (!property.isSaved) {
                "Added '${property.title}' to Favorites"
            } else {
                "Removed '${property.title}' from Favorites"
            }
        }
    }

    // Booking Actions
    fun submitVisitBooking(
        property: PropertyEntity,
        visitDate: String,
        timeSlot: String,
        visitMode: String,
        notes: String,
        onComplete: () -> Unit
    ) {
        viewModelScope.launch {
            val alias = "${_currentUserName.value.substringBefore(" ")} • Verified Buyer #${100 + _currentUserId.value}"
            val result = repository.bookSiteVisit(
                SiteVisitEntity(
                    propertyId = property.id,
                    ownerId = property.ownerId,
                    customerId = _currentUserId.value,
                    propertyTitle = property.title,
                    localityAndCity = "${property.locality}, ${property.city}",
                    visitorAlias = alias,
                    visitDate = visitDate,
                    timeSlot = timeSlot,
                    visitMode = visitMode,
                    notes = notes.ifBlank { "Interested in site inspection and RERA document review." }
                )
            )
            result.onSuccess {
                cloudSyncEngine.pushRealtimeMutation(
                    configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                    action = "CREATE_BOOKING",
                    payloadJson = JSONObject().apply {
                        put("propertyTitle", property.title)
                        put("visitDate", visitDate)
                        put("timeSlot", timeSlot)
                        put("visitMode", visitMode)
                        put("notes", notes.ifBlank { "Interested in site inspection and RERA document review." })
                    }
                )
                _bannerMessage.value = "Visit booked for $visitDate ($timeSlot). Synced to Prisma PostgreSQL & Owner notified."
                onComplete()
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "Could not book visit."
            }
        }
    }

    fun updateVisitStatus(visit: SiteVisitEntity, newStatus: String, note: String = "") {
        viewModelScope.launch {
            repository.updateVisitStatus(visit, newStatus, note)
            _bannerMessage.value = "Booking for '${visit.propertyTitle}' marked as $newStatus."
        }
    }

    fun rescheduleVisit(visit: SiteVisitEntity, newDate: String, newSlot: String) {
        viewModelScope.launch {
            repository.rescheduleVisit(visit.id, newDate, newSlot)
            _bannerMessage.value = "Visit rescheduled to $newDate ($newSlot)."
        }
    }

    // Owner 7-Step Wizard Actions
    fun updateWizard(transform: (OwnerWizardDraft) -> OwnerWizardDraft) {
        _wizardDraft.update(transform)
    }

    fun startEditingProperty(property: PropertyEntity) {
        _wizardDraft.value = OwnerWizardDraft(
            currentStep = 1,
            editingPropertyId = property.id,
            title = property.title,
            projectTitle = property.projectTitle,
            propertyCategory = property.propertyType,
            listingMode = property.listingMode,
            description = property.highlights,
            areaSqFt = property.carpetAreaSqFt.toString(),
            bedrooms = property.bedrooms,
            bathrooms = property.bathrooms,
            floorNumber = property.floorInfo,
            furnishingStatus = property.furnishingStatus,
            parkingAvailable = property.parkingCount > 0,
            selectedAmenities = property.amenitiesList().toSet(),
            priceInLakhs = property.priceInLakhs.toString(),
            securityDepositLakhs = property.securityDepositLakhs.toString(),
            maintenanceInr = property.maintenancePerMonth.toString(),
            isNegotiable = property.isNegotiable,
            state = property.state,
            city = property.city,
            locality = property.locality,
            fullAddress = property.fullAddress,
            pinCode = property.pinCode,
            latitude = property.latitude,
            longitude = property.longitude,
            reraId = property.reraId,
            selectedPhotoAngles = property.photoAnglesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() },
            imageKey = property.imageKey
        )
    }

    fun resetWizard() {
        _wizardDraft.value = OwnerWizardDraft()
    }

    fun completeRazorpayAndPublishWizard(onSuccess: () -> Unit) {
        val draft = _wizardDraft.value
        if (draft.title.isBlank()) {
            _bannerMessage.value = "Please enter a property title in Step 1."
            return
        }
        if (draft.selectedPhotoAngles.size < 3) {
            _bannerMessage.value = "Step 5 requires at least THREE property photographs."
            return
        }

        val config = platformConfig.value
        val rawFee = if (draft.selectedPlanType.contains("Featured")) {
            config.featuredListingFeeInr
        } else {
            config.standardListingFeeInr
        }
        val finalBaseFee = if (draft.applyPromoCode) {
            (rawFee * (100 - config.promoDiscountPercent)) / 100
        } else {
            rawFee
        }

        val orderId = "order_RzpGJ${System.currentTimeMillis().toString().takeLast(6)}"
        val paymentId = "pay_RzpGJ${(100000..999999).random()}"
        val signature = SecurityVault.generateRazorpaySignature(orderId, paymentId)

        val area = draft.areaSqFt.toIntOrNull()?.coerceAtLeast(100) ?: 1500
        val price = draft.priceInLakhs.toDoubleOrNull()?.coerceAtLeast(0.1) ?: 95.0
        val deposit = draft.securityDepositLakhs.toDoubleOrNull() ?: 0.0
        val maint = draft.maintenanceInr.toIntOrNull() ?: 3500
        val bhkLabel = if (PropertyCategories.requiresBedrooms(draft.propertyCategory)) {
            "${draft.bedrooms} BHK"
        } else if (PropertyCategories.isPlotOrLand(draft.propertyCategory)) {
            "NA Plot"
        } else {
            "Commercial Unit"
        }

        val entity = PropertyEntity(
            id = draft.editingPropertyId ?: 0,
            ownerId = _currentUserId.value,
            title = draft.title.trim(),
            projectTitle = draft.projectTitle.ifBlank { "${draft.city} Prime Enclave" },
            builderName = _currentUserName.value,
            state = draft.state,
            city = draft.city,
            locality = draft.locality,
            fullAddress = draft.fullAddress,
            pinCode = draft.pinCode,
            latitude = draft.latitude,
            longitude = draft.longitude,
            listingMode = draft.listingMode,
            propertyType = draft.propertyCategory,
            bhkConfig = bhkLabel,
            bedrooms = if (PropertyCategories.requiresBedrooms(draft.propertyCategory)) draft.bedrooms else 0,
            bathrooms = draft.bathrooms,
            priceInLakhs = price,
            securityDepositLakhs = deposit,
            isNegotiable = draft.isNegotiable,
            carpetAreaSqFt = area,
            superBuiltUpSqFt = (area * 1.25).toInt(),
            facingDirection = "East (Vaastu Ideal)",
            isVaastuCompliant = true,
            reraId = draft.reraId.ifBlank { "PR/GJ/${draft.city.uppercase()}/RAA10992" },
            possessionStatus = "Ready to Move • Verified Owner Listing",
            floorInfo = draft.floorNumber,
            furnishingStatus = draft.furnishingStatus,
            parkingCount = if (draft.parkingAvailable) 2 else 0,
            maintenancePerMonth = maint,
            amenitiesCsv = draft.selectedAmenities.joinToString(","),
            highlights = draft.description.ifBlank {
                "Direct owner property in ${draft.locality}, ${draft.city} with clear title and Vaastu compliance."
            },
            landmarkDistance = "Prime connectivity in ${draft.locality}, ${draft.city}",
            imageKey = draft.imageKey,
            photoAnglesCsv = draft.selectedPhotoAngles.joinToString(","),
            isFeatured = draft.selectedPlanType.contains("Featured"),
            isUserListed = true
        )

        viewModelScope.launch {
            val res = repository.createOwnerPropertyWithPayment(
                property = entity,
                planType = draft.selectedPlanType,
                baseFeeInr = finalBaseFee,
                razorpayOrderId = orderId,
                razorpayPaymentId = paymentId,
                signature = signature
            )
            res.onSuccess {
                // Push new Himmatnagar property in real time to Prisma PostgreSQL on Vercel
                cloudSyncEngine.pushRealtimeMutation(
                    configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                    action = "CREATE_PROPERTY",
                    payloadJson = JSONObject().apply {
                        put("title", entity.title)
                        put("projectTitle", entity.projectTitle)
                        put("propertyType", entity.propertyType)
                        put("listingMode", entity.listingMode)
                        put("highlights", entity.highlights)
                        put("carpetAreaSqFt", entity.carpetAreaSqFt)
                        put("bedrooms", entity.bedrooms)
                        put("bathrooms", entity.bathrooms)
                        put("floorInfo", entity.floorInfo)
                        put("furnishingStatus", entity.furnishingStatus)
                        put("parkingCount", entity.parkingCount)
                        put("priceInLakhs", entity.priceInLakhs)
                        put("securityDepositLakhs", entity.securityDepositLakhs)
                        put("maintenancePerMonth", entity.maintenancePerMonth)
                        put("isNegotiable", entity.isNegotiable)
                        put("locality", entity.locality)
                        put("fullAddress", entity.fullAddress)
                        put("pinCode", entity.pinCode)
                        put("latitude", entity.latitude)
                        put("longitude", entity.longitude)
                        put("reraId", entity.reraId)
                        put("isVaastuCompliant", entity.isVaastuCompliant)
                        put("photoAnglesCsv", entity.photoAnglesCsv)
                        put("amenitiesCsv", entity.amenitiesCsv)
                        put("moderationStatus", "PENDING_APPROVAL")
                        put("isFeatured", entity.isFeatured)
                    }
                )
                _wizardDraft.value = OwnerWizardDraft()
                _bannerMessage.value = "Razorpay Payment $paymentId Verified! Synced to Prisma PostgreSQL & submitted for Admin approval."
                onSuccess()
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "Payment verification failed."
            }
        }
    }

    // Owner Property Management Actions
    fun changeOwnerPropertyStatus(property: PropertyEntity, status: String) {
        viewModelScope.launch {
            repository.updatePropertyModeration(property, status)
            cloudSyncEngine.pushRealtimeMutation(
                configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                action = "MODERATE_PROPERTY",
                payloadJson = JSONObject().apply {
                    put("title", property.title)
                    put("moderationStatus", status)
                }
            )
            _bannerMessage.value = "'${property.title}' status updated to $status."
        }
    }

    fun upgradeOwnerPropertyToFeatured(property: PropertyEntity) {
        viewModelScope.launch {
            if (!property.isFeatured) {
                repository.toggleFeaturedProperty(property)
            }
            _bannerMessage.value = "'${property.title}' upgraded to Featured Spotlight!"
        }
    }

    fun deleteOwnerProperty(property: PropertyEntity) {
        viewModelScope.launch {
            repository.deleteProperty(property.id)
            _bannerMessage.value = "Deleted '${property.title}'."
        }
    }

    // Admin Moderation & Platform Configuration Actions
    fun adminApproveProperty(property: PropertyEntity) {
        viewModelScope.launch {
            repository.updatePropertyModeration(property, "ACTIVE")
            cloudSyncEngine.pushRealtimeMutation(
                configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                action = "MODERATE_PROPERTY",
                payloadJson = JSONObject().apply {
                    put("title", property.title)
                    put("moderationStatus", "ACTIVE")
                }
            )
            _bannerMessage.value = "Approved & Published '${property.title}' to Live Prisma PostgreSQL!"
        }
    }

    fun adminRejectProperty(property: PropertyEntity, reason: String) {
        viewModelScope.launch {
            repository.updatePropertyModeration(property, "REJECTED", reason)
            cloudSyncEngine.pushRealtimeMutation(
                configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                action = "MODERATE_PROPERTY",
                payloadJson = JSONObject().apply {
                    put("title", property.title)
                    put("moderationStatus", "REJECTED")
                    put("rejectionReason", reason)
                }
            )
            _bannerMessage.value = "Rejected '${property.title}' ($reason)."
        }
    }

    fun adminToggleFeatured(property: PropertyEntity) {
        viewModelScope.launch {
            repository.toggleFeaturedProperty(property)
            _bannerMessage.value = "Updated featured status for '${property.title}'."
        }
    }

    fun adminUpdateConfig(
        standardFee: Int,
        featuredFee: Int,
        renewalFee: Int,
        validityDays: Int,
        promoDiscount: Int,
        vercelUrl: String = platformConfig.value.vercelBackendUrl,
        razorpayKey: String = platformConfig.value.razorpayKeyId
    ) {
        viewModelScope.launch {
            repository.updatePlatformConfig(
                PlatformConfigEntity(
                    id = 1,
                    standardListingFeeInr = standardFee,
                    featuredListingFeeInr = featuredFee,
                    renewalFeeInr = renewalFee,
                    listingValidityDays = validityDays,
                    promoDiscountPercent = promoDiscount,
                    vercelBackendUrl = vercelUrl.trim(),
                    razorpayKeyId = razorpayKey.trim()
                )
            )
            _cloudSyncState.value = cloudSyncEngine.pullRealtimeSnapshot(vercelUrl.trim())
            _bannerMessage.value = "Saved config & synced with Prisma PostgreSQL (${_cloudSyncState.value.statusBadge})."
        }
    }

    fun adminToggleUserSuspension(user: UserAccountEntity) {
        if (user.role == UserRole.ADMIN.name) {
            _bannerMessage.value = "Cannot suspend SuperAdmin account."
            return
        }
        val next = if (user.accountStatus == "ACTIVE") "SUSPENDED" else "ACTIVE"
        viewModelScope.launch {
            repository.updateUserStatus(user.id, next)
            _bannerMessage.value = "${user.fullName} account status set to $next."
        }
    }

    fun adminRefundPayment(payment: PaymentTransactionEntity) {
        viewModelScope.launch {
            repository.refundPayment(payment)
            _bannerMessage.value = "Refunded ₹${payment.totalAmountInr} for ${payment.invoiceNumber}."
        }
    }

    fun markAllNotificationsRead() {
        viewModelScope.launch {
            repository.markAllNotificationsRead()
        }
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val db = VastumDatabase.getInstance(context)
            val dao = db.vastumDao()
            val repo = VastumRepository(dao)
            val vault = SecurityVault(context)
            val syncEngine = PrismaCloudSyncEngine(dao)
            return VastumViewModel(repo, vault, syncEngine) as T
        }
    }
}
