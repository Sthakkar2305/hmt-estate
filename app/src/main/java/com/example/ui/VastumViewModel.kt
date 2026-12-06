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
import com.example.data.PropertyUnlockEntity
import com.example.data.SiteVisitEntity
import com.example.data.UserAccountEntity
import com.example.data.UserRole
import com.example.data.VastumDatabase
import com.example.data.VastumRepository
import com.example.notifications.EngagementNotificationManager
import com.example.security.AdminPinCheckResult
import com.example.security.AdminSecurityState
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
    val minBudgetInr: Long? = null, // null = No Min
    val maxBudgetInr: Long? = null, // null = No Max
    val minAreaSqFt: Int? = null,
    val selectedBedrooms: Int? = null, // null = Any, 4 = 4+ BHK
    val selectedBathrooms: Int? = null, // null = Any, 0 = 0 (None), 3 = 3+
    val furnishingStatus: String = "Any",
    val verifiedOnly: Boolean = false,
    val featuredOnly: Boolean = false,
    val vaastuOnly: Boolean = false,
    val sortOption: SortOption = SortOption.MOST_RELEVANT
) {
    fun activeFilterCount(): Int {
        var count = 0
        if (searchQuery.isNotBlank()) count++
        if (selectedLocality != "All Himmatnagar Areas") count++
        if (listingMode != "ALL") count++
        if (selectedCategory != "All Categories") count++
        if (minBudgetInr != null && minBudgetInr > 0L) count++
        if (maxBudgetInr != null && maxBudgetInr > 0L) count++
        if (minAreaSqFt != null && minAreaSqFt > 0) count++
        if (selectedBedrooms != null) count++
        if (selectedBathrooms != null) count++
        if (furnishingStatus != "Any") count++
        if (verifiedOnly) count++
        if (featuredOnly) count++
        if (vaastuOnly) count++
        return count
    }
}

data class OwnerWizardDraft(
    val currentStep: Int = 1, // 1..7
    val editingPropertyId: Int? = null,
    // Step 1: Basic Info (Zero mock defaults)
    val title: String = "",
    val projectTitle: String = "",
    val ownerName: String = "",
    val ownerPhone: String = "",
    val propertyCategory: String = PropertyCategories.ALL[0], // Residential homes
    val listingMode: String = "BUY",
    val description: String = "",
    // Step 2: Property Details
    val areaSqFt: String = "",
    val bedrooms: Int = 2,
    val bathrooms: Int = 1,
    val floorNumber: String = "",
    val furnishingStatus: String = "Unfurnished",
    val parkingAvailable: Boolean = false,
    val selectedAmenities: Set<String> = emptySet(),
    // Step 3: Pricing (Direct INR ₹ — No Lakhs)
    val priceInRupees: String = "",
    val securityDepositRupees: String = "",
    val maintenanceInr: String = "0",
    val isNegotiable: Boolean = true,
    // Step 4: Location (Exclusively Himmatnagar, Sabarkantha)
    val state: String = "Gujarat",
    val city: String = "Himmatnagar",
    val locality: String = "Mahavirnagar",
    val fullAddress: String = "",
    val pinCode: String = "383001",
    val latitude: Double = 23.5969,
    val longitude: Double = 72.9698,
    val reraId: String = "",
    // Step 5: Mandatory Camera-Only Photographs (Home >= 3, Shop >= 2)
    val capturedPhotoUris: List<String> = emptyList(),
    val imageKey: String = "VILLA",
    // Step 7: Owner Registration Plan (₹1,500)
    val selectedPlanType: String = "Owner Registration (60 Days)",
    val applyPromoCode: Boolean = false
)

