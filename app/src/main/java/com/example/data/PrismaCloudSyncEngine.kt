package com.example.data

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class PrismaCloudSyncState(
    val isConnectedToCloud: Boolean = false,
    val statusBadge: String = "Prisma PostgreSQL • Local Cache Ready (Await Vercel URL)",
    val lastSyncedTime: String = "Not synced yet",
    val activeBackendUrl: String = "https://backend-kappa-eosin-51.vercel.app/api/",
    val remotePropertyCount: Int = 0
)

/**
 * Real-time two-way synchronization engine connecting the Android app to the
 * Vercel Serverless + Prisma PostgreSQL backend (/api/realtime/snapshot & /api/realtime/push).
 * Works seamlessly from anywhere once the Vercel URL is configured, while keeping
 * offline-first Room persistence active so the app never blocks or crashes when offline.
 */
class PrismaCloudSyncEngine(private val dao: VastumDao) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun normalizeBaseUrl(configuredUrl: String): String {
        val candidate = configuredUrl.trim().ifBlank {
            com.example.security.EnvConfig.backendBaseUrl
        }
        return if (candidate.endsWith("/")) candidate else "$candidate/"
    }

    private fun nowTimeFormatted(): String {
        return SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())
    }

    /**
     * Pulls the latest real-time snapshot from Prisma PostgreSQL (/api/realtime/snapshot)
     * and upserts remote Himmatnagar properties & visit bookings into local Room.
     */
    suspend fun pullRealtimeSnapshot(configuredBaseUrl: String): PrismaCloudSyncState = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(configuredBaseUrl)
        val snapshotUrl = "${baseUrl}realtime/snapshot"

        // Enforce HTTPS when EnvConfig.enforceHttpsOnly is enabled
        if (com.example.security.EnvConfig.enforceHttpsOnly && !com.example.security.EnvConfig.isHttpsUrl(baseUrl)) {
            return@withContext PrismaCloudSyncState(
                isConnectedToCloud = false,
                statusBadge = "Security Blocked: Non-HTTPS Backend URL Rejected",
                lastSyncedTime = nowTimeFormatted(),
                activeBackendUrl = baseUrl,
                remotePropertyCount = dao.getPropertyCount()
            )
        }

        // Skip network call if still using the default placeholder domain before user deploys to Vercel
        if (baseUrl.contains("vastum-himmatnagar.vercel.app") || baseUrl.contains("api.vastumestate.in")) {
            return@withContext PrismaCloudSyncState(
                isConnectedToCloud = false,
                statusBadge = "Prisma PostgreSQL (db.prisma.io) Ready • Add Your Vercel URL",
                lastSyncedTime = nowTimeFormatted(),
                activeBackendUrl = baseUrl,
                remotePropertyCount = dao.getPropertyCount()
            )
        }

        try {
            val request = Request.Builder()
                .url(snapshotUrl)
                .header("Accept", "application/json")
                .header("X-Vastum-Client-Id", com.example.security.EnvConfig.apiClientId)
                .header("X-Vastum-Region", com.example.security.EnvConfig.activeLaunchCity)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext PrismaCloudSyncState(
                        isConnectedToCloud = false,
                        statusBadge = "Vercel HTTP ${response.code} • Using Local Cache",
                        lastSyncedTime = nowTimeFormatted(),
                        activeBackendUrl = baseUrl,
                        remotePropertyCount = dao.getPropertyCount()
                    )
                }

                val bodyStr = response.body?.string().orEmpty()
                val root = JSONObject(bodyStr)
                if (!root.optBoolean("success", false)) {
                    return@withContext PrismaCloudSyncState(
                        isConnectedToCloud = false,
                        statusBadge = "PostgreSQL Pending DATABASE_URL on Vercel",
                        lastSyncedTime = nowTimeFormatted(),
                        activeBackendUrl = baseUrl,
                        remotePropertyCount = dao.getPropertyCount()
                    )
                }

                val propertiesArray = root.optJSONArray("properties") ?: JSONArray()
                val remoteProps = mutableListOf<PropertyEntity>()
                for (i in 0 until propertiesArray.length()) {
                    val obj = propertiesArray.getJSONObject(i)
                    val bedrooms = obj.optInt("bedrooms", 0)
                    val category = obj.optString("propertyCategory", "Residential homes")
                    val bhk = if (PropertyCategories.requiresBedrooms(category)) {
                        "${bedrooms.coerceAtLeast(1)} BHK"
                    } else if (PropertyCategories.isPlotOrLand(category)) {
                        "NA Plot"
                    } else {
                        "Commercial Unit"
                    }
                    remoteProps.add(
                        PropertyEntity(
                            id = i + 1,
                            ownerId = 2,
                            title = obj.optString("title", "Himmatnagar Property"),
                            projectTitle = obj.optString("projectTitle", "Himmatnagar Enclave"),
                            builderName = "Verified Himmatnagar Owner",
                            state = "Gujarat",
                            city = HimmatnagarRegions.ACTIVE_CITY,
                            locality = obj.optString("locality", "Mahavirnagar"),
                            fullAddress = obj.optString("fullAddress", "Himmatnagar, Sabarkantha"),
                            pinCode = obj.optString("pinCode", "383001"),
                            latitude = obj.optDouble("latitude", 23.5969),
                            longitude = obj.optDouble("longitude", 72.9698),
                            listingMode = obj.optString("listingType", "BUY"),
                            propertyType = category,
                            bhkConfig = bhk,
                            bedrooms = bedrooms,
                            bathrooms = obj.optInt("bathrooms", 2),
                            priceInLakhs = obj.optDouble("priceInLakhs", 50.0),
                            securityDepositLakhs = obj.optDouble("securityDepositLakhs", 0.0),
                            isNegotiable = obj.optBoolean("isNegotiable", true),
                            carpetAreaSqFt = obj.optInt("areaSqFt", 1500),
                            superBuiltUpSqFt = (obj.optInt("areaSqFt", 1500) * 1.2).toInt(),
                            facingDirection = "East (Vaastu Ideal)",
                            isVaastuCompliant = obj.optBoolean("isVaastuCompliant", true),
                            reraId = obj.optString("reraNumber", "PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA04112"),
                            possessionStatus = "Ready to Move • Live Prisma PostgreSQL",
                            floorInfo = obj.optString("floorNumber", "G + 1"),
                            furnishingStatus = obj.optString("furnishingStatus", "Semi-Furnished"),
                            parkingCount = if (obj.optBoolean("parkingAvailable", true)) 2 else 0,
                            maintenancePerMonth = obj.optInt("maintenanceInr", 1500),
                            amenitiesCsv = obj.optString("amenitiesCsv", "100% Ishanya Vaastu,24x7 Security"),
                            highlights = obj.optString("description", "Verified Himmatnagar property synced from Prisma PostgreSQL."),
                            landmarkDistance = "Himmatnagar (383001) • Live Cloud Listing",
                            imageKey = if (category == "Residential homes") "VILLA" else "APARTMENT",
                            photoAnglesCsv = obj.optString("photoAnglesCsv", "Front View,Interior,Master Suite"),
                            moderationStatus = obj.optString("moderationStatus", "ACTIVE"),
                            isVerified = obj.optBoolean("isVerified", true),
                            isFeatured = obj.optBoolean("isFeatured", false)
                        )
                    )
                }

                if (remoteProps.isNotEmpty()) {
                    dao.insertProperties(remoteProps)
                }

                PrismaCloudSyncState(
                    isConnectedToCloud = true,
                    statusBadge = "LIVE • Prisma PostgreSQL Connected (${remoteProps.size} Properties)",
                    lastSyncedTime = nowTimeFormatted(),
                    activeBackendUrl = baseUrl,
                    remotePropertyCount = remoteProps.size
                )
            }
        } catch (_: Exception) {
            PrismaCloudSyncState(
                isConnectedToCloud = false,
                statusBadge = "Offline Cache Active • Reconnecting to Prisma PostgreSQL...",
                lastSyncedTime = nowTimeFormatted(),
                activeBackendUrl = baseUrl,
                remotePropertyCount = dao.getPropertyCount()
            )
        }
    }

    /**
     * Pushes a real-time mutation (new property, new site visit booking, or admin moderation)
     * directly to the Vercel Serverless Prisma PostgreSQL database (/api/realtime/push).
     */
    suspend fun pushRealtimeMutation(
        configuredBaseUrl: String,
        action: String,
        payloadJson: JSONObject
    ): Boolean = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(configuredBaseUrl)
        if (baseUrl.contains("vastum-himmatnagar.vercel.app") || baseUrl.contains("api.vastumestate.in")) {
            return@withContext false
        }
        try {
            val bodyJson = JSONObject().apply {
                put("action", action)
                put("payload", payloadJson)
            }
            val request = Request.Builder()
                .url("${baseUrl}realtime/push")
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (_: Exception) {
            false
        }
    }
}
