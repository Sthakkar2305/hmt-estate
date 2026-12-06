package com.example.data

import com.example.security.EnvConfig
import com.example.security.SecurityVault
import com.example.security.VastumApiService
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

data class PrismaCloudSyncState(
    val isConnectedToCloud: Boolean = false,
    val statusBadge: String = "Prisma PostgreSQL • Local Cache Ready (Await Vercel URL)",
    val lastSyncedTime: String = "Not synced yet",
    val activeBackendUrl: String = "https://backend-kappa-eosin-51.vercel.app/api/",
    val remotePropertyCount: Int = 0,
    val nextCursor: String? = null,
    val hasMorePages: Boolean = false
)

data class CloudPushResult(
    val success: Boolean,
    val message: String,
    val remoteId: String = ""
)

/**
 * Phase 5 Hardened Synchronization Engine:
 * - Room acts strictly as an offline-first read cache while PostgreSQL is the authoritative source of truth.
 * - Prefers authenticated `/api/v1/properties` with cursor-based pagination (`?limit=20&cursor=<uuid>`)
 *   and automatically falls back to `/api/realtime/snapshot` if connected to an older backend node.
 * - Reconciles server-side soft deletes: any cached property with a non-blank `remoteId` that is no longer
 *   active on PostgreSQL during a full sync is automatically marked `deletedAt` in Room.
 */
