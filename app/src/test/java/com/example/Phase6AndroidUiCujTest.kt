package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PrismaCloudSyncEngine
import com.example.data.PropertyEntity
import com.example.data.UserRole
import com.example.data.VastumDatabase
import com.example.data.VastumRepository
import com.example.security.SecurityVault
import com.example.ui.AuthFlowScreen
import com.example.ui.AuthStage
import com.example.ui.PropertyFilterState
import com.example.ui.RoleSwitcherTopBar
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 6 Android UI & Critical User Journey (CUJ) Robolectric + Compose UI Test Suite.
 * Validates:
 * 1. CUJ 1: Cars24/CarDekho-style Dedicated Role-Separated Login & Registration Compose UI (`AuthFlowScreen` & `RoleSwitcherTopBar`)
 * 2. CUJ 2: Multi-dimension Buyer Filter State & 0-Bathroom Commercial Shop / Direct INR Formatting
 * 3. CUJ 3: Multi-Page Cursor Pagination (`/api/v1/properties?cursor=...`) & PostgreSQL Soft-Delete Reconciliation into Room
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase6AndroidUiCujTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: VastumDatabase
    private lateinit var repository: VastumRepository
    private lateinit var securityVault: SecurityVault

    @Before
    fun setUp() {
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
    fun `CUJ 1 - Role-separated login and registration Compose UI prevents Buyer and Seller mixing`() {
        var currentStage by mutableStateOf(AuthStage.LOGIN)
        var currentRole by mutableStateOf(UserRole.USER)
        var submittedEmail = ""
        var submittedRole = UserRole.USER
        var registeredName = ""
        var registeredCity = ""

        composeTestRule.setContent {
            MyApplicationTheme(darkTheme = false) {
                AuthFlowScreen(
                    authStage = currentStage,
                    selectedPortalRole = currentRole,
                    isDarkTheme = false,
                    onToggleTheme = {},
                    onSelectPortalRole = { currentRole = it },
                    onStageChange = { currentStage = it },
                    onLogin = { email, _, role ->
                        submittedEmail = email
                        submittedRole = role
                    },
                    onRegister = { name, email, _, _, role, city ->
                        registeredName = name
                        submittedEmail = email
                        submittedRole = role
                        registeredCity = city
                    },
                    onVerifyEmail = {},
                    onContinueAsGuestBuyer = {},
                    onSecretAdminTrigger = {}
                )
            }
        }

        // Verify login screen and both Buyer/Seller portal cards are displayed
        composeTestRule.onNodeWithTag("dedicated_login_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("portal_choice_buyer").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("portal_choice_seller").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("login_submit_button").performScrollTo().assertIsDisplayed()

        // Switch to Seller Hub ("Sell / List")
        composeTestRule.onNodeWithTag("portal_choice_seller").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(UserRole.OWNER, currentRole)
        composeTestRule.onNodeWithTag("login_submit_button").performScrollTo().assertIsDisplayed()

        // Switch to Create Account tab and register a Himmatnagar Seller
        composeTestRule.onNodeWithTag("auth_tab_register").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(AuthStage.REGISTER, currentStage)

        composeTestRule.onNodeWithTag("register_name_input").performScrollTo().performTextInput("Kiranbhai Patel")
        composeTestRule.onNodeWithTag("login_email_input").performScrollTo().performTextInput("kiran.seller@hmtestate.in")
        composeTestRule.onNodeWithTag("register_phone_input").performScrollTo().performTextInput("+91 98250 77889")
        composeTestRule.onNodeWithTag("login_password_input").performScrollTo().performTextInput("SellerPass@2026")
        composeTestRule.onNodeWithTag("register_submit_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals("Kiranbhai Patel", registeredName)
        assertEquals("kiran.seller@hmtestate.in", submittedEmail)
        assertEquals(UserRole.OWNER, submittedRole)
        assertEquals("Himmatnagar", registeredCity)
    }

    @Test
    fun `CUJ 2 - RoleSwitcherTopBar displays distinct Buyer vs Seller badge and 13-dimension filter state`() {
        var activePortal by mutableStateOf(UserRole.USER)
        var secretAdminTriggered = false

        composeTestRule.setContent {
            MyApplicationTheme(darkTheme = false) {
                RoleSwitcherTopBar(
                    activeRole = activePortal,
                    unreadCount = 3,
                    isDarkTheme = false,
                    onToggleTheme = {},
                    onOpenNotifications = {},
                    onSecretAdminTrigger = { secretAdminTriggered = true }
                )
            }
        }

        composeTestRule.onNodeWithText("BUYER").assertIsDisplayed()
        composeTestRule.onNodeWithText("3").assertIsDisplayed()

        // Switch portal role to OWNER and verify SELLER HUB badge
        activePortal = UserRole.OWNER
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SELLER HUB").assertIsDisplayed()

        // Verify 5-tap secret Admin trigger on HMT Estate header
        repeat(5) {
            composeTestRule.onNodeWithTag("hmt_brand_header").performClick()
        }
        composeTestRule.waitForIdle()
        assertTrue(secretAdminTriggered)

        // Verify all 13 buyer filter dimensions are tracked in PropertyFilterState
        val fullFilter = PropertyFilterState(
            searchQuery = "Civil Circle",
            selectedLocality = "Civil Circle",
            listingMode = "BUY",
            selectedCategory = "Shops",
            minBudgetInr = 1500000L,
            maxBudgetInr = 6500000L,
            minAreaSqFt = 350,
            selectedBedrooms = 0,
            selectedBathrooms = 0,
            furnishingStatus = "Unfurnished",
            verifiedOnly = true,
            featuredOnly = true,
            vaastuOnly = true
        )
        assertEquals(13, fullFilter.activeFilterCount())
    }

    @Test
    fun `CUJ 3 - Multi-page cursor pagination syncs PostgreSQL pages into Room and reconciles soft deletes`() = runBlocking {
        // Seed a stale local property with remoteId "uuid-stale-removed" that no longer exists on PostgreSQL
        db.vastumDao().insertProperty(
            PropertyEntity(
                remoteId = "uuid-stale-removed",
                ownerId = 2,
                ownerName = "Old Seller",
                ownerPhone = "+91 98250 00000",
                ownerEmail = "old@hmtestate.in",
                title = "Removed Old Listing",
                projectTitle = "Old Project",
                builderName = "Old Seller",
                city = "Himmatnagar",
                locality = "Motipura",
                fullAddress = "Motipura, Himmatnagar",
                pinCode = "383001",
                latitude = 23.5969,
                longitude = 72.9698,
                listingMode = "BUY",
                propertyType = "Shops",
                bhkConfig = "Shops",
                bedrooms = 0,
                bathrooms = 0,
                priceInLakhs = 25.0,
                carpetAreaSqFt = 400,
                superBuiltUpSqFt = 480,
                facingDirection = "East",
                isVaastuCompliant = true,
                reraId = "",
                possessionStatus = "Ready",
                floorInfo = "Ground",
                furnishingStatus = "Unfurnished",
                parkingCount = 1,
                maintenancePerMonth = 500,
                amenitiesCsv = "Parking",
                highlights = "Stale listing",
                landmarkDistance = "Motipura",
                imageKey = "APARTMENT",
                photoUrisCsv = "file:///tmp/1.jpg,file:///tmp/2.jpg",
                photoAnglesCsv = "Front,Inside"
            )
        )

        // Mock OkHttpClient returning 2 cursor-paginated pages from /api/v1/properties
        val mockHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val jsonBody = if (url.contains("cursor=uuid-page1-last")) {
                    """
                    {
                      "success": true,
                      "data": [
                        {
                          "id": "uuid-page2-shop",
                          "title": "Civil Circle 0-Bath Showroom",
                          "projectTitle": "Civil Plaza",
                          "propertyCategory": "Shops",
                          "listingType": "BUY",
                          "areaSqFt": 520,
                          "bedrooms": 0,
                          "bathrooms": 0,
                          "priceInr": 3250000,
                          "locality": "Civil Circle",
                          "fullAddress": "Shop 8, Civil Circle, Himmatnagar",
                          "pinCode": "383001",
                          "moderationStatus": "ACTIVE",
                          "isVerified": true,
                          "isFeatured": true,
                          "images": [
                            {"cdnUrl": "https://cdn.hmtestate.in/shop1.jpg", "angleLabel": "Front Facade"},
                            {"cdnUrl": "https://cdn.hmtestate.in/shop2.jpg", "angleLabel": "Interior"}
                          ]
                        }
                      ],
                      "pagination": {
                        "hasMore": false,
                        "nextCursor": null,
                        "totalCount": 2
                      }
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "success": true,
                      "data": [
                        {
                          "id": "uuid-page1-last",
                          "title": "Mahavirnagar 3 BHK Luxury Flat",
                          "projectTitle": "Mahavir Greens",
                          "propertyCategory": "Flats",
                          "listingType": "BUY",
                          "areaSqFt": 1450,
                          "bedrooms": 3,
                          "bathrooms": 3,
                          "priceInr": 4800000,
                          "locality": "Mahavirnagar",
                          "fullAddress": "Flat 401, Mahavir Greens, Himmatnagar",
                          "pinCode": "383001",
                          "moderationStatus": "ACTIVE",
                          "isVerified": true,
                          "isFeatured": false,
                          "images": [
                            {"cdnUrl": "https://cdn.hmtestate.in/f1.jpg", "angleLabel": "Front"},
                            {"cdnUrl": "https://cdn.hmtestate.in/f2.jpg", "angleLabel": "Living"},
                            {"cdnUrl": "https://cdn.hmtestate.in/f3.jpg", "angleLabel": "Kitchen"},
                            {"cdnUrl": "https://cdn.hmtestate.in/f4.jpg", "angleLabel": "Bedroom"}
                          ]
                        }
                      ],
                      "pagination": {
                        "hasMore": true,
                        "nextCursor": "uuid-page1-last",
                        "totalCount": 2
                      }
                    }
                    """.trimIndent()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(jsonBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val syncEngine = PrismaCloudSyncEngine(
            dao = db.vastumDao(),
            securityVault = securityVault,
            httpClientOverride = mockHttpClient
        )

        val syncState = syncEngine.pullRealtimeSnapshot("https://backend-kappa-eosin-51.vercel.app/api/")
        assertTrue(syncState.isConnectedToCloud)
        assertFalse(syncState.hasMorePages)

        // Reconcile soft-deletes across the 2 active remote IDs
        syncEngine.reconcileSoftDeletedRemoteProperties(
            activeRemoteIds = setOf("uuid-page1-last", "uuid-page2-shop")
        )

        val activeProps = repository.allProperties.first()
        assertEquals(2, activeProps.size)
        val syncedShop = activeProps.first { it.remoteId == "uuid-page2-shop" }
        assertEquals(0, syncedShop.bathrooms)
        assertEquals("₹32,50,000", syncedShop.formattedPrice())
        assertFalse(syncedShop.formattedPrice().contains("Lakh", ignoreCase = true))
    }
}
