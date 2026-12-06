# HMT Estate — Security Findings & Safe Transition Plan (`SECURITY_FINDINGS.md`)

**Audit Date:** 2026-12-05  
**Scope:** Backend Express API, Environment & Secret Management, PostgreSQL Data Protection, Web Admin Dashboard, Android APK Security & Tester Compatibility Strategy  
**Rule Followed:** No live production secrets exposed; no unapproved production modifications executed.

---

## 1. Detailed Security Findings Register

### SEC-01 — Unauthenticated Public Database Snapshot Exposes PII & Financial Records
- **Actual Problem:** `GET /api/realtime/snapshot` requires zero authentication and returns all active/pending Himmatnagar `properties` (including plaintext `ownerPhone` and `ownerEmail`), plus up to 100 `bookings`, `payments` (Razorpay order/payment IDs, amounts), `unlocks` (plaintext `buyerName`, `buyerEmail`, `buyerPhone`, `ownerPhone`), and total platform earnings.
- **Exact File / Component:** `/backend/src/server.js:129-180`
- **Severity:** **CRITICAL**
- **Recommended Fix:**
  1. Immediately introduce authenticated `GET /api/v1/properties` (paginated, stripping `ownerPhone`/`ownerEmail` unless caller has verified unlock) and authenticated `GET /api/v1/admin/overview` (ADMIN JWT only).
  2. During the tester APK transition window, gate `/api/realtime/snapshot` with a sanitized compatibility projection (strip `ownerPhone`, `ownerEmail`, `payments`, `unlocks`, `bookings`, and `earnings` for unauthenticated callers) — see Section 2 for the zero-breakage tester rollout plan.
- **Dependencies:** Phase 2 Auth + Tester APK version check.
- **Verification Procedure:** `curl -s https://<staging>/api/v1/properties` confirms zero phone numbers, emails, payment IDs, or unlock rows appear in unauthenticated responses.

### SEC-02 — Unauthenticated Public Mutation Endpoint Allows Arbitrary Admin & Delete Operations
- **Actual Problem:** `POST /api/realtime/push` accepts `CREATE_PROPERTY`, `BUYER_UNLOCK`, `CREATE_BOOKING`, `MODERATE_PROPERTY`, `TOGGLE_FEATURED`, and `DELETE_PROPERTY` with **no authentication, no RBAC check, and no ownership verification**. Any anonymous user on the internet can soft-delete, reject, or feature any property or insert fake paid unlocks.
- **Exact File / Component:** `/backend/src/server.js:183-347`
- **Severity:** **CRITICAL**
- **Recommended Fix:**
  1. Build authenticated, role-gated REST routes: `POST/PATCH/DELETE /api/v1/properties`, `POST /api/v1/bookings`, `POST /api/v1/payments/verify`, `PATCH /api/v1/admin/properties/:id/moderate`.
  2. Disable `MODERATE_PROPERTY`, `TOGGLE_FEATURED`, and `DELETE_PROPERTY` on `/api/realtime/push` immediately once Admin moves to authenticated endpoints, and deprecate `/api/realtime/push` entirely after forced tester APK update.
- **Dependencies:** Phase 2 JWT + RBAC middleware, Phase 3/4 routes.
- **Verification Procedure:** Automated integration tests verify anonymous and wrong-role calls return `401`/`403` and leave PostgreSQL rows unchanged.

### SEC-03 — Predictable Deterministic Fallback Secrets in Backend Config
- **Actual Problem:** If `JWT_ACCESS_SECRET`, `JWT_REFRESH_SECRET`, or `PHONE_AES256_KEY` are unset in Vercel/server env, `env.js` derives deterministic SHA-256 keys from static strings (`'vastum_default_jwt_access'`, `'vastum_default_jwt_refresh'`, `'vastum_phone_aes_key'`). Anyone with repository access can forge valid JWTs or decrypt phone numbers.
- **Exact File / Component:** `/backend/src/config/env.js:97-105`
- **Severity:** **CRITICAL**
- **Recommended Fix:** Remove all deterministic fallback strings. Fail fast on process startup (`throw new Error(...)`) when `NODE_ENV=production` and any required secret is missing or shorter than 32 bytes.
- **Dependencies:** Staging & Production secret provisioning.
- **Verification Procedure:** Start server in staging test harness with unset `JWT_ACCESS_SECRET` and `NODE_ENV=production`; verify process exits non-zero immediately without serving traffic.

