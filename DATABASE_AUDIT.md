# HMT Estate — Phase 0 & Phase 1 PostgreSQL & Room Database Audit (`DATABASE_AUDIT.md`)

**Audit Date:** 2026-12-05  
**Scope:** Prisma PostgreSQL Schema (`/backend/prisma/schema.prisma`), Migration History, Self-Hosted PostgreSQL Host Inspection Procedure, and Android Room Cache (`/app/src/main/java/com/example/data/`).  
**Safety Compliance:** Zero production queries executed from this container; zero destructive commands run.

---

## 1. Existing Prisma PostgreSQL Schema Inventory (Verified From Repo)

`/backend/prisma/schema.prisma` defines **17 tables** targeting `postgresql` with `url = env("DATABASE_URL")` and `directUrl = env("DIRECT_URL")`:

| Table (`@@map`) | Prisma Model | Primary Key | Key Constraints & Indexes | Actual Schema Defects Found |
|---|---|---|---|---|
| `users` | `User` | `UUID` | `@unique(email)`, `@@index([email])` | Missing `city_preference`, `failed_login_attempts`, `locked_until`, `last_login_at`. No partial unique index excluding soft-deleted rows if re-registration is desired. |
| `roles` | `Role` | `Int (auto)` | `@unique(name)` | Good normalized RBAC lookup (`OWNER`, `USER`, `ADMIN`), but **never queried or populated** in `backend/src/server.js`. |
| `user_roles` | `UserRole` | `UUID` | `@@unique([userId, roleId])`, cascade delete | Unused by current `server.js`. |
| `properties` | `Property` | `UUID` | `@@index([city, locality, listingType, propertyCategory, moderationStatus])`, `@@index([updatedAt])` | **Defect 1:** Hardcoded default PII (`ownerName: "Rajeshbhai Patel"`, `ownerPhone: "+91 98250 88891"`, `ownerEmail: "owner@hmtestate.in"`). **Defect 2:** Uses `Float` (`priceInLakhs`) for monetary values instead of exact `BigInt`/`Decimal` in rupees (`price_inr`). **Defect 3:** Missing index on `(ownerId, deletedAt)` and `(moderationStatus, deletedAt, isFeatured, createdAt, id)` for cursor pagination. |
| `property_images` | `PropertyImage` | `UUID` | `@@index([propertyId, displayOrder])` | Never populated by current `server.js` or Android app. Missing `cdn_url` or deterministic key contract + `is_verified`. |
| `amenities` | `Amenity` | `Int (auto)` | `@unique(name)` | Unused (`properties.amenities_csv` stores comma-separated text instead). |
| `property_amenities` | `PropertyAmenity` | Composite `(propertyId, amenityId)` | Cascade delete | Unused. |
| `booking_slots` | `BookingSlot` | `UUID` | `@@unique([propertyId, dayOfWeek, slotLabel])` | Unused. |
| `bookings` | `Booking` | `UUID` | `@@unique([propertyId, customerId, visitDate, timeSlot])`, `@@index([propertyId, status])`, `@@index([updatedAt])` | `visitDate` stored as arbitrary `String` instead of `DATE` or strict ISO-8601 `YYYY-MM-DD`; missing index on `(customerId, createdAt)`. |
| `listing_plans` | `ListingPlan` | `UUID` | `@unique(code)`, `Decimal(10,2)` | Unused by current `server.js`. |
| `listing_subscriptions` | `ListingSubscription` | `UUID` | `@unique(paymentId)` | Unused by current `server.js`. |
| `payments` | `Payment` | `UUID` | `@unique(razorpayOrderId)`, `@unique(razorpayPaymentId)`, `@unique(webhookEventId)`, `@@index([userId, status])` | `propertyId` is non-nullable, which blocks non-property payments unless carefully modeled; missing `idempotency_key`, `currency`, `refund_id`, `refunded_at`. |
| `invoices` | `Invoice` | `UUID` | `@unique(invoiceNumber)`, `@unique(paymentId)` | Unused; default GSTIN `"24AABCV4910Q1Z4"` hardcoded in schema. |
| `favorites` | `Favorite` | Composite `(userId, propertyId)` | Cascade delete | Never written to by `server.js` or Android app (favorites are local Room only). |
| `notifications` | `Notification` | `UUID` | `@@index([userId, isRead])` | Never written to by `server.js`; missing `device_push_tokens` table for FCM. |
| `refresh_tokens` | `RefreshToken` | `UUID` | `@unique(tokenHash)`, `@@index([userId, isRevoked])` | Unused; missing index on `familyId` for token-reuse family revocation. |
| `audit_logs` | `AuditLog` | `UUID` | `@@index([entityType, entityId])` | Unused; missing index on `(actorId, createdAt)` and `(action, createdAt)`. |
| `admin_settings` | `AdminSetting` | `key (String)` | PK `key` | Unused by `server.js` (platform config currently lives only in Android Room `platform_config`). |
| `property_unlocks` | `PropertyUnlock` | `UUID` | `@@index([createdAt])` | **Critical Defect:** Denormalized table with **NO foreign keys** (`property_id`, `buyer_id`, `payment_id` missing!), stores plaintext `owner_phone` & `buyer_phone`, and has no `@@unique([propertyId, buyerId])` constraint to prevent duplicate unlocks! |

