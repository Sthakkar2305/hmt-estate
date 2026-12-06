# HMT Estate — Phase 0 Infrastructure & Repository Audit (`INFRASTRUCTURE_AUDIT.md`)

**Audit Date:** 2026-12-05  
**Scope:** Complete repository inspection (Android APK, Express/Prisma Backend, Vercel Deployment Config, Self-Hosted PostgreSQL Connectivity, Web Admin Dashboard)  
**Production Impact:** Read-only audit — zero production code, database, or secret modifications performed.

---

## 1. File-by-File Implementation Map

| Layer | File / Component | Current Role | Actual Observed Status |
|---|---|---|---|
| **Vercel Root Config** | `/vercel.json` | Root Vercel routing to `backend/api/index.js` using legacy `builds` + `@vercel/node` | **Defect:** Legacy `builds`/`routes` format, no explicit `regions`, no Node runtime version pin, no `maxDuration`/memory settings. Duplicates `/backend/vercel.json`. |
| **Vercel Backend Config** | `/backend/vercel.json` | Subdirectory Vercel routing to `api/index.js` using `@vercel/node` | **Defect:** Missing `/.well-known/assetlinks.json` explicit route (falls through to `/(.*)`), no `regions` pin, no runtime version pin. |
| **Vercel Entrypoint** | `/backend/api/index.js` | Wraps Express `app` as serverless handler `(req, res) => app(req, res)` | Works for Vercel Serverless, but Express is initialized without serverless connection-limit safeguards. |
| **Backend Package** | `/backend/package.json` | Node dependencies + build scripts | **Critical Defect:** `"vercel-build": "prisma generate && prisma db push --accept-data-loss"` runs destructive schema push on every build. Also has no `"engines": { "node": "..." }`. Installs `helmet`, `express-rate-limit`, `zod`, `argon2`, `jsonwebtoken`, `razorpay`, `@aws-sdk/client-s3`, `@aws-sdk/s3-request-presigner` — **none are wired into active routes**. |
| **Backend Server** | `/backend/src/server.js` | Express API serving `/`, `/api`, `/.well-known/assetlinks.json`, `/api/health`, `/api/realtime/snapshot`, `/api/realtime/push` | **Critical Defect:** Only 6 routes exist. `/api/auth/*`, `/api/properties/*`, `/api/bookings/*`, `/api/payments/*`, `/api/favorites/*`, `/api/admin/*`, `/api/uploads/*` are **not implemented**. Active realtime routes have **zero authentication, zero RBAC, zero rate limiting, zero Zod validation**. |
| **Backend Env Config** | `/backend/src/config/env.js` | Loads env vars, masks DB URL, verifies Razorpay HMAC | **Critical Defect:** Predictable deterministic fallback secrets for JWT and AES-256; default `CORS_ALLOWED_ORIGINS='*'`; `verifyRazorpayPaymentSignature()` throws `RangeError` if provided signature length differs from expected digest. |
| **Prisma Schema** | `/backend/prisma/schema.prisma` | 17 PostgreSQL models (`users` through `property_unlocks`) | **Defect:** No `backend/prisma/migrations/` directory exists (zero migration history). `Property` model has hardcoded default PII (`ownerName`, `ownerPhone`, `ownerEmail`). `PropertyUnlock` lacks FK relations to `Property`/`User`. |
| **Local Compose** | `/backend/docker-compose.yml` | Local Postgres 16 + Redis 7 + API | **Defect:** References `build: .` with **no `Dockerfile`** in `/backend`; exposes Postgres `5432` and Redis `6379` on `0.0.0.0` host ports with default password fallback. |
| **Web Admin Dashboard** | `/admin-dashboard/index.html` | Static HTML admin mockup | **Critical Defect:** 100% hardcoded static metrics (`1,482` users, `318` listings, `₹4,82,620` revenue) and hardcoded Ahmedabad listings. Zero API calls, zero authentication, non-functional buttons. |
| **Android Build Config** | `/app/build.gradle.kts` | Gradle Kotlin DSL (`applicationId = com.aistudio.vastumestate.kxpqzr`, `versionCode = 2`, `minSdk = 24`, `targetSdk = 36`) | **Defect:** Release `isMinifyEnabled = false` (no R8 obfuscation/shrinking). `secrets.ignoreList` properly excludes server secrets from `BuildConfig`. `signingConfigs` intact. |
| **Android Manifest** | `/app/src/main/AndroidManifest.xml` | Permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA`, `POST_NOTIFICATIONS`), App Links to `backend-kappa-eosin-51.vercel.app`, `FileProvider`, `EngagementNotificationReceiver` | **Defect:** `android:allowBackup="true"` with empty placeholder `backup_rules.xml` & `data_extraction_rules.xml` allows cloud/device extraction of local Room DB & SharedPreferences. |
| **Android API Contract** | `/app/src/main/java/com/example/security/SecurityVault.kt` | Keystore AES-256-GCM vault, Admin PIN lockout, `VastumApiService` Retrofit interface | **Defect:** `VastumApiService` is **never instantiated or called** anywhere in the app (`grep` confirmed 0 usages). `CertificatePinner` has dummy placeholder hashes (`BBBB...`, `CCCC...`) for unused domain `api.vastumestate.in`. `encryptText()` silently falls back to unencrypted Base64 on error. |
| **Android Cloud Sync** | `/app/src/main/java/com/example/data/PrismaCloudSyncEngine.kt` | Active OkHttp client polling `GET /api/realtime/snapshot` every 8s and posting `POST /api/realtime/push` | **Critical Defect:** Unpinned `OkHttpClient`; unauthenticated requests; pulls full unpaginated property list every 8s; matches properties by `title|locality` instead of UUID; ignores remote `deletedAt` soft deletes; does not pull `bookings`, `payments`, `unlocks`, `users`, `notifications`, or `admin_settings`. |
| **Android Room DB & DAO** | `/app/src/main/java/com/example/data/VastumDatabase.kt`, `VastumDao.kt`, `VastumEntities.kt` | 7 local Room tables (`version = 5`, `exportSchema = false`) | **Defect:** Uses `.fallbackToDestructiveMigration(true)` (wipes local data on schema bump); uses auto-increment `Int` IDs instead of backend `UUID` strings; stores user accounts, favorites, visits, notifications, payments, and config locally. |
| **Android Repository & VM** | `/app/src/main/java/com/example/data/VastumRepository.kt`, `/app/src/main/java/com/example/ui/VastumViewModel.kt` | Business logic + StateFlow state + 8-second polling loop | **Defect:** Auth (`login`, `register`), favorites, profile updates, notifications, user suspension, refunds, and platform config persist **only in local Room SQLite** and never hit PostgreSQL. |
| **Android ProGuard Rules** | `/app/proguard-rules.pro` | Default commented template | **Defect:** Empty rules; needs explicit Retrofit/Moshi/Room/OkHttp/Compose keep rules before enabling R8 (`isMinifyEnabled = true`). |

---

## 2. Vercel Deployment Inspection (Step 2)

### Verified From Repository
- **Express Entry Point:** `/backend/api/index.js` exporting `(req, res) => app(req, res)` from `/backend/src/server.js`.
- **Active Production API Domain Referenced in App:** `https://backend-kappa-eosin-51.vercel.app/api/` (also wired in `AndroidManifest.xml` App Links and `EnvConfig.kt`).
- **Vercel Configuration Conflict:** Both `/vercel.json` and `/backend/vercel.json` exist using deprecated Vercel v2 `builds` + `routes` syntax (`@vercel/node`). Depending on whether Vercel Project "Root Directory" is set to `/` or `/backend`, one file is ignored.
- **Required Environment Variables (Names Only — Values Never Exposed):**
  - Database: `DATABASE_URL`, `DIRECT_URL`
  - Server/Region: `NODE_ENV`, `BACKEND_BASE_URL`, `ACTIVE_LAUNCH_CITY`, `ACTIVE_DISTRICT`, `ACTIVE_STATE`, `ACTIVE_PIN_CODES`, `CORS_ALLOWED_ORIGINS`
  - Payments: `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`
  - Security: `JWT_ACCESS_SECRET`, `JWT_REFRESH_SECRET`, `JWT_ACCESS_EXPIRES_IN`, `JWT_REFRESH_EXPIRES_IN`, `PHONE_AES256_KEY`, `ADMIN_BOOTSTRAP_SECRET`
  - Media/Cache: `S3_ENDPOINT`, `S3_REGION`, `S3_BUCKET_NAME`, `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`, `REDIS_URL`