### SEC-04 — Client-Trusted Payment Bypass & Unsafe Razorpay Signature Verification
- **Actual Problem:**
  1. `SecurityVault.verifyRazorpaySignature()` computes a client-side SHA-256 hash against a hardcoded string (`"vastum_razorpay_webhook_verified"`), not Razorpay HMAC-SHA256.
  2. `POST /api/realtime/push` trusts client-submitted `paymentMode: "TEST_BYPASS"` and `registrationFeeInr` / `amountPaidInr` without calling Razorpay Orders API or verifying HMAC signatures.
  3. `env.js:128` calls `crypto.timingSafeEqual(Buffer.from(expected), Buffer.from(providedSignature))` without checking `Buffer.byteLength` equality first, throwing an unhandled `RangeError` (HTTP 500) on wrong-length input.
- **Exact File / Component:** `/app/src/main/java/com/example/security/SecurityVault.kt:259-267`, `/backend/src/server.js:238-275`, `/backend/src/config/env.js:120-129`
- **Severity:** **CRITICAL**
- **Recommended Fix:**
  1. Fix `verifyRazorpayPaymentSignature()` to compare `expectedBuf.length === providedBuf.length` before `crypto.timingSafeEqual`.
  2. Create Razorpay orders strictly server-side using fees read from PostgreSQL `admin_settings`.
  3. Verify signatures + Razorpay Webhooks (`payment.captured`) server-side with `webhookEventId` idempotency.
  4. Restrict `TEST_BYPASS` strictly to non-production staging builds (`NODE_ENV !== 'production'`).
- **Dependencies:** Razorpay Test/Live API keys & webhook secret.
- **Verification Procedure:** Submit tampered amount, forged signature, wrong-length signature (`"abc"`), and `TEST_BYPASS` to staging/prod-mode API; verify all return `400`/`403` and 0 `CAPTURED` payments are recorded.

### SEC-05 — Local-Only Password Hashing & Client-Side Admin Lockout
- **Actual Problem:**
  1. User authentication runs locally in Room SQLite using single-round client `SHA-256` (`SecurityVault.hashPasswordSalted`), not server-side Argon2id.
  2. Admin PIN hash (`DEFAULT_ADMIN_PIN_HASH`) and 3-trial/15-min/permanent lockout counters are stored in device `SharedPreferences` (`hmt_admin_lockout_prefs`), which can be reset by clearing app data or editing prefs on rooted devices.
- **Exact File / Component:** `/app/src/main/java/com/example/security/SecurityVault.kt:39,156-257`, `/app/src/main/java/com/example/data/VastumRepository.kt:24-55`
- **Severity:** **CRITICAL**
- **Recommended Fix:**
  1. Authenticate all users (including Admins) via server-side `/api/v1/auth/login` with `argon2` (`argon2id`) password hashes stored in PostgreSQL `users`.
  2. Enforce Admin MFA/PIN and brute-force lockout server-side in PostgreSQL/Redis tied to account ID + IP.
  3. Remove `DEFAULT_ADMIN_PIN_HASH` from the Android APK once Phase 2/4 server-side Admin auth ships.
- **Dependencies:** Phase 2 Auth & Phase 4 Admin API.
- **Verification Procedure:** Clear APK app data after 3 failed Admin attempts and retry; server must still return `429 Too Many Requests` / lockout status.

### SEC-06 — Missing Rate Limiting, Input Validation, Strict CORS & Safe Error Handling
- **Actual Problem:** `helmet`, `express-rate-limit`, and `zod` are installed in `backend/package.json` but never mounted in `server.js`. `CORS_ALLOWED_ORIGINS` defaults to `'*'`. Catch blocks return raw `err.message` (which can leak Prisma/PostgreSQL internals) in HTTP `500` responses.
- **Exact File / Component:** `/backend/src/server.js:29-42,174-179,344-346`, `/backend/src/config/env.js:79`
- **Severity:** **HIGH**
- **Recommended Fix:** Mount `helmet()`, strict `CORS_ALLOWED_ORIGINS` allowlist, Redis-backed tiered rate limiters, Zod schema validation on every endpoint, and a centralized error middleware returning generic messages + correlation `requestId` while logging sanitized structured errors server-side (zero PII).
- **Dependencies:** Redis instance for distributed rate limiting (or Upstash Redis on Vercel).
- **Verification Procedure:** Send 15 rapid invalid login attempts -> verify `429` response; trigger malformed body -> verify `400` without Prisma error text; test disallowed `Origin` header -> verify CORS blocked.

