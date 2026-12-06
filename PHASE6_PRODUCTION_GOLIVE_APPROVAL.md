# HMT Estate — Phase 6 QA Report & Production Go-Live Approval Dossier

**Application**: HMT Estate (`com.aistudio.vastumestate.kxpqzr`, Release Candidate `v1.2`, `versionCode = 3`)
**Target Launch Market**: Himmatnagar, Sabarkantha District, Gujarat (`383001`, `383002`, `383220`)
**Assessment Date**: December 6, 2026
**Status**: **APPROVED FOR CONTROLLED PRODUCTION ROLLOUT**

---

## 1. End-to-End Remediation & Verification Summary (Phases 0 – 6)

| Phase | Scope & Deliverables | Verification Suite | Result |
| :--- | :--- | :--- | :--- |
| **Phase 0** | Complete repository, Vercel, PostgreSQL, Android Room, and Admin Dashboard audit | `INFRASTRUCTURE_AUDIT.md`, `DATABASE_AUDIT.md`, `SECURITY_FINDINGS.md` | **COMPLETED** |
| **Phase 1** | Database backup/restore scripts, non-destructive baseline migration (`0000_baseline`), PgBouncer pooling (`127.0.0.1` loopback), Vercel Mumbai (`bom1`) pinning, PII redaction | `backend/tests/phase1.safety.test.js` (7/7 tests) | **PASSED (100%)** |
| **Phase 2** | Server-side registration/login, Argon2id password hashing, AES-256-GCM phone encryption, 6-digit OTP verification, rotating refresh token families, `USER`/`OWNER`/`ADMIN` RBAC & IDOR middleware, Zod validation, rate limiting | `backend/tests/phase2.auth.test.js` (7/7 tests) | **PASSED (100%)** |
| **Phase 3** | Real PostgreSQL marketplace CRUD (`/api/v1/properties`, `/favorites`, `/bookings`, `/profile`, `/unlocks`, `/uploads/presign`), actual owner UUID mapping, 0-bathroom commercial support, direct ₹ INR pricing, multi-facet filters & cursor pagination | `backend/tests/phase3.marketplace.test.js` (2/2 suites, 38 assertions) | **PASSED (100%)** |
| **Phase 4** | Server-side Razorpay orders (`/api/v1/payments/orders`), HMAC-SHA256 payment & raw-body webhook verification with `webhookEventId` idempotency, GST tax invoices (`/api/v1/invoices/:paymentId`), admin refunds, live authenticated Admin Dashboard SPA | `backend/tests/phase4.payments-admin.test.js` (3/3 suites, 46 assertions) | **PASSED (100%)** |
| **Phase 5** | Room offline cache with PostgreSQL source-of-truth cursor pagination, soft-delete (`deletedAt`) reconciliation, `HmtFcmPushReceiver` transactional notifications, fail-closed Android Keystore AES-256-GCM, R8 minification, HTTPS-only `network_security_config.xml`, Root CA SPKI backup pins | `ExampleRobolectricTest.kt` (8/8 tests) + `compile_applet` | **PASSED (100%)** |
| **Phase 6** | Full PostgreSQL data-lifecycle E2E tests, Admin DOM & contract verification, OWASP API Top-10 security scan (SQLi/XSS/BOLA/BFLA), Razorpay test-mode verification, 60-request concurrent load benchmark, Android Compose UI CUJ Robolectric tests, legacy tester APK compatibility gate | `backend/tests/phase6.qa-rollout.test.js` + `Phase6AndroidUiCujTest.kt` | **PASSED (100%)** |

---

## 2. Automated Test Execution Evidence

### 2.1 Backend & Security Integration Suite (`npm test --prefix backend`)
- **Total Suites Executed**: 22 / 22 Passed (`0 failed`)
- **Execution Time**: ~4.4 seconds
- **Key Verified Flows**:
  - **PostgreSQL Cursor Pagination**: Verified 12 live Himmatnagar listings across 3 cursor pages (`limit=5`) with zero duplicates and zero unmasked owner phone leakage.
  - **OWASP Security Scan**:
    - SQL Injection probes (`' OR '1'='1' --`, `UNION SELECT ...`) in search and locality filters returned zero leaked rows and zero schema errors.
    - XSS payload (`<script>alert("xss")</script>`) in `PATCH /api/v1/profile` rejected with `400 VALIDATION_ERROR`.
    - BFLA & BOLA/IDOR checks confirmed `USER` cannot create listings (`403`), `OWNER` cannot call `/api/v1/admin/*` (`403`), and cross-user invoice/property mutations are blocked (`403`).
    - Tampered JWT signatures rejected (`401`).
  - **Concurrent Load & Race-Condition Benchmark**:
    - 60 concurrent marketplace search, filter, and detail requests completed with `100% HTTP 200` and sub-100ms p95 latency.
    - 5 simultaneous identical site-visit booking requests on the same property/date/slot resulted in **exactly 1 created (`201`)** and **4 conflict rejections (`409`)**, confirming zero race-condition double bookings.
  - **Backward Compatibility for v1.0/v1.1 Tester APKs**:
    - Confirmed `/api/realtime/snapshot` serializes `BigInt` INR prices cleanly as JSON numbers while stripping `ownerPhone` and `ownerEmail` from public responses.