### Not Accessible From Repository (Verify Directly in Vercel Dashboard)
> **Important:** This workspace has no Vercel API token or live dashboard access. Do **not** guess these settings—verify them via Vercel Dashboard → Project Settings (or `vercel inspect` / `vercel env ls`):

| Setting | How to Verify Safely (Read-Only) | Target Safe Standard |
|---|---|---|
| **Root Directory** | Vercel Project Settings → General → Root Directory | Confirm whether `/` or `backend` is active; remove the unused duplicate `vercel.json`. |
| **Node.js Runtime Version** | Project Settings → General → Node.js Version | Pin `"engines": { "node": "20.x" }` in `backend/package.json`. |
| **Function Region** | Project Settings → Functions → Function Region | Pin to `bom1` (Mumbai, India) to minimize latency to Himmatnagar users & Indian DB. |
| **Preview vs. Production Env Vars** | Project Settings → Environment Variables | Verify `DATABASE_URL` / `DIRECT_URL` are scoped **separately** for `Production` vs. `Preview` vs. `Development` so Preview never touches Production DB! |
| **Deployment Rollback** | Vercel Dashboard → Deployments → Instant Rollback | Confirm previous working production deployment ID is tagged before any Phase 1/2 release. |

---

## 3. Vercel ↔ Self-Hosted PostgreSQL Connectivity Evaluation (Step 6)