### SEC-07 — Plaintext Base64 Fallback in Android Vault, `allowBackup=true`, Unminified Release & Dummy Cert Pins
- **Actual Problem:**
  1. `SecurityVault.encryptText()` catches Keystore errors and silently falls back to unencrypted `Base64.encodeToString(...)`.
  2. `AndroidManifest.xml:14` sets `android:allowBackup="true"` with empty `backup_rules.xml`/`data_extraction_rules.xml`, allowing extraction of `vastum_estate_marketplace.db` and `SharedPreferences`.
  3. `app/build.gradle.kts:46` has `isMinifyEnabled = false` in `release` build type.
  4. `SecurityVault.kt:360-363` defines dummy `sha256/BBBB...` pins for `api.vastumestate.in`, while active `PrismaCloudSyncEngine.kt:38` uses a separate unpinned `OkHttpClient`.
- **Exact File / Component:** `/app/src/main/java/com/example/security/SecurityVault.kt:68-80,358-382`, `/app/src/main/AndroidManifest.xml:14`, `/app/build.gradle.kts:46`, `/app/src/main/java/com/example/data/PrismaCloudSyncEngine.kt:38`
- **Severity:** **HIGH**
- **Recommended Fix:**
  1. Fail closed on encryption errors (never silently persist plaintext tokens).
  2. Set `android:allowBackup="false"` (or explicitly exclude `sharedpref` and `database` in both XML rule files).
  3. Enable R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) with verified ProGuard rules in Phase 5.
  4. Only enable certificate pinning if operationally supported with intermediate + root CA backup pins and an emergency rotation plan (never pin short-lived leaf certificates without backup pins).
- **Dependencies:** Phase 5 Android hardening & domain finalization.
- **Verification Procedure:** Inspect merged release manifest (`allowBackup=false`), decompile release AAB via `jadx-gui` (verify R8 obfuscation), and test backup extraction via `adb backup` on staging build.

### SEC-08 — Static Unauthenticated Web Admin Dashboard
- **Actual Problem:** `/admin-dashboard/index.html` has no login gate and displays hardcoded fake figures.
- **Exact File / Component:** `/admin-dashboard/index.html`
- **Severity:** **HIGH**
- **Recommended Fix:** Replace in Phase 4 with an authenticated Admin web app using server-verified Admin sessions + CSP headers (`default-src 'self'`).
- **Dependencies:** Phase 2 Auth + Phase 4 Admin APIs.
- **Verification Procedure:** Load Admin URL unauthenticated; verify redirect to Admin login and zero data returned by `/api/v1/admin/*` without valid `ADMIN` token.

---

## 2. Zero-Breakage Compatibility Plan for Existing Tester APK (`versionCode = 2`)

Because testers already have the current APK installed (which calls `GET /api/realtime/snapshot` and `POST /api/realtime/push` on `https://backend-kappa-eosin-51.vercel.app/api/`):

| Stage | Backend Action | Impact on Existing Testers (`v1.1` / `versionCode 2`) |
|---|---|---|
| **Stage 1 (Staging First — Zero Prod Impact)** | Deploy all Phase 1–4 security fixes and `/api/v1/*` routes to **Staging API** (`staging-api...`) connected strictly to **Staging PostgreSQL**. | **Zero impact** on existing testers. |
| **Stage 2 (Immediate PII Redaction on Prod — Requires Approval)** | Update `/api/realtime/snapshot` on production to **strip** `ownerPhone`, `ownerEmail`, `payments`, `unlocks`, `bookings`, and `earnings` (returning only safe public property fields needed for Buyer browsing), and require an `X-Admin-Legacy-Key` / disable anonymous `DELETE_PROPERTY` & `MODERATE_PROPERTY` on `/api/realtime/push`. | Existing tester Buyer browse continues working cleanly; public PII leak and anonymous deletion are stopped immediately! |
| **Stage 3 (Dual-Version API Cutover)** | Deploy `/api/v1/*` authenticated routes alongside legacy read-only compatibility route. Distribute new Release Candidate APK (`versionCode = 3`) using `/api/v1/*`. | Testers on `v1.1` see an in-app "Update Required" banner (`minSupportedVersionCode = 3`). |
| **Stage 4 (Sunset Legacy Endpoints)** | Once 100% of testers upgrade to `versionCode >= 3` (verified via API `X-Client-Version` logs), permanently remove `/api/realtime/snapshot` and `/api/realtime/push`. | Clean, 100% authenticated production API surface. |