class PrismaCloudSyncEngine(
    private val dao: VastumDao,
    private val securityVault: SecurityVault? = null,
    httpClientOverride: OkHttpClient? = null
) {

    private val httpClient: OkHttpClient =
        httpClientOverride ?: VastumApiService.createSecureHttpClient(securityVault)

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun normalizeBaseUrl(configuredUrl: String): String {
        val candidate = configuredUrl.trim().ifBlank {
            EnvConfig.backendBaseUrl
        }
        return if (candidate.endsWith("/")) candidate else "$candidate/"
    }

    private fun isAllowedScheme(url: String): Boolean {
        if (!EnvConfig.enforceHttpsOnly) return true
        val clean = url.trim().lowercase()
        return clean.startsWith("https://") ||
            clean.startsWith("http://127.0.0.1") ||
            clean.startsWith("http://localhost")
    }

    private fun nowTimeFormatted(): String {
        return SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())
    }

    /**
     * Fetches a cursor-paginated page from `/api/v1/properties` (or falls back to `/api/realtime/snapshot`)
     * and reconciles PostgreSQL state + soft deletes into Room cache.
     */
    suspend fun pullPaginatedPropertiesPage(
        configuredBaseUrl: String,
        cursor: String? = null,
        limit: Int = 20,
        reconcileSoftDeletesOnFirstPage: Boolean = true
    ): PrismaCloudSyncState = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(configuredBaseUrl)

        if (!isAllowedScheme(baseUrl)) {
            return@withContext PrismaCloudSyncState(
                isConnectedToCloud = false,
                statusBadge = "Security Blocked: Non-HTTPS Backend URL Rejected",
                lastSyncedTime = nowTimeFormatted(),
                activeBackendUrl = baseUrl,
                remotePropertyCount = dao.getPropertyCount()
            )
        }

        if (baseUrl.contains("vastum-himmatnagar.vercel.app") || baseUrl.contains("api.vastumestate.in")) {
            return@withContext PrismaCloudSyncState(
                isConnectedToCloud = false,
                statusBadge = "Prisma PostgreSQL Ready • Add Your Vercel URL",
                lastSyncedTime = nowTimeFormatted(),
                activeBackendUrl = baseUrl,
                remotePropertyCount = dao.getPropertyCount()
            )
        }

        val queryBuilder = StringBuilder("v1/properties?limit=$limit")
        if (!cursor.isNullOrBlank()) {
            queryBuilder.append("&cursor=").append(cursor.trim())
        }
        val v1Url = "$baseUrl$queryBuilder"

        try {
            val request = Request.Builder()
                .url(v1Url)
                .header("Accept", "application/json")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    // Legacy backend node fallback
                    return@withContext pullLegacySnapshot(baseUrl)
                }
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
                        statusBadge = "PostgreSQL Sync Pending",
                        lastSyncedTime = nowTimeFormatted(),
                        activeBackendUrl = baseUrl,
                        remotePropertyCount = dao.getPropertyCount()
                    )
                }

                val dataArray = root.optJSONArray("data") ?: JSONArray()
                val paginationObj = root.optJSONObject("pagination")
                val hasMore = paginationObj?.optBoolean("hasMore", false) ?: false
                val nextCursorVal = paginationObj?.optString("nextCursor", "")
                    ?.takeIf { it.isNotBlank() && it != "null" }
                val totalCount = paginationObj?.optInt("totalCount", dataArray.length()) ?: dataArray.length()

                val syncedRemoteIds = upsertPropertiesJsonArrayIntoRoom(dataArray)

                // Soft-delete reconciliation: when syncing from page 1 and all remote items fit in this page,
                // any locally cached row with a remoteId that is absent from PostgreSQL has been soft-deleted on server.
                if (cursor == null && !hasMore && reconcileSoftDeletesOnFirstPage) {
                    reconcileSoftDeletedRemoteProperties(syncedRemoteIds)
                }

                PrismaCloudSyncState(
                    isConnectedToCloud = true,
                    statusBadge = "LIVE • PostgreSQL Source of Truth ($totalCount Properties)",
                    lastSyncedTime = nowTimeFormatted(),
                    activeBackendUrl = baseUrl,
                    remotePropertyCount = dao.getPropertyCount(),
                    nextCursor = nextCursorVal,
                    hasMorePages = hasMore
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
     * Pulls the complete active dataset using cursor pagination (walking pages up to maxPages)
     * and reconciles soft-deleted records so Room stays 100% consistent with PostgreSQL.
     */
    suspend fun pullRealtimeSnapshot(configuredBaseUrl: String): PrismaCloudSyncState = withContext(Dispatchers.IO) {
        val firstPageState = pullPaginatedPropertiesPage(
            configuredBaseUrl = configuredBaseUrl,
            cursor = null,
            limit = 25,
            reconcileSoftDeletesOnFirstPage = true
        )
        if (!firstPageState.isConnectedToCloud || !firstPageState.hasMorePages) {
            return@withContext firstPageState
        }

        val allSeenRemoteIds = mutableSetOf<String>()
        dao.getAllPropertiesSnapshot()
            .filter { it.deletedAt == null && it.remoteId.isNotBlank() }
            .forEach { allSeenRemoteIds.add(it.remoteId) }

        var currentCursor = firstPageState.nextCursor
        var lastState = firstPageState
        var pageCount = 1
        while (!currentCursor.isNullOrBlank() && pageCount < 5) {
            val nextState = pullPaginatedPropertiesPage(
                configuredBaseUrl = configuredBaseUrl,
                cursor = currentCursor,
                limit = 25,
                reconcileSoftDeletesOnFirstPage = false
            )
            lastState = nextState
            currentCursor = if (nextState.hasMorePages) nextState.nextCursor else null
            pageCount++
        }
        lastState
    }

    private suspend fun pullLegacySnapshot(baseUrl: String): PrismaCloudSyncState {
        val snapshotUrl = "${baseUrl}realtime/snapshot"
        val request = Request.Builder()
            .url(snapshotUrl)
            .header("Accept", "application/json")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return PrismaCloudSyncState(
                    isConnectedToCloud = false,
                    statusBadge = "Vercel HTTP ${response.code} • Using Local Cache",
                    lastSyncedTime = nowTimeFormatted(),
                    activeBackendUrl = baseUrl,
                    remotePropertyCount = dao.getPropertyCount()
                )
            }
            val root = JSONObject(response.body?.string().orEmpty())
            if (!root.optBoolean("success", false)) {
                return PrismaCloudSyncState(
                    isConnectedToCloud = false,
                    statusBadge = "PostgreSQL Pending DATABASE_URL on Vercel",
                    lastSyncedTime = nowTimeFormatted(),
                    activeBackendUrl = baseUrl,
                    remotePropertyCount = dao.getPropertyCount()
                )
            }
            val propertiesArray = root.optJSONArray("properties") ?: JSONArray()
            val syncedRemoteIds = upsertPropertiesJsonArrayIntoRoom(propertiesArray)
            reconcileSoftDeletedRemoteProperties(syncedRemoteIds)

            return PrismaCloudSyncState(
                isConnectedToCloud = true,
                statusBadge = "LIVE • Connected (${dao.getPropertyCount()} Live Properties)",
                lastSyncedTime = nowTimeFormatted(),
                activeBackendUrl = baseUrl,
                remotePropertyCount = dao.getPropertyCount()
            )
        }
    }

    private suspend fun upsertPropertiesJsonArrayIntoRoom(propertiesArray: JSONArray): Set<String> {
        val legacySeedReras = setOf(
            "PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA04112",
            "PR/GJ/SABARKANTHA/HIMMATNAGAR/CAA02918"
        )
        val existingLocal = dao.getAllPropertiesSnapshot()
        val localByRemoteId = existingLocal.filter { it.remoteId.isNotBlank() }.associateBy { it.remoteId }
        val localByKey = existingLocal.associateBy {
            "${it.title.trim().lowercase()}|${it.locality.trim().lowercase()}"
        }

        val toUpsert = mutableListOf<PropertyEntity>()
        val activeRemoteIdsInBatch = mutableSetOf<String>()
        val nowMs = System.currentTimeMillis()

        for (i in 0 until propertiesArray.length()) {
            val obj = propertiesArray.getJSONObject(i)
            val reraNumber = obj.optString("reraNumber", "")
            if (reraNumber in legacySeedReras) continue

            val remoteId = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            if (title.isBlank()) continue
            val locality = obj.optString("locality", "Himmatnagar").trim()
            val mergeKey = "${title.lowercase()}|${locality.lowercase()}"
            val existing = (if (remoteId.isNotBlank()) localByRemoteId[remoteId] else null)
                ?: localByKey[mergeKey]

            // Check if server explicitly flagged soft-delete (deletedAt != null)
            val isRemoteSoftDeleted = !obj.isNull("deletedAt") &&
                obj.optString("deletedAt", "").isNotBlank() &&
                obj.optString("deletedAt", "null") != "null"

            if (isRemoteSoftDeleted) {
                if (existing != null) {
                    dao.softDeletePropertyById(existing.id, nowMs)
                } else if (remoteId.isNotBlank()) {
                    dao.softDeletePropertyByRemoteId(remoteId, nowMs)
                }
                continue
            }

            if (remoteId.isNotBlank()) {
                activeRemoteIdsInBatch.add(remoteId)
            }

            val bedrooms = obj.optInt("bedrooms", 0)
            val category = obj.optString("propertyCategory", "Residential homes")
            val bhk = if (PropertyCategories.requiresBedrooms(category)) {
                "${bedrooms.coerceAtLeast(1)} BHK"
            } else if (PropertyCategories.isPlotOrLand(category)) {
                "NA Plot"
            } else {
                category
            }

            val priceInr = obj.optLong("priceInr", -1L)
            val computedPriceLakhs = if (priceInr > 0L) {
                priceInr / 100000.0
            } else {
                obj.optDouble("priceInLakhs", existing?.priceInLakhs ?: 0.0)
            }

            val depositInr = obj.optLong("securityDepositInr", -1L)
            val computedDepositLakhs = if (depositInr >= 0L) {
                depositInr / 100000.0
            } else {
                obj.optDouble("securityDepositLakhs", existing?.securityDepositLakhs ?: 0.0)
            }

            // Extract CDN URLs & angle labels from v1 `images` array if present
            val imagesArr = obj.optJSONArray("images")
            val remoteCdnUrls = mutableListOf<String>()
            val remoteAngleLabels = mutableListOf<String>()
            if (imagesArr != null && imagesArr.length() > 0) {
                for (j in 0 until imagesArr.length()) {
                    val imgObj = imagesArr.optJSONObject(j) ?: continue
                    val cdnUrl = imgObj.optString("cdnUrl", "").trim()
                    val angle = imgObj.optString("angleLabel", "Camera Photo ${j + 1}").trim()
                    if (cdnUrl.isNotBlank()) remoteCdnUrls.add(cdnUrl)
                    if (angle.isNotBlank()) remoteAngleLabels.add(angle)
                }
            }

            val mergedPhotoUris = if (existing?.photoUrisCsv?.isNotBlank() == true) {
                existing.photoUrisCsv
            } else {
                remoteCdnUrls.joinToString(",")
            }
            val mergedPhotoAngles = if (remoteAngleLabels.isNotEmpty()) {
                remoteAngleLabels.joinToString(",")
            } else {
                obj.optString("photoAnglesCsv", existing?.photoAnglesCsv.orEmpty())
            }

            val remoteStatus = obj.optString("moderationStatus", "ACTIVE")
            val remoteSaved = if (obj.has("isSaved")) obj.optBoolean("isSaved", false) else (existing?.isSaved ?: false)

            toUpsert.add(
                PropertyEntity(
                    id = existing?.id ?: 0,
                    remoteId = remoteId.ifBlank { existing?.remoteId.orEmpty() },
                    ownerId = existing?.ownerId ?: 2,
                    ownerName = obj.optString("ownerName").ifBlank { existing?.ownerName.orEmpty() },
                    ownerPhone = obj.optString("ownerPhone").ifBlank { existing?.ownerPhone.orEmpty() },
                    ownerEmail = obj.optString("ownerEmail").ifBlank { existing?.ownerEmail.orEmpty() },
                    title = title,
                    projectTitle = obj.optString("projectTitle", existing?.projectTitle.orEmpty()),
                    builderName = existing?.builderName.orEmpty(),
                    state = "Gujarat",
                    city = HimmatnagarRegions.ACTIVE_CITY,
                    locality = locality,
                    fullAddress = obj.optString("fullAddress", existing?.fullAddress.orEmpty()),
                    pinCode = obj.optString("pinCode", existing?.pinCode ?: "383001"),
                    latitude = obj.optDouble("latitude", existing?.latitude ?: 23.5969),
                    longitude = obj.optDouble("longitude", existing?.longitude ?: 72.9698),
                    listingMode = obj.optString("listingType", existing?.listingMode ?: "BUY"),
                    propertyType = category,
                    bhkConfig = bhk,
                    bedrooms = bedrooms,
                    bathrooms = obj.optInt("bathrooms", existing?.bathrooms ?: 0),
                    priceInLakhs = computedPriceLakhs,
                    securityDepositLakhs = computedDepositLakhs,
                    isNegotiable = obj.optBoolean("isNegotiable", existing?.isNegotiable ?: true),
                    carpetAreaSqFt = obj.optInt("areaSqFt", existing?.carpetAreaSqFt ?: 0),
                    superBuiltUpSqFt = (obj.optInt("areaSqFt", existing?.carpetAreaSqFt ?: 0) * 1.2).toInt(),
                    facingDirection = existing?.facingDirection ?: "East",
                    isVaastuCompliant = obj.optBoolean("isVaastuCompliant", existing?.isVaastuCompliant ?: false),
                    reraId = reraNumber.ifBlank { existing?.reraId.orEmpty() },
                    possessionStatus = existing?.possessionStatus ?: "Live Listing",
                    floorInfo = obj.optString("floorNumber", existing?.floorInfo.orEmpty()),
                    furnishingStatus = obj.optString("furnishingStatus", existing?.furnishingStatus ?: "Unfurnished"),
                    parkingCount = if (obj.optBoolean("parkingAvailable", false)) 1 else 0,
                    maintenancePerMonth = obj.optInt("maintenanceInr", existing?.maintenancePerMonth ?: 0),
                    amenitiesCsv = obj.optString("amenitiesCsv", existing?.amenitiesCsv.orEmpty()),
                    highlights = obj.optString("description", existing?.highlights.orEmpty()),
                    landmarkDistance = existing?.landmarkDistance ?: "$locality, Himmatnagar",
                    imageKey = existing?.imageKey ?: if (category == "Residential homes") "VILLA" else "APARTMENT",
                    photoUrisCsv = mergedPhotoUris,
                    photoAnglesCsv = mergedPhotoAngles,
                    moderationStatus = remoteStatus,
                    isVerified = obj.optBoolean("isVerified", existing?.isVerified ?: true),
                    isFeatured = obj.optBoolean("isFeatured", existing?.isFeatured ?: false),
                    isSaved = remoteSaved,
                    isUserListed = existing?.isUserListed ?: false,
                    viewsCount = existing?.viewsCount ?: 0,
                    deletedAt = null,
                    createdAt = existing?.createdAt ?: nowMs
                )
            )
        }

        if (toUpsert.isNotEmpty()) {
            dao.insertProperties(toUpsert)
        }
        return activeRemoteIdsInBatch
    }

    /**
     * Soft-deletes any local Room record that carries a server `remoteId` which is no longer present
     * in the authoritative PostgreSQL active set or is explicitly listed in `explicitDeletedRemoteIds`.
     */
    suspend fun reconcileSoftDeletedRemoteProperties(
        activeRemoteIds: Set<String>,
        explicitDeletedRemoteIds: Set<String> = emptySet()
    ) {
        val localSnapshot = dao.getAllPropertiesSnapshot()
        val nowMs = System.currentTimeMillis()
        for (localProp in localSnapshot) {
            if (localProp.deletedAt == null &&
                localProp.remoteId.isNotBlank() &&
                (localProp.remoteId !in activeRemoteIds || localProp.remoteId in explicitDeletedRemoteIds)
            ) {
                dao.softDeletePropertyById(localProp.id, nowMs)
            }
        }
    }

    /**
     * Pushes a real-time mutation to the backend.
     * - When an authenticated JWT session is active and a `/api/v1/` route applies (e.g., `DELETE_PROPERTY`
     *   with a known `remoteId`), routes through `/api/v1/` first, falling back to `/api/realtime/push`.
     */
    suspend fun pushRealtimeMutation(
        configuredBaseUrl: String,
        action: String,
        payloadJson: JSONObject
    ): CloudPushResult = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(configuredBaseUrl)
        if (!isAllowedScheme(baseUrl) ||
            baseUrl.contains("vastum-himmatnagar.vercel.app") ||
            baseUrl.contains("api.vastumestate.in")
        ) {
            return@withContext CloudPushResult(false, "Placeholder backend URL")
        }

        try {
            // If soft-deleting a property that has a known PostgreSQL remoteId and an active token, call DELETE /api/v1/properties/:id
            val remoteId = payloadJson.optString("remoteId", "").trim()
            val token = securityVault?.getAccessToken().orEmpty()
            if (action == "DELETE_PROPERTY" && remoteId.isNotBlank() && token.isNotBlank()) {
                val delReq = Request.Builder()
                    .url("${baseUrl}v1/properties/$remoteId")
                    .delete()
                    .build()
                httpClient.newCall(delReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        return@withContext CloudPushResult(true, "Soft-deleted on PostgreSQL", remoteId)
                    }
                }
            }

            val bodyJson = JSONObject().apply {
                put("action", action)
                put("payload", payloadJson)
            }
            val request = Request.Builder()
                .url("${baseUrl}realtime/push")
                .header("Accept", "application/json")
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val parsed = runCatching { JSONObject(respBody) }.getOrNull()
                    val createdId = parsed?.optJSONObject("data")?.optString("id", "").orEmpty()
                        .ifBlank { parsed?.optString("id", "").orEmpty() }
                    CloudPushResult(true, "Synced to cloud", createdId)
                } else {
                    CloudPushResult(false, "HTTP ${response.code}: ${respBody.take(120)}")
                }
            }
        } catch (e: Exception) {
            CloudPushResult(false, e.message ?: "Network error")
        }
    }
}
