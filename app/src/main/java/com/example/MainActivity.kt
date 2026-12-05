package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CurrencyRupee
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.UserRole
import com.example.ui.AdminOverviewAndModerationScreen
import com.example.ui.AdminPlatformConfigScreen
import com.example.ui.AdminUsersAndRevenueScreen
import com.example.ui.AuthFlowScreen
import com.example.ui.AuthStage
import com.example.ui.CustomerBookingsScreen
import com.example.ui.CustomerExploreAndMapScreen
import com.example.ui.CustomerFavoritesScreen
import com.example.ui.CustomerHomeScreen
import com.example.ui.NotificationsDialog
import com.example.ui.OwnerAddPropertyWizardScreen
import com.example.ui.OwnerBookingsManagementScreen
import com.example.ui.OwnerDashboardScreen
import com.example.ui.OwnerMyPropertiesScreen
import com.example.ui.ProfileAndSecurityScreen
import com.example.ui.PropertyDetailModalScreen
import com.example.ui.RoleSwitcherTopBar
import com.example.ui.VastumViewModel
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val vastumViewModel: VastumViewModel = viewModel(
                factory = VastumViewModel.Factory(context)
            )
            val darkModeOverride by vastumViewModel.isDarkModeOverride.collectAsStateWithLifecycle()
            val useDark = darkModeOverride ?: isSystemInDarkTheme()

            MyApplicationTheme(darkTheme = useDark) {
                VastumEstateMarketplaceApp(
                    viewModel = vastumViewModel,
                    isDarkTheme = useDark
                )
            }
        }
    }
}

private data class NavTabItem(
    val title: String,
    val icon: ImageVector,
    val tag: String
)

