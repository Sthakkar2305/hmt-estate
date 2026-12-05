package com.example.security

import com.example.BuildConfig

/**
 * Centralized Android Environment & Secrets Module (`EnvConfig`).
 * Reads client-safe configuration injected by the Secrets Gradle Plugin from `.env` / `.env.example`
 * into `BuildConfig`.
 *
 * Security Architecture:
 * - Server-only secrets (`DATABASE_URL`, `DIRECT_URL`, `RAZORPAY_KEY_SECRET`, `JWT_ACCESS_SECRET`,
 *   `PHONE_AES256_KEY`, `S3_SECRET_ACCESS_KEY`) are strictly excluded via `ignoreList` in
 *   `app/build.gradle.kts` so they are NEVER compiled into the Android APK.
 * - Client-side requests talk exclusively to the HTTPS Vercel Serverless API (`backendBaseUrl`),
 *   which holds the Prisma PostgreSQL `db.prisma.io` connection string server-side.
 */
object EnvConfig {

    val backendBaseUrl: String
        get() {
            val raw = runCatching { BuildConfig.BACKEND_BASE_URL }
                .getOrDefault("https://backend-kappa-eosin-51.vercel.app/api/")
                .trim()
                .ifBlank { "https://backend-kappa-eosin-51.vercel.app/api/" }
            return if (raw.endsWith("/")) raw else "$raw/"
        }

    val razorpayKeyId: String
        get() = runCatching { BuildConfig.RAZORPAY_KEY_ID }
            .getOrDefault("rzp_test_VastumHimmatnagarIN")
            .trim()
            .ifBlank { "rzp_test_VastumHimmatnagarIN" }

    val googleMapsApiKey: String
        get() = runCatching { BuildConfig.GOOGLE_MAPS_API_KEY }
            .getOrDefault("AIzaSyVastumHimmatnagarMapsPlaceholder")
            .trim()

    val apiClientId: String
        get() = runCatching { BuildConfig.API_CLIENT_ID }
            .getOrDefault("vastum_android_himmatnagar_v1")
            .trim()

    val activeLaunchCity: String
        get() = runCatching { BuildConfig.ACTIVE_LAUNCH_CITY }
            .getOrDefault("Himmatnagar")
            .trim()
            .ifBlank { "Himmatnagar" }

    val activeDistrict: String
        get() = runCatching { BuildConfig.ACTIVE_DISTRICT }
            .getOrDefault("Sabarkantha")
            .trim()
            .ifBlank { "Sabarkantha" }

    val activeState: String
        get() = runCatching { BuildConfig.ACTIVE_STATE }
            .getOrDefault("Gujarat")
            .trim()
            .ifBlank { "Gujarat" }

    val activePinCode: String
        get() = runCatching { BuildConfig.ACTIVE_PIN_CODE }
            .getOrDefault("383001")
            .trim()
            .ifBlank { "383001" }

    val enforceHttpsOnly: Boolean
        get() = runCatching { BuildConfig.ENFORCE_HTTPS_ONLY.toString().toBooleanStrictOrNull() ?: true }
            .getOrDefault(true)

    fun maskSecretForDisplay(value: String): String {
        val clean = value.trim()
        if (clean.length <= 8) return "••••••••"
        return "${clean.take(6)}••••${clean.takeLast(4)}"
    }

    fun isHttpsUrl(url: String): Boolean {
        return url.trim().startsWith("https://", ignoreCase = true)
    }
}