### Architectural Risk Assessment
Connecting **Vercel Serverless Functions** directly to a **self-hosted PostgreSQL server** carries three major operational & security hazards:

1. **Dynamic Outbound IPs vs. Firewall Whitelisting:**
   - Standard Vercel Serverless functions (Hobby/Pro) do **not** have static outbound IPs. Securing a self-hosted PostgreSQL server behind an IP firewall (`ufw`/`iptables`/Security Group) is impossible without either exposing port `5432` to `0.0.0.0/0` (**strictly prohibited**) or purchasing Vercel Enterprise Static IPs / Secure Compute.
2. **Serverless Connection Exhaustion:**
   - Under load, Vercel spawns dozens to hundreds of concurrent Node.js isolates. Each isolate instantiates its own Prisma connection pool. Without **PgBouncer (Transaction Pooling mode)** in front of PostgreSQL, direct connections quickly hit `max_connections` (typically 100–200) and cause cascading `500` outages.
3. **Cross-Region Latency:**
   - If Vercel defaults to `iad1` (US East) while the self-hosted PostgreSQL server is in India/EU, every sequential Prisma query incurs 180–280ms round-trip latency.

### Recommended Topology Options (Requires Your Approval Before Any Migration)

| Option | Architecture | Pros | Cons / Cost | Recommendation |
|---|---|---|---|---|
| **Option A (Recommended for Self-Hosted Postgres)** | **Express API + PgBouncer + Redis + PostgreSQL on the same private VPC/VPS** (e.g., AWS Mumbai `ap-south-1`, DigitalOcean Bangalore, Hetzner + private LAN). Port `5432` bound strictly to `127.0.0.1` / private VPC subnet (zero public internet exposure). HTTPS reverse proxy (Caddy/Nginx + Cloudflare WAF) serves `api.hmtestate.in`. **Vercel hosts only the Web Admin Dashboard / landing frontend.** | Zero public port `5432`; `<1ms` API↔DB latency; persistent PgBouncer + Redis; full WebSocket/SSE support; predictable cost at 7.5M scale; zero cold starts. | Requires updating Android APK base URL on next release (keep Vercel reverse-proxy forwarding `/api/*` to the new API during transition so existing tester APKs never break!). | **Best Long-Term & Safest Choice** |
| **Option B (Keep Vercel Serverless)** | Keep Express on Vercel (`bom1` Mumbai) + connect via **WireGuard/Tailscale/Cloudflare Tunnel or managed Serverless Postgres** (Neon/Supabase/AWS RDS Proxy in `ap-south-1`) with enforced TLS (`sslmode=verify-full`) + PgBouncer transaction pooler (`?pgbouncer=true&connection_limit=1`). | Minimal change to existing Vercel workflow. | Self-hosted Postgres behind Vercel requires Enterprise Secure Compute or complex tunnel; serverless still unsuitable for persistent sockets or heavy 7.5M-user traffic spikes. | Viable only if migrating DB to managed pooled Postgres in `ap-south-1` |

> **Approval Gate:** Do **not** migrate hosting or change firewall rules until you approve **Option A** or **Option B** and we confirm the existing tester APK migration path (`backend-kappa-eosin-51.vercel.app` proxy compatibility).