@Composable
fun VastumEstateMarketplaceApp(
    viewModel: VastumViewModel,
    isDarkTheme: Boolean = false
) {
    val authStage by viewModel.authStage.collectAsStateWithLifecycle()
    val activeRole by viewModel.activeRole.collectAsStateWithLifecycle()
    val currentUserName by viewModel.currentUserName.collectAsStateWithLifecycle()
    val currentUserEmail by viewModel.currentUserEmail.collectAsStateWithLifecycle()
    val filterState by viewModel.filterState.collectAsStateWithLifecycle()
    val selectedPropertyId by viewModel.selectedPropertyId.collectAsStateWithLifecycle()
    val wizardDraft by viewModel.wizardDraft.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val isDarkModeOverride by viewModel.isDarkModeOverride.collectAsStateWithLifecycle()

    val allProperties by viewModel.allProperties.collectAsStateWithLifecycle()
    val filteredCustomerProperties by viewModel.filteredCustomerProperties.collectAsStateWithLifecycle()
    val savedProperties by viewModel.savedProperties.collectAsStateWithLifecycle()
    val allSiteVisits by viewModel.allSiteVisits.collectAsStateWithLifecycle()
    val allUsers by viewModel.allUsers.collectAsStateWithLifecycle()
    val allPayments by viewModel.allPayments.collectAsStateWithLifecycle()
    val allNotifications by viewModel.allNotifications.collectAsStateWithLifecycle()
    val platformConfig by viewModel.platformConfig.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()

    var selectedTabIndex by remember(activeRole) { mutableIntStateOf(0) }
    var showNotificationsModal by remember { mutableStateOf(false) }

    val selectedProperty = remember(allProperties, selectedPropertyId) {
        allProperties.firstOrNull { it.id == selectedPropertyId }
    }

    BackHandler(enabled = selectedProperty != null || selectedTabIndex != 0 || authStage != AuthStage.AUTHENTICATED) {
        when {
            selectedProperty != null -> viewModel.selectProperty(null)
            authStage != AuthStage.AUTHENTICATED -> viewModel.setAuthStage(AuthStage.AUTHENTICATED)
            selectedTabIndex != 0 -> selectedTabIndex = 0
        }
    }

    // Concise 1-word labels ensure every tab fits cleanly in a single line on every phone size
    val navItems = remember(activeRole) {
        when (activeRole) {
            UserRole.USER -> listOf(
                NavTabItem("Home", Icons.Default.Home, "nav_user_home"),
                NavTabItem("Search", Icons.Default.Explore, "nav_user_explore"),
                NavTabItem("Saved", Icons.Default.Favorite, "nav_user_favorites"),
                NavTabItem("Visits", Icons.Default.CalendarMonth, "nav_user_bookings"),
                NavTabItem("Profile", Icons.Default.Person, "nav_user_profile")
            )
            UserRole.OWNER -> listOf(
                NavTabItem("Home", Icons.Default.Dashboard, "nav_owner_dashboard"),
                NavTabItem("Listings", Icons.Default.Apartment, "nav_owner_properties"),
                NavTabItem("Post", Icons.Default.AddBusiness, "nav_owner_add"),
                NavTabItem("Visits", Icons.Default.CalendarMonth, "nav_owner_bookings"),
                NavTabItem("Profile", Icons.Default.Person, "nav_owner_profile")
            )
            UserRole.ADMIN -> listOf(
                NavTabItem("Review", Icons.Default.AdminPanelSettings, "nav_admin_moderation"),
                NavTabItem("Payments", Icons.Default.CurrencyRupee, "nav_admin_revenue"),
                NavTabItem("Config", Icons.Default.Settings, "nav_admin_config"),
                NavTabItem("Profile", Icons.Default.Person, "nav_admin_profile")
            )
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            RoleSwitcherTopBar(
                activeRole = activeRole,
                unreadCount = allNotifications.count { !it.isRead },
                isDarkTheme = isDarkTheme,
                onToggleTheme = { viewModel.toggleDarkMode(!isDarkTheme) },
                onSelectRole = { role ->
                    viewModel.selectProperty(null)
                    viewModel.setAuthStage(AuthStage.AUTHENTICATED)
                    viewModel.switchRole(role)
                },
                onOpenNotifications = { showNotificationsModal = true },
                onOpenAuthPortal = {
                    viewModel.selectProperty(null)
                    viewModel.setAuthStage(AuthStage.ONBOARDING)
                }
            )
        },
        bottomBar = {
            if (authStage == AuthStage.AUTHENTICATED && selectedProperty == null) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    navItems.forEachIndexed { index, item ->
                        NavigationBarItem(
                            selected = selectedTabIndex == index,
                            onClick = { selectedTabIndex = index },
                            icon = { Icon(item.icon, contentDescription = item.title) },
                            label = {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier.testTag(item.tag)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            bannerMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.dismissBanner() }) {
                            Text("OK", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
            ) {
                if (authStage != AuthStage.AUTHENTICATED) {
                    AuthFlowScreen(
                        authStage = authStage,
                        onStageChange = { viewModel.setAuthStage(it) },
                        onLogin = { email, pass -> viewModel.loginWithCredentials(email, pass) },
                        onRegister = { name, email, phone, pass, role, city ->
                            viewModel.registerAccount(name, email, phone, pass, role, city)
                        },
                        onVerifyEmail = { viewModel.completeEmailVerification() },
                        onDemoQuickAccess = { role ->
                            viewModel.switchRole(role)
                            viewModel.setAuthStage(AuthStage.AUTHENTICATED)
                        }
                    )
                } else if (selectedProperty != null) {
                    val similar = remember(allProperties, selectedProperty) {
                        allProperties.filter {
                            it.id != selectedProperty.id &&
                                it.moderationStatus == "ACTIVE" &&
                                (it.city == selectedProperty.city || it.propertyType == selectedProperty.propertyType)
                        }
                    }
                    PropertyDetailModalScreen(
                        property = selectedProperty,
                        similarProperties = similar,
                        onBack = { viewModel.selectProperty(null) },
                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                        onBookVisit = { date, slot, mode, notes ->
                            viewModel.submitVisitBooking(
                                property = selectedProperty,
                                visitDate = date,
                                timeSlot = slot,
                                visitMode = mode,
                                notes = notes,
                                onComplete = {}
                            )
                        },
                        onSelectSimilar = { viewModel.selectProperty(it.id) }
                    )
                } else {
                    when (activeRole) {
                        UserRole.USER -> {
                            when (selectedTabIndex) {
                                0 -> CustomerHomeScreen(
                                    properties = filteredCustomerProperties,
                                    filterState = filterState,
                                    onUpdateFilter = { viewModel.updateFilter(it) },
                                    onSelectProperty = { viewModel.selectProperty(it.id) },
                                    onToggleFavorite = { viewModel.toggleFavorite(it) },
                                    onNavigateToExplore = { selectedTabIndex = 1 }
                                )
                                1 -> CustomerExploreAndMapScreen(
                                    properties = filteredCustomerProperties,
                                    filterState = filterState,
                                    onUpdateFilter = { viewModel.updateFilter(it) },
                                    onResetFilters = { viewModel.resetFilters() },
                                    onSelectProperty = { viewModel.selectProperty(it.id) },
                                    onToggleFavorite = { viewModel.toggleFavorite(it) }
                                )
                                2 -> CustomerFavoritesScreen(
                                    savedProperties = savedProperties,
                                    onSelectProperty = { viewModel.selectProperty(it.id) },
                                    onToggleFavorite = { viewModel.toggleFavorite(it) }
                                )
                                3 -> CustomerBookingsScreen(
                                    visits = allSiteVisits,
                                    onCancelVisit = { viewModel.updateVisitStatus(it, "Cancelled") },
                                    onRescheduleVisit = { visit, newDate, newSlot ->
                                        viewModel.rescheduleVisit(visit, newDate, newSlot)
                                    }
                                )
                                else -> ProfileAndSecurityScreen(
                                    userName = currentUserName,
                                    userEmail = currentUserEmail,
                                    activeRole = activeRole,
                                    securityStatus = viewModel.securityStatus,
                                    isDarkModeOverride = isDarkModeOverride,
                                    onSwitchRole = { viewModel.switchRole(it) },
                                    onToggleDarkMode = { viewModel.toggleDarkMode(it) },
                                    onOpenAuthStage = { viewModel.setAuthStage(it) },
                                    onLogout = { viewModel.logoutSession() },
                                    onShowMessage = { viewModel.showMessage(it) }
                                )
                            }
                        }

                        UserRole.OWNER -> {
                            when (selectedTabIndex) {
                                0 -> OwnerDashboardScreen(
                                    allProperties = allProperties,
                                    allVisits = allSiteVisits,
                                    allPayments = allPayments,
                                    onStartAddProperty = {
                                        viewModel.resetWizard()
                                        selectedTabIndex = 2
                                    },
                                    onOpenMyProperties = { selectedTabIndex = 1 },
                                    onOpenVisitRequests = { selectedTabIndex = 3 }
                                )
                                1 -> OwnerMyPropertiesScreen(
                                    properties = allProperties,
                                    onEditProperty = { prop ->
                                        viewModel.startEditingProperty(prop)
                                        selectedTabIndex = 2
                                    },
                                    onToggleDeactivate = { prop ->
                                        val next = if (prop.moderationStatus == "ACTIVE") "DEACTIVATED" else "ACTIVE"
                                        viewModel.changeOwnerPropertyStatus(prop, next)
                                    },
                                    onRenewProperty = { prop ->
                                        viewModel.changeOwnerPropertyStatus(prop, "ACTIVE")
                                    },
                                    onUpgradeFeatured = { prop ->
                                        viewModel.upgradeOwnerPropertyToFeatured(prop)
                                    },
                                    onDeleteProperty = { prop ->
                                        viewModel.deleteOwnerProperty(prop)
                                    }
                                )
                                2 -> OwnerAddPropertyWizardScreen(
                                    draft = wizardDraft,
                                    platformConfig = platformConfig,
                                    onUpdateDraft = { viewModel.updateWizard(it) },
                                    onCompleteRazorpayPublish = {
                                        viewModel.completeRazorpayAndPublishWizard(
                                            onSuccess = { selectedTabIndex = 1 }
                                        )
                                    },
                                    onShowMessage = { viewModel.showMessage(it) }
                                )
                                3 -> OwnerBookingsManagementScreen(
                                    visits = allSiteVisits,
                                    onAcceptVisit = {
                                        viewModel.updateVisitStatus(
                                            it,
                                            "Confirmed",
                                            "Confirmed by Owner."
                                        )
                                    },
                                    onRejectVisit = {
                                        viewModel.updateVisitStatus(
                                            it,
                                            "Rejected",
                                            "Slot unavailable; please reschedule."
                                        )
                                    },
                                    onCompleteVisit = {
                                        viewModel.updateVisitStatus(it, "Completed")
                                    }
                                )
                                else -> ProfileAndSecurityScreen(
                                    userName = currentUserName,
                                    userEmail = currentUserEmail,
                                    activeRole = activeRole,
                                    securityStatus = viewModel.securityStatus,
                                    isDarkModeOverride = isDarkModeOverride,
                                    onSwitchRole = { viewModel.switchRole(it) },
                                    onToggleDarkMode = { viewModel.toggleDarkMode(it) },
                                    onOpenAuthStage = { viewModel.setAuthStage(it) },
                                    onLogout = { viewModel.logoutSession() },
                                    onShowMessage = { viewModel.showMessage(it) }
                                )
                            }
                        }

                        UserRole.ADMIN -> {
                            when (selectedTabIndex) {
                                0 -> AdminOverviewAndModerationScreen(
                                    users = allUsers,
                                    properties = allProperties,
                                    visits = allSiteVisits,
                                    payments = allPayments,
                                    onApproveProperty = { viewModel.adminApproveProperty(it) },
                                    onRejectProperty = { prop, reason ->
                                        viewModel.adminRejectProperty(prop, reason)
                                    },
                                    onToggleFeatured = { viewModel.adminToggleFeatured(it) },
                                    onRemoveProperty = { viewModel.deleteOwnerProperty(it) }
                                )
                                1 -> AdminUsersAndRevenueScreen(
                                    users = allUsers,
                                    payments = allPayments,
                                    onToggleUserSuspend = { viewModel.adminToggleUserSuspension(it) },
                                    onRefundPayment = { viewModel.adminRefundPayment(it) },
                                    onExportReport = {
                                        viewModel.showMessage("Exported GST Revenue Report CSV.")
                                    }
                                )
                                2 -> AdminPlatformConfigScreen(
                                    config = platformConfig,
                                    cloudSyncState = cloudSyncState,
                                    onSyncNow = { viewModel.triggerInstantCloudSync() },
                                    onSaveConfig = { std, feat, renew, days, promo, vercelUrl, rzpKey ->
                                        viewModel.adminUpdateConfig(std, feat, renew, days, promo, vercelUrl, rzpKey)
                                    }
                                )
                                else -> ProfileAndSecurityScreen(
                                    userName = currentUserName,
                                    userEmail = currentUserEmail,
                                    activeRole = activeRole,
                                    securityStatus = viewModel.securityStatus,
                                    isDarkModeOverride = isDarkModeOverride,
                                    onSwitchRole = { viewModel.switchRole(it) },
                                    onToggleDarkMode = { viewModel.toggleDarkMode(it) },
                                    onOpenAuthStage = { viewModel.setAuthStage(it) },
                                    onLogout = { viewModel.logoutSession() },
                                    onShowMessage = { viewModel.showMessage(it) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNotificationsModal) {
        NotificationsDialog(
            notifications = allNotifications,
            onMarkAllRead = { viewModel.markAllNotificationsRead() },
            onDismiss = { showNotificationsModal = false }
        )
    }
}