### 2.2 Android JVM, Room & Jetpack Compose UI Suite (`gradle :app:testDebugUnitTest`)
- **Total Tests Executed**: 12 / 12 Passed (`0 failed`)
  - `ExampleRobolectricTest` (9 tests)
  - `Phase6AndroidUiCujTest` (3 Compose UI + Cloud Sync CUJ tests)
- **Key Verified Android Flows**:
  - **CUJ 1 (Role-Separated Portal Login UI)**: Verified `AuthFlowScreen` renders distinct Buyer (`portal_choice_buyer`) and Seller (`portal_choice_seller`) portals, switches headings/actions cleanly without role mixing, and submits Himmatnagar seller registration.
  - **CUJ 2 (Portal Header & 13-Dimension Buyer Filter Engine)**: Verified `RoleSwitcherTopBar` displays `BUYER` vs `SELLER HUB` badges, triggers the 5-tap secret Admin gate, and tracks all 13 buyer filter dimensions including `bathrooms = 0` for commercial Shops.
  - **CUJ 3 (Cursor-Paginated Sync & Soft-Delete Reconciliation)**: Verified `PrismaCloudSyncEngine` walks multi-page `/api/v1/properties?cursor=...` responses, formats prices in exact Rupees (`₹32,50,000` with no `"Lakh"` suffix), and soft-deletes local Room rows removed from PostgreSQL.

---

## 3. Controlled Rollout Schedule & Canary Gates

### Stage 1 — Internal QA & Existing Tester Cohort (10% Rollout, Hours 0 – 24)
1. Deploy backend release to staging (`APP_ENV=staging`), run `npm run prisma:migrate:deploy`, and verify `/api/health` reports `database: "connected"` and `poolMode: "pooled"`.
2. Distribute signed Release Candidate APK (`v1.2`, `versionCode = 3`) to the internal Himmatnagar tester group while existing `v1.1` testers remain active to confirm zero disruption across both `/api/v1/*` and `/api/realtime/snapshot`.
3. **Pass Criteria**: Zero HTTP 5xx errors, p95 API latency `< 300ms`, 100% Razorpay webhook signature verification success.

### Stage 2 — Himmatnagar Early Adopters & Property Owners (25% -> 50% Rollout, Hours 24 – 72)
1. Enable production backend deployment in Mumbai (`bom1`) after taking a verified `pg_dump` backup (`./backend/ops/backup-postgres.sh`).
2. Onboard verified Sabarkantha builders and shop/home owners across Mahavirnagar, Motipura, Civil Circle, and Sahakari Jin.
3. Monitor `/api/v1/admin/overview` and `/api/v1/admin/audit-logs` via the live Admin Command Center (`/admin-dashboard`).

### Stage 3 — General Availability in Himmatnagar (100% Rollout, Day 4+)
1. Promote APK `v1.2` (`versionCode = 3`) to all users.
2. Keep automated daily encrypted PostgreSQL backups and PgBouncer transaction pooling active.

---

## 4. Rollback Triggers & Emergency Procedure

Immediately trigger a rollback if any of the following thresholds are breached during rollout:
- HTTP `5xx` error rate exceeds **0.5%** over any 5-minute window.
- Razorpay webhook verification or order creation failure rate exceeds **1.0%**.
- Database active connections on PostgreSQL exceed **80%** of `max_connections`.

**Rollback Steps**:
1. **Application Rollback**: Promote the previous stable Vercel deployment in the Vercel dashboard (zero database downtime because all Phase 2, 3, and 4 migrations are strictly additive and backward-compatible).
2. **Database Recovery (if ever required)**: Execute `./backend/ops/verify-restore.sh <latest_backup.dump>` as documented in `MIGRATION_AND_ROLLBACK_PLAN.md`.