### Missing Tables Required for Full Production Scope
1. `email_verifications` / `otp_codes` (hashed OTP, expiry, attempt counter, purpose: `VERIFY_EMAIL` / `PASSWORD_RESET`)
2. `device_push_tokens` (FCM token per user/device, platform, `cute_alerts_enabled`, updated timestamp)
3. `reviews` (verified-visit buyer reviews: `property_id`, `reviewer_id`, `booking_id`, `rating`, `comment`, `moderation_status`, unique per `(property_id, reviewer_id)`)

---

## 2. Prisma Migration History Audit

- **Observed State:** `/backend/prisma/migrations/` **DOES NOT EXIST** (verified via directory listing: `/backend/prisma/` contains only `schema.prisma`).
- **Root Cause:** `/backend/package.json` uses `prisma db push --accept-data-loss`, which bypasses `_prisma_migrations` entirely and mutates production tables without version control or rollback trails.
- **Impact:** Zero audit trail of schema drift; high risk of accidental column/table drops during Vercel builds.
- **Remediation:** Create an initial baseline migration from the existing production schema (see `MIGRATION_AND_ROLLBACK_PLAN.md`) and permanently remove `prisma db push --accept-data-loss`.

---

## 3. Android Local Room Database Audit (`VastumDatabase.kt`)

| Room Table (`version = 5`) | Primary Key | Sync Direction Today | Actual Defects |
|---|---|---|---|
| `properties` | Local `Int` (auto) | Pulls from `/api/realtime/snapshot`, pushes `CREATE_PROPERTY` / `MODERATE_PROPERTY` / `TOGGLE_FEATURED` / `DELETE_PROPERTY` | Missing `remoteUuid: String` column! Merges remote rows using `"${title.lowercase()}|${locality.lowercase()}"`, causing duplicates on rename and orphaned rows on remote delete. |
| `site_visits` | Local `Int` (auto) | Pushes `CREATE_BOOKING` only (broken mapping on server) | Never pulls remote booking status updates from PostgreSQL. |
| `users` | Local `Int` (auto) | Local-only | Acts as primary auth database instead of cache! Accounts lost on uninstall or switching devices. |
| `payments` | Local `Int` (auto) | Local-only (server creates separate payment row on `CREATE_PROPERTY`) | Out of sync with PostgreSQL `payments`; refunds never propagate. |
| `property_unlocks` | Local `Int` (auto) | Pushes `BUYER_UNLOCK`, never pulls | Buyer loses paid ₹89 unlock if they reinstall the app or switch phones! |
| `notifications` | Local `Int` (auto) | Local-only | Unread/read state not synced across devices. |
| `platform_config` | Fixed `id = 1` | Local-only | Admin fee/bypass changes never sync from PostgreSQL `admin_settings` to other devices. |

- **Additional Room Defect:** `exportSchema = false` and `.fallbackToDestructiveMigration(true)` silently wipe local SQLite state on any version bump. Once PostgreSQL is authoritative (Phase 5), Room becomes a pure disposable cache with `remoteId` keys and explicit migration/cache invalidation.

---

## 4. Self-Hosted PostgreSQL Host Inspection Checklist (Step 3)

> **Important:** This workspace container cannot and must not scan or connect to your live self-hosted PostgreSQL server. Run these **strictly read-only** SQL commands on your PostgreSQL host using a read-only/admin session and record the outputs before Phase 1 execution:

```sql
-- 1. PostgreSQL Version & SSL/TLS Status
SELECT version();
SHOW ssl;
SHOW ssl_min_protocol_version;
SELECT datname, usename, client_addr, ssl, version AS tls_version, cipher
FROM pg_stat_ssl
JOIN pg_stat_activity USING (pid)
WHERE datname = current_database();

-- 2. Database Size & Table Row Counts
SELECT pg_size_pretty(pg_database_size(current_database())) AS db_size;
SELECT schemaname, relname AS table_name, n_live_tup AS approx_rows,
       pg_size_pretty(pg_total_relation_size(relid)) AS total_size
FROM pg_stat_user_tables
ORDER BY pg_total_relation_size(relid) DESC;

-- 3. Connection Limits & Active Connections
SHOW max_connections;
SELECT state, count(*) FROM pg_stat_activity GROUP BY state;

-- 4. Database Roles & Privileges (Verify app user is NOT superuser!)
SELECT rolname, rolsuper, rolcreaterole, rolcreatedb, rolcanlogin, rolconnlimit
FROM pg_roles
WHERE rolname NOT LIKE 'pg_%';

-- 5. Existing Indexes, Constraints & Prisma Migration Table Check
SELECT tablename, indexname, indexdef FROM pg_indexes WHERE schemaname = 'public' ORDER BY tablename;
SELECT to_regclass('public._prisma_migrations') AS prisma_migrations_table;

-- 6. Backup / WAL Archiving Status
SHOW archive_mode;
SHOW wal_level;
```