---

## 4. Actual Infrastructure Defects Register

| ID | Actual Problem | Exact File / Component | Severity | Recommended Fix | Dependencies | Verification Procedure |
|---|---|---|---|---|---|---|
| **INF-01** | Destructive build command `prisma db push --accept-data-loss` runs automatically on every Vercel deployment. | `/backend/package.json:8` | **CRITICAL** | Replace with `prisma generate && prisma migrate deploy` after creating a verified baseline migration. | Phase 1 DB backup & baseline migration | Inspect `backend/package.json`; run `prisma migrate status` on staging; confirm build never drops columns/tables. |
| **INF-02** | Duplicate legacy Vercel configs (`builds` + `routes`) without pinned Node runtime or Mumbai (`bom1`) region. | `/vercel.json`, `/backend/vercel.json` | **HIGH** | Consolidate into a single modern `vercel.json` with `functions` config and `regions: ["bom1"]`; pin Node `20.x` in `package.json`. | Confirm active Vercel Root Directory | Deploy to Vercel Preview; verify `x-vercel-id` header shows `bom1` and `node -v` is `20.x`. |
| **INF-03** | Self-hosted PostgreSQL connectivity from Vercel risks public `5432` exposure and connection exhaustion (no PgBouncer config in repo). | Infrastructure / `backend/src/server.js:20` | **CRITICAL** | Deploy PgBouncer (transaction mode) + TLS `verify-full`; adopt Option A (private VPC API+DB) or managed pooled DB in `ap-south-1`. | User approval on Topology Option A vs B | Port scan `5432` externally (must be closed/filtered); run k6 concurrency test verifying connections stay below `max_connections`. |
| **INF-04** | Web Admin Dashboard is a static HTML file with fake Ahmedabad data and zero backend connectivity. | `/admin-dashboard/index.html` | **CRITICAL** | Replace with authenticated Admin web app fetching live PostgreSQL API endpoints in Phase 4. | Phase 2 Auth + Phase 4 Admin API | Verify every KPI and table row matches live SQL query results in staging DB. |
| **INF-05** | `PrismaCloudSyncEngine.kt` polls full unpaginated `/api/realtime/snapshot` every 8s and ignores remote soft deletes (`deletedAt`). | `/app/src/main/java/com/example/data/PrismaCloudSyncEngine.kt`, `/app/src/main/java/com/example/ui/VastumViewModel.kt:301` | **HIGH** | Replace with cursor-paginated endpoints (`GET /api/properties`), UUID primary/remote key mapping, soft-delete reconciliation, and FCM push triggers (Phase 5). | Phase 3 Marketplace API | Delete a property in staging DB; verify Android client removes it without full-table download. |
| **INF-06** | `VastumApiService` Retrofit contract is dead code; active app uses raw `OkHttpClient` to `/api/realtime/*`. | `/app/src/main/java/com/example/security/SecurityVault.kt:323` | **MEDIUM** | Align OpenAPI contract, instantiate authenticated Retrofit/OkHttp client for Phase 2–5 endpoints, and retire unauthenticated `/api/realtime/*` after tester APK upgrade. | Phase 2 & 3 API contracts | Contract test suite verifies 100% alignment between Android DTOs and Express Zod schemas. |
| **INF-07** | `docker-compose.yml` references missing `Dockerfile`, exposes DB/Redis on public interfaces (`0.0.0.0`), and includes default DB password. | `/backend/docker-compose.yml` | **MEDIUM** | Bind local ports to `127.0.0.1:5432:5432`, remove default passwords, and add hardened multi-stage `Dockerfile` for staging/local parity. | None | Run `docker compose config` and verify ports bind only to localhost. |
| **INF-08** | Release APK builds without R8 obfuscation (`isMinifyEnabled = false`) and permits cloud/device backup (`allowBackup="true"`). | `/app/build.gradle.kts:46`, `/app/src/main/AndroidManifest.xml:14`, `/app/proguard-rules.pro` | **HIGH** | Add ProGuard keep rules, enable `isMinifyEnabled = true` & `isShrinkResources = true` in Phase 5, and set `android:allowBackup="false"`. | Phase 5 APK hardening | Decompile release AAB with `jadx-gui` and verify classes obfuscated and `allowBackup=false` in merged manifest. |