class VastumViewModel(
    private val appContext: Context,
    private val repository: VastumRepository,
    private val securityVault: SecurityVault,
    private val cloudSyncEngine: PrismaCloudSyncEngine
) : ViewModel() {

    private val initialRestoredRole: UserRole = runCatching {
        UserRole.valueOf(securityVault.getSavedRole())
    }.getOrDefault(UserRole.USER).let { if (it == UserRole.ADMIN) UserRole.USER else it }

    private val _authStage = MutableStateFlow(
        if (securityVault.hasActiveSession()) AuthStage.AUTHENTICATED else AuthStage.LOGIN
    )
    val authStage: StateFlow<AuthStage> = _authStage.asStateFlow()

    private val _activeRole = MutableStateFlow(initialRestoredRole)
    val activeRole: StateFlow<UserRole> = _activeRole.asStateFlow()

    // Role chosen on the Login/Register screen (Buyer vs Seller) before authenticating
    private val _loginSelectedRole = MutableStateFlow(initialRestoredRole)
    val loginSelectedRole: StateFlow<UserRole> = _loginSelectedRole.asStateFlow()

    private val _currentUserEmail = MutableStateFlow(
        securityVault.getSavedUserEmail().ifBlank { "" }
    )
    val currentUserEmail: StateFlow<String> = _currentUserEmail.asStateFlow()

    private val _currentUserName = MutableStateFlow(
        securityVault.getSavedUserName().ifBlank {
            if (initialRestoredRole == UserRole.OWNER) "Property Owner" else "Buyer"
        }
    )
    val currentUserName: StateFlow<String> = _currentUserName.asStateFlow()

    private val _currentUserId = MutableStateFlow(securityVault.getSavedUserId())
    val currentUserId: StateFlow<Int> = _currentUserId.asStateFlow()

    private val _cuteNotificationsEnabled = MutableStateFlow(
        EngagementNotificationManager.isEngagementEnabled(appContext)
    )
    val cuteNotificationsEnabled: StateFlow<Boolean> = _cuteNotificationsEnabled.asStateFlow()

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

    private val _isAdminUnlocked = MutableStateFlow(false)
    val isAdminUnlocked: StateFlow<Boolean> = _isAdminUnlocked.asStateFlow()

    private val _adminSecurityState = MutableStateFlow(securityVault.getAdminSecurityState())
    val adminSecurityState: StateFlow<AdminSecurityState> = _adminSecurityState.asStateFlow()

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

    val allPropertyUnlocks: StateFlow<List<PropertyUnlockEntity>> = repository.allPropertyUnlocks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val unlockedPropertyIds: StateFlow<Set<Int>> = combine(
        allPropertyUnlocks,
        _currentUserId
    ) { unlocks, buyerId ->
        unlocks.filter { it.buyerId == buyerId && it.status == "UNLOCKED" }
            .map { it.propertyId }
            .toSet()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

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
        val cleanQuery = filter.searchQuery.trim()
        val filtered = properties.filter { prop ->
            val isActive = prop.moderationStatus.equals("ACTIVE", ignoreCase = true)
            val matchesCity = prop.city.equals(filter.selectedCity, ignoreCase = true)
            val matchesLocality = filter.selectedLocality == "All Himmatnagar Areas" ||
                prop.locality.contains(filter.selectedLocality, ignoreCase = true) ||
                prop.fullAddress.contains(filter.selectedLocality, ignoreCase = true)
            val matchesMode = filter.listingMode == "ALL" ||
                prop.listingMode.equals(filter.listingMode, ignoreCase = true)
            val matchesCat = filter.selectedCategory == "All Categories" ||
                prop.propertyType.equals(filter.selectedCategory, ignoreCase = true)
            val matchesQuery = cleanQuery.isEmpty() ||
                prop.title.contains(cleanQuery, ignoreCase = true) ||
                prop.locality.contains(cleanQuery, ignoreCase = true) ||
                prop.city.contains(cleanQuery, ignoreCase = true) ||
                prop.projectTitle.contains(cleanQuery, ignoreCase = true) ||
                prop.propertyType.contains(cleanQuery, ignoreCase = true) ||
                prop.fullAddress.contains(cleanQuery, ignoreCase = true) ||
                prop.bhkConfig.contains(cleanQuery, ignoreCase = true) ||
                prop.furnishingStatus.contains(cleanQuery, ignoreCase = true) ||
                prop.highlights.contains(cleanQuery, ignoreCase = true)
            val priceInr = prop.priceInRupees()
            val matchesMinPrice = filter.minBudgetInr == null || filter.minBudgetInr <= 0L || priceInr >= filter.minBudgetInr
            val matchesMaxPrice = filter.maxBudgetInr == null || filter.maxBudgetInr <= 0L || priceInr <= filter.maxBudgetInr
            val matchesArea = filter.minAreaSqFt == null || filter.minAreaSqFt <= 0 || prop.carpetAreaSqFt >= filter.minAreaSqFt
            val matchesBeds = filter.selectedBedrooms == null ||
                if (filter.selectedBedrooms >= 4) prop.bedrooms >= 4 else prop.bedrooms == filter.selectedBedrooms
            val matchesBaths = filter.selectedBathrooms == null ||
                if (filter.selectedBathrooms >= 3) prop.bathrooms >= 3 else prop.bathrooms == filter.selectedBathrooms
            val matchesFurnishing = filter.furnishingStatus == "Any" ||
                prop.furnishingStatus.equals(filter.furnishingStatus, ignoreCase = true)
            val matchesVerified = !filter.verifiedOnly || prop.isVerified
            val matchesFeatured = !filter.featuredOnly || prop.isFeatured
            val matchesVaastu = !filter.vaastuOnly || prop.isVaastuCompliant

            isActive && matchesCity && matchesLocality && matchesMode && matchesCat && matchesQuery &&
                matchesMinPrice && matchesMaxPrice && matchesArea && matchesBeds && matchesBaths &&
                matchesFurnishing && matchesVerified && matchesFeatured && matchesVaastu
        }

        when (filter.sortOption) {
            SortOption.MOST_RELEVANT -> filtered.sortedWith(
                compareByDescending<PropertyEntity> { it.isUserListed }
                    .thenByDescending { it.isFeatured }
                    .thenByDescending { it.createdAt }
            )
            SortOption.NEWEST_FIRST -> filtered.sortedByDescending { it.createdAt }
            SortOption.PRICE_LOW_HIGH -> filtered.sortedBy { it.priceInRupees() }
            SortOption.PRICE_HIGH_LOW -> filtered.sortedByDescending { it.priceInRupees() }
            SortOption.LARGEST_AREA -> filtered.sortedByDescending { it.carpetAreaSqFt }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            repository.ensureSeedData()
            EngagementNotificationManager.createNotificationChannel(appContext)
            if (EngagementNotificationManager.isEngagementEnabled(appContext)) {
                EngagementNotificationManager.schedulePeriodicCuteNotifications(appContext, _activeRole.value)
            }
            // Real-time Prisma PostgreSQL background sync loop (polls every 8 seconds so live data stays current)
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

    fun setLoginSelectedRole(role: UserRole) {
        if (role == UserRole.USER || role == UserRole.OWNER) {
            _loginSelectedRole.value = role
        }
    }

    fun openSecretAdminGate() {
        _selectedPropertyId.value = null
        _authStage.value = AuthStage.AUTHENTICATED
        _isAdminUnlocked.value = false
        _adminSecurityState.value = securityVault.getAdminSecurityState()
        _activeRole.value = UserRole.ADMIN
        _currentUserId.value = 3
        _currentUserName.value = "HMT Estate Admin"
        _currentUserEmail.value = "admin@hmtestate.in"
    }

    /**
     * Strictly separates Buyer and Seller portals (Cars24 / CarDekho style).
     * Switching portals cleanly logs out the current portal and takes the user to the
     * dedicated Login/Register screen pre-selected for the target portal.
     */
    fun switchPortalViaLogin(targetRole: UserRole) {
        if (targetRole == UserRole.ADMIN) {
            openSecretAdminGate()
            return
        }
        securityVault.clearSession()
        _selectedPropertyId.value = null
        _isAdminUnlocked.value = false
        _loginSelectedRole.value = targetRole
        _authStage.value = AuthStage.LOGIN
        val portalName = if (targetRole == UserRole.OWNER) "Seller Hub" else "Buyer Marketplace"
        _bannerMessage.value = "Sign in or register to enter the $portalName."
    }

    fun continueAsGuestBuyer() {
        _selectedPropertyId.value = null
        _isAdminUnlocked.value = false
        _activeRole.value = UserRole.USER
        _loginSelectedRole.value = UserRole.USER
        _currentUserId.value = 1
        _currentUserName.value = "Guest Buyer"
        _currentUserEmail.value = ""
        _authStage.value = AuthStage.AUTHENTICATED
        securityVault.saveUserSession(
            userId = 1,
            fullName = "Guest Buyer",
            email = "",
            role = UserRole.USER.name,
            accessToken = "jwt_guest_buyer_${System.currentTimeMillis()}",
            refreshToken = "refresh_guest_buyer_${System.currentTimeMillis()}"
        )
        EngagementNotificationManager.schedulePeriodicCuteNotifications(appContext, UserRole.USER)
        fireCuteNotification(
            targetRole = UserRole.USER.name,
            title = "Chai le aaye? Chalo dream ghar dekhein ☕🏡",
            message = "Welcome to HMT Estate Himmatnagar! Browse live properties with smart filters."
        )
    }

    fun setAuthStage(stage: AuthStage) {
        _authStage.value = stage
    }

    fun loginWithCredentials(email: String, passwordPlain: String, expectedRole: UserRole) {
        if (email.isBlank() || passwordPlain.isBlank()) {
            _bannerMessage.value = "Please enter your email and password."
            return
        }
        viewModelScope.launch {
            val user = repository.authenticateUser(email, passwordPlain)
            if (user != null) {
                val accountRole = runCatching { UserRole.valueOf(user.role) }.getOrDefault(UserRole.USER)
                if (accountRole != expectedRole && accountRole != UserRole.ADMIN) {
                    val actualPortal = if (accountRole == UserRole.OWNER) "Seller / Owner" else "Buyer"
                    _loginSelectedRole.value = accountRole
                    _bannerMessage.value = "This account is registered as $actualPortal. Switched tab — tap Sign In to continue."
                    return@launch
                }
                _isAdminUnlocked.value = false
                _currentUserId.value = user.id
                _currentUserName.value = user.fullName
                _currentUserEmail.value = user.email
                _activeRole.value = accountRole
                _loginSelectedRole.value = accountRole
                _authStage.value = AuthStage.AUTHENTICATED
                securityVault.saveUserSession(
                    userId = user.id,
                    fullName = user.fullName,
                    email = user.email,
                    role = accountRole.name,
                    accessToken = "jwt_${user.id}_${System.currentTimeMillis()}",
                    refreshToken = "refresh_${user.id}_${System.currentTimeMillis()}"
                )
                EngagementNotificationManager.schedulePeriodicCuteNotifications(appContext, accountRole)
                val firstName = user.fullName.substringBefore(" ")
                val cuteTitle = if (accountRole == UserRole.OWNER) {
                    "Welcome back, $firstName! Seller Hub ready hai 🚀🏢"
                } else {
                    "Swagat hai, $firstName! Chalo dream ghar dekhein 🎉🏡"
                }
                val cuteMsg = if (accountRole == UserRole.OWNER) {
                    "Manage your Himmatnagar listings and buyer visit requests in real time."
                } else {
                    "Explore verified Himmatnagar homes, shops & plots with zero brokerage."
                }
                fireCuteNotification(accountRole.name, cuteTitle, cuteMsg, "WELCOME")
                _bannerMessage.value = "Signed in as ${user.fullName}"
            } else {
                _bannerMessage.value = "Invalid email/password. New here? Tap Create Account."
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
        if (fullName.isBlank() || !email.contains("@") || phone.filter { it.isDigit() }.length < 10 || passwordPlain.length < 6) {
            _bannerMessage.value = "Enter valid full name, email, 10-digit mobile (+91), and 6+ char password."
            return
        }
        val cleanRole = if (role == UserRole.OWNER) UserRole.OWNER else UserRole.USER
        viewModelScope.launch {
            val result = repository.registerUser(fullName, email, phone, passwordPlain, cleanRole, city)
            result.onSuccess { user ->
                _currentUserId.value = user.id
                _currentUserName.value = user.fullName
                _currentUserEmail.value = user.email
                _activeRole.value = cleanRole
                _loginSelectedRole.value = cleanRole
                _authStage.value = AuthStage.EMAIL_VERIFICATION
                securityVault.saveUserSession(
                    userId = user.id,
                    fullName = user.fullName,
                    email = user.email,
                    role = cleanRole.name,
                    accessToken = "jwt_${user.id}_${System.currentTimeMillis()}",
                    refreshToken = "refresh_${user.id}_${System.currentTimeMillis()}"
                )
                _bannerMessage.value = "Account created! Enter OTP to verify ${user.email}."
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "Registration failed"
            }
        }
    }

    fun completeEmailVerification() {
        _authStage.value = AuthStage.AUTHENTICATED
        val role = _activeRole.value
        val firstName = _currentUserName.value.substringBefore(" ")
        EngagementNotificationManager.schedulePeriodicCuteNotifications(appContext, role)
        fireCuteNotification(
            targetRole = role.name,
            title = "Yay $firstName! Account verified 🎉✨",
            message = if (role == UserRole.OWNER) {
                "Your Seller Hub is ready — post your Himmatnagar property with live camera photos!"
            } else {
                "Your Buyer account is live — start exploring Himmatnagar properties now!"
            },
            eventType = "WELCOME"
        )
        _bannerMessage.value = "Verified! Welcome to HMT Estate."
    }

    fun logoutSession() {
        securityVault.clearSession()
        _selectedPropertyId.value = null
        _isAdminUnlocked.value = false
        _currentUserEmail.value = ""
        _currentUserName.value = ""
        _authStage.value = AuthStage.LOGIN
        _bannerMessage.value = "Signed out securely."
    }

    fun toggleCuteNotifications(enabled: Boolean) {
        _cuteNotificationsEnabled.value = enabled
        EngagementNotificationManager.setEngagementEnabled(appContext, enabled, _activeRole.value)
        _bannerMessage.value = if (enabled) {
            "Cute daily property alerts enabled! 🔔✨"
        } else {
            "Daily property alerts paused."
        }
    }

    fun sendCuteEngagementNotificationNow() {
        val role = _activeRole.value
        val template = EngagementNotificationManager.sendInstantCuteNotification(appContext, role)
        viewModelScope.launch {
            repository.recordEngagementNotification(
                targetRole = role.name,
                title = template.title,
                message = template.message,
                eventType = template.category
            )
        }
        _bannerMessage.value = "${template.title}"
    }

    private fun fireCuteNotification(
        targetRole: String,
        title: String,
        message: String,
        eventType: String = "ENGAGEMENT"
    ) {
        if (_cuteNotificationsEnabled.value) {
            EngagementNotificationManager.postSystemNotification(appContext, title, message)
        }
        viewModelScope.launch {
            repository.recordEngagementNotification(
                targetRole = targetRole,
                title = title,
                message = message,
                eventType = eventType
            )
        }
    }

    fun unlockAdminPanel(pin: String): AdminPinCheckResult {
        val result = securityVault.verifyAdminPinWithLockout(pin)
        _adminSecurityState.value = securityVault.getAdminSecurityState()
        when (result) {
            is AdminPinCheckResult.Success -> {
                _isAdminUnlocked.value = true
                _bannerMessage.value = "Admin Panel unlocked."
            }
            is AdminPinCheckResult.WrongPin -> {
                _bannerMessage.value = "Wrong PIN. ${result.remainingTrials} trial(s) left."
            }
            is AdminPinCheckResult.TempBanned15Min -> {
                _bannerMessage.value = "Device banned for 15 minutes due to 3 wrong attempts."
            }
            is AdminPinCheckResult.PermanentlyBanned -> {
                _bannerMessage.value = "Device permanently banned from Admin access."
            }
        }
        return result
    }

    fun refreshAdminSecurityState() {
        _adminSecurityState.value = securityVault.getAdminSecurityState()
    }

    fun lockAdminPanel() {
        _isAdminUnlocked.value = false
        val restoreRole = runCatching { UserRole.valueOf(securityVault.getSavedRole()) }
            .getOrDefault(UserRole.USER)
            .let { if (it == UserRole.ADMIN) UserRole.USER else it }
        _activeRole.value = restoreRole
        if (!securityVault.hasActiveSession()) {
            _authStage.value = AuthStage.LOGIN
        }
        _bannerMessage.value = "Admin Panel locked."
    }

    fun updateAdminPin(newPin: String) {
        if (securityVault.updateAdminPin(newPin)) {
            _bannerMessage.value = "Admin PIN updated securely."
        } else {
            _bannerMessage.value = "PIN must be at least 6 digits/characters."
        }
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
            if (!property.isSaved) {
                fireCuteNotification(
                    targetRole = UserRole.USER.name,
                    title = "Dil aa gaya is property pe? ❤️🏡",
                    message = "'${property.title}' saved! Book a visit before someone else grabs it.",
                    eventType = "FAVORITE_SAVED"
                )
                _bannerMessage.value = "Saved '${property.title}' to Favorites ❤️"
            } else {
                _bannerMessage.value = "Removed '${property.title}' from Favorites"
            }
        }
    }

    fun purchasePropertyUnlock(
        property: PropertyEntity,
        buyerPhone: String,
        isTestBypass: Boolean
    ) {
        val cleanPhone = buyerPhone.trim()
        if (cleanPhone.length < 10) {
            _bannerMessage.value = "Please enter a valid mobile number to unlock contact details."
            return
        }
        val fee = platformConfig.value.buyerUnlockFeeInr
        val orderId = "order_UlkGJ${System.currentTimeMillis().toString().takeLast(6)}"
        val paymentId = if (isTestBypass) {
            "bypass_Ulk${(100000..999999).random()}"
        } else {
            "pay_Ulk${(100000..999999).random()}"
        }
        val signature = SecurityVault.generateRazorpaySignature(orderId, paymentId)

        viewModelScope.launch {
            val res = repository.unlockPropertyContactWithPayment(
                property = property,
                buyerId = _currentUserId.value,
                buyerName = _currentUserName.value,
                buyerEmail = _currentUserEmail.value,
                buyerPhone = cleanPhone,
                feeInr = fee,
                orderId = orderId,
                paymentId = paymentId,
                signature = signature,
                isTestBypass = isTestBypass
            )
            res.onSuccess {
                cloudSyncEngine.pushRealtimeMutation(
                    configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                    action = "BUYER_UNLOCK",
                    payloadJson = JSONObject().apply {
                        put("propertyTitle", property.title)
                        put("locality", "${property.locality}, ${property.city}")
                        put("ownerName", property.ownerName)
                        put("ownerPhone", property.ownerPhone)
                        put("buyerName", _currentUserName.value)
                        put("buyerEmail", _currentUserEmail.value)
                        put("buyerPhone", cleanPhone)
                        put("amountPaidInr", fee)
                        put("paymentMode", if (isTestBypass) "TEST_BYPASS" else "RAZORPAY")
                        put("transactionId", paymentId)
                    }
                )
                fireCuteNotification(
                    targetRole = UserRole.USER.name,
                    title = "Lock khul gaya! Direct owner details ready 🔓🎉",
                    message = "Exact address & owner contact for '${property.title}' are now unlocked.",
                    eventType = "UNLOCK_SUCCESS"
                )
                _bannerMessage.value = "Unlocked! Exact address & owner contact are now visible."
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "Unlock failed."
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
                fireCuteNotification(
                    targetRole = UserRole.USER.name,
                    title = "Date fix ho gayi! 🗓️✨",
                    message = "Visit booked for '${property.title}' on $visitDate ($timeSlot). Get ready!",
                    eventType = "BOOKING_CONFIRMED"
                )
                _bannerMessage.value = "Visit booked for $visitDate ($timeSlot). Owner notified!"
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
            ownerName = property.ownerName,
            ownerPhone = property.ownerPhone,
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
            priceInRupees = property.priceInRupees().toString(),
            securityDepositRupees = property.securityDepositInRupees().takeIf { it > 0L }?.toString().orEmpty(),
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
            capturedPhotoUris = property.photoUriList(),
            imageKey = property.imageKey
        )
    }

    fun resetWizard() {
        _wizardDraft.value = OwnerWizardDraft()
    }

    fun completeRazorpayAndPublishWizard(
        isTestBypass: Boolean = false,
        onSuccess: () -> Unit
    ) {
        val draft = _wizardDraft.value
        if (draft.title.isBlank()) {
            _bannerMessage.value = "Please enter a property title in Step 1."
            return
        }
        val priceRupees = draft.priceInRupees.filter { it.isDigit() }.toLongOrNull() ?: 0L
        if (priceRupees <= 0L) {
            _bannerMessage.value = "Please enter a valid price in ₹ in Step 3."
            return
        }
        val minPhotos = PropertyCategories.requiredMinPhotos(draft.propertyCategory)
        if (draft.capturedPhotoUris.size < minPhotos) {
            val typeLabel = if (minPhotos == 2) "shop" else "home/property"
            _bannerMessage.value = "Capture at least $minPhotos camera photos for your $typeLabel in Step 5."
            return
        }

        val config = platformConfig.value
        val finalFee = config.standardListingFeeInr // ₹1,500 Registration Fee

        val orderId = "order_RegGJ${System.currentTimeMillis().toString().takeLast(6)}"
        val paymentId = if (isTestBypass) {
            "bypass_Reg${(100000..999999).random()}"
        } else {
            "pay_Reg${(100000..999999).random()}"
        }
        val signature = SecurityVault.generateRazorpaySignature(orderId, paymentId)

        val area = draft.areaSqFt.filter { it.isDigit() }.toIntOrNull()?.coerceAtLeast(50) ?: 1000
        val priceInLakhsInternal = priceRupees / 100000.0
        val depositRupees = draft.securityDepositRupees.filter { it.isDigit() }.toLongOrNull() ?: 0L
        val depositInLakhsInternal = depositRupees / 100000.0
        val maint = draft.maintenanceInr.filter { it.isDigit() }.toIntOrNull() ?: 0
        val bhkLabel = if (PropertyCategories.requiresBedrooms(draft.propertyCategory)) {
            "${draft.bedrooms} BHK"
        } else if (PropertyCategories.isPlotOrLand(draft.propertyCategory)) {
            "NA Plot"
        } else {
            draft.propertyCategory
        }
        val photoLabelsCsv = draft.capturedPhotoUris.indices.joinToString(",") { "Camera Photo ${it + 1}" }

        val entity = PropertyEntity(
            id = draft.editingPropertyId ?: 0,
            ownerId = _currentUserId.value,
            ownerName = draft.ownerName.trim().ifBlank { _currentUserName.value },
            ownerPhone = draft.ownerPhone.trim(),
            ownerEmail = _currentUserEmail.value,
            title = draft.title.trim(),
            projectTitle = draft.projectTitle.trim().ifBlank { draft.locality },
            builderName = draft.ownerName.trim().ifBlank { _currentUserName.value },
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
            priceInLakhs = priceInLakhsInternal,
            securityDepositLakhs = depositInLakhsInternal,
            isNegotiable = draft.isNegotiable,
            carpetAreaSqFt = area,
            superBuiltUpSqFt = (area * 1.2).toInt(),
            facingDirection = "East (Vaastu Ideal)",
            isVaastuCompliant = true,
            reraId = draft.reraId.trim(),
            possessionStatus = "Ready to Move • Verified Owner Listing",
            floorInfo = draft.floorNumber,
            furnishingStatus = draft.furnishingStatus,
            parkingCount = if (draft.parkingAvailable) 2 else 0,
            maintenancePerMonth = maint,
            amenitiesCsv = draft.selectedAmenities.joinToString(","),
            highlights = draft.description.ifBlank {
                "Direct owner property in ${draft.locality}, ${draft.city} with clear title."
            },
            landmarkDistance = "Prime connectivity in ${draft.locality}, ${draft.city}",
            imageKey = draft.imageKey,
            photoUrisCsv = draft.capturedPhotoUris.joinToString(","),
            photoAnglesCsv = photoLabelsCsv,
            moderationStatus = "ACTIVE",
            isVerified = true,
            isFeatured = draft.selectedPlanType.contains("Featured"),
            isUserListed = true
        )

        viewModelScope.launch {
            val res = repository.createOwnerPropertyWithPayment(
                property = entity,
                planType = "Owner Registration (₹$finalFee)",
                baseFeeInr = finalFee,
                razorpayOrderId = orderId,
                razorpayPaymentId = paymentId,
                signature = signature,
                isTestBypass = isTestBypass
            )
            res.onSuccess {
                val pushResult = cloudSyncEngine.pushRealtimeMutation(
                    configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                    action = "CREATE_PROPERTY",
                    payloadJson = JSONObject().apply {
                        put("title", entity.title)
                        put("projectTitle", entity.projectTitle)
                        put("ownerName", entity.ownerName)
                        put("ownerPhone", entity.ownerPhone)
                        put("ownerEmail", entity.ownerEmail)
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
                        put("moderationStatus", "ACTIVE")
                        put("isVerified", true)
                        put("isFeatured", entity.isFeatured)
                        put("registrationFeeInr", finalFee)
                        put("paymentMode", if (isTestBypass) "TEST_BYPASS" else "RAZORPAY")
                    }
                )
                if (pushResult.success) {
                    _cloudSyncState.value = cloudSyncEngine.pullRealtimeSnapshot(platformConfig.value.vercelBackendUrl)
                }
                _wizardDraft.value = OwnerWizardDraft()
                fireCuteNotification(
                    targetRole = UserRole.OWNER.name,
                    title = "Boom! Your property is LIVE! 🚀🏡",
                    message = "'${entity.title}' is now visible to Himmatnagar buyers in real time!",
                    eventType = "PROPERTY_LIVE"
                )
                _bannerMessage.value = if (pushResult.success) {
                    "Property '${entity.title}' is now LIVE on Buyer side & synced to cloud!"
                } else {
                    "Property '${entity.title}' is LIVE on Buyer side! (Cloud sync pending: ${pushResult.message})"
                }
                onSuccess()
            }.onFailure { err ->
                _bannerMessage.value = err.message ?: "Listing submission failed."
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
                cloudSyncEngine.pushRealtimeMutation(
                    configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                    action = "TOGGLE_FEATURED",
                    payloadJson = JSONObject().apply {
                        put("title", property.title)
                        put("isFeatured", true)
                    }
                )
            }
            _bannerMessage.value = "'${property.title}' upgraded to Featured Spotlight!"
        }
    }

    fun deleteOwnerProperty(property: PropertyEntity) {
        viewModelScope.launch {
            repository.deleteProperty(property.id)
            cloudSyncEngine.pushRealtimeMutation(
                configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                action = "DELETE_PROPERTY",
                payloadJson = JSONObject().apply {
                    put("remoteId", property.remoteId)
                    put("title", property.title)
                }
            )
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
            _bannerMessage.value = "Approved & Published '${property.title}' to Live Cloud!"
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
            val nextFeatured = !property.isFeatured
            repository.toggleFeaturedProperty(property)
            cloudSyncEngine.pushRealtimeMutation(
                configuredBaseUrl = platformConfig.value.vercelBackendUrl,
                action = "TOGGLE_FEATURED",
                payloadJson = JSONObject().apply {
                    put("title", property.title)
                    put("isFeatured", nextFeatured)
                }
            )
            _bannerMessage.value = "Updated featured status for '${property.title}'."
        }
    }

    fun adminUpdateConfig(
        ownerRegistrationFee: Int,
        buyerUnlockFee: Int,
        validityDays: Int,
        testingBypassEnabled: Boolean,
        vercelUrl: String = platformConfig.value.vercelBackendUrl,
        razorpayKey: String = platformConfig.value.razorpayKeyId
    ) {
        viewModelScope.launch {
            repository.updatePlatformConfig(
                PlatformConfigEntity(
                    id = 1,
                    standardListingFeeInr = ownerRegistrationFee,
                    featuredListingFeeInr = ownerRegistrationFee,
                    buyerUnlockFeeInr = buyerUnlockFee,
                    renewalFeeInr = platformConfig.value.renewalFeeInr,
                    listingValidityDays = validityDays,
                    promoDiscountPercent = 0,
                    testingBypassEnabled = testingBypassEnabled,
                    vercelBackendUrl = vercelUrl.trim(),
                    razorpayKeyId = razorpayKey.trim()
                )
            )
            _cloudSyncState.value = cloudSyncEngine.pullRealtimeSnapshot(vercelUrl.trim())
            _bannerMessage.value = "Saved config & synced (${_cloudSyncState.value.statusBadge})."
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
            val appCtx = context.applicationContext
            val db = VastumDatabase.getInstance(appCtx)
            val dao = db.vastumDao()
            val repo = VastumRepository(dao)
            val vault = SecurityVault(appCtx)
            val syncEngine = PrismaCloudSyncEngine(dao, vault)
            return VastumViewModel(appCtx, repo, vault, syncEngine) as T
        }
    }
}