### Network & Host Read-Only Checks (Run on PostgreSQL Server Shell)
```bash
# Confirm PostgreSQL listen_addresses & pg_hba.conf rules (do NOT edit yet)
sudo -u postgres psql -c "SHOW listen_addresses;"
sudo -u postgres psql -c "SHOW hba_file;"
# Check which interfaces port 5432 is bound to
ss -tlnp | grep 5432
# Check host firewall status (read-only)
sudo ufw status verbose
```

---

## 5. Database Findings Register

| ID | Actual Problem | Exact File / Component | Severity | Recommended Fix | Dependencies | Verification Procedure |
|---|---|---|---|---|---|---|
| **DB-01** | No `backend/prisma/migrations/` folder; schema managed by `prisma db push --accept-data-loss`. | `/backend/prisma/`, `/backend/package.json:8` | **CRITICAL** | Baseline existing prod schema into `migrations/0_init/migration.sql` and mark applied via `prisma migrate resolve --applied 0_init`. | Verified DB backup | `prisma migrate status` reports "Database schema is up to date" with 0 drift. |
| **DB-02** | `property_unlocks` lacks foreign keys (`property_id`, `buyer_id`, `payment_id`), lacks unique `(property_id, buyer_id)` constraint, and stores plaintext phones. | `/backend/prisma/schema.prisma:324-340` | **CRITICAL** | Add nullable FK columns in additive migration, backfill where possible, enforce unique `(property_id, buyer_id)` + verified payment link, and stop storing plaintext owner phone. | Phase 1 backup + Phase 3/4 rollout | Insert duplicate unlock in staging DB; verify PostgreSQL rejects with unique violation (`23505`). |
| **DB-03** | Hardcoded real-looking PII defaults (`Rajeshbhai Patel`, `+91 98250 88891`, `owner@hmtestate.in`) on `Property` columns. | `/backend/prisma/schema.prisma:64-66` | **HIGH** | Remove hardcoded defaults via additive/alter migration; derive owner info exclusively via `ownerId -> users` relation. | Phase 3 Owner UUID mapping | Create property without `ownerName`; verify API populates from authenticated `users` row or rejects missing relation. |
| **DB-04** | Monetary values stored as IEEE-754 `Float` (`priceInLakhs`) rather than exact integer rupees (`BigInt` / `Decimal`). | `/backend/prisma/schema.prisma:78-79` | **HIGH** | Add `priceInr BigInt` and `securityDepositInr BigInt` columns (additive migration), backfill from `ROUND(price_in_lakhs * 100000)`, dual-write during transition, then deprecate float columns. | Phase 1 backup | Test exact ₹1,23,45,678 round-trip write/read with zero floating-point drift. |
| **DB-05** | Single database role likely shared between migrations and runtime app queries (verify via Section 4 SQL). | Self-hosted PostgreSQL / `DATABASE_URL` vs `DIRECT_URL` | **HIGH** | Create least-privilege `hmt_app_rw` (DML only: `SELECT, INSERT, UPDATE, DELETE`, no `DROP/ALTER/CREATE`) for runtime `DATABASE_URL`, and `hmt_migrator` (DDL) exclusively for CI/CD `DIRECT_URL`. | Host PostgreSQL access | Attempt `DROP TABLE` using `hmt_app_rw`; verify `permission denied`. |
| **DB-06** | Android Room merges remote properties by `title|locality` instead of backend `UUID`, causing duplicates & stale deleted rows. | `/app/src/main/java/com/example/data/PrismaCloudSyncEngine.kt:125`, `VastumEntities.kt` | **HIGH** | Add `remoteId: String` unique index to Room cache entities in Phase 5 and reconcile remote `deletedAt` tombstones. | Phase 3 UUID APIs | Rename and soft-delete property in PostgreSQL; verify Android cache updates in-place and removes deleted listing. |
| **DB-07** | Missing composite pagination indexes and missing `otp_codes`, `device_push_tokens`, and `reviews` tables. | `/backend/prisma/schema.prisma` | **MEDIUM** | Add versioned Prisma migrations for new tables + `CREATE INDEX CONCURRENTLY` for keyset pagination & search filters. | Phase 2–4 milestones | Run `EXPLAIN (ANALYZE, BUFFERS)` on filtered search queries; verify Index Scan (`<20ms`) at 100K+ synthetic rows. |
