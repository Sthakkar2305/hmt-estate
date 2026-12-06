# HMT Estate — Production Deployment & Operations Guide (`PRODUCTION_DEPLOYMENT_GUIDE.md`)

**Scope:** Safe production deployment workflow, database security, health checks, PII-free error logging, and rollback triggers for HMT Estate.  
**Precondition:** **NEVER** deploy directly to production without (1) verified staging sign-off, (2) a fresh verified PostgreSQL backup, and (3) explicit owner approval.

---

## 1. Pre-Deployment Production Checklist (Mandatory Gate)

Every production release MUST verify all items below before execution:

- [ ] **Backup Verified:** Fresh `pg_dump -Fc` snapshot taken within the last 60 minutes, checksum verified (`sha256sum`), and test-restored to an isolated verification DB (see `MIGRATION_AND_ROLLBACK_PLAN.md`).
- [ ] **Staging Sign-Off:** Identical commit SHA passed all automated integration tests, contract tests, security checks, and tester acceptance on Staging.
- [ ] **Zero Destructive Migrations:** Reviewed SQL diff in `backend/prisma/migrations/<timestamp>_<name>/migration.sql`; confirmed additive/expand-and-contract only (no `DROP TABLE`, no `DROP COLUMN`, no `prisma db push --accept-data-loss`).
- [ ] **Production Secrets Verified:** All production env vars (`DATABASE_URL`, `DIRECT_URL`, `JWT_*`, `PHONE_AES256_KEY`, `RAZORPAY_*` live keys, `S3_*`, `REDIS_URL`, `CORS_ALLOWED_ORIGINS`) set exclusively in Production scope; `TESTING_BYPASS_ENABLED=false`.
- [ ] **Separated DB Credentials:** Runtime API uses `hmt_prod_app` (DML-only via PgBouncer + TLS); CI/CD migration step uses `hmt_prod_migrator` (DDL direct).
- [ ] **Tester APK Compatibility Checked:** Confirmed whether existing distributed APKs (`versionCode = 2`) remain compatible or whether minimum-version upgrade notice is active.
- [ ] **Owner Approval Logged:** Explicit written approval obtained before running migration or flipping traffic.

---

## 2. Production Deployment Workflow

### Step 1 — Take Pre-Release Backup
Run the encrypted backup script on the PostgreSQL host and archive off-server (S3/R2 bucket with versioning + object lock). Confirm row counts before proceeding.

### Step 2 — Apply Forward-Only Versioned Database Migrations
Run strictly from CI/CD or controlled bastion using `hmt_prod_migrator` (`DIRECT_URL`):
```bash
cd backend
npx prisma migrate status
npx prisma migrate deploy
npx prisma migrate status
```
- Abort immediately if `migrate status` shows unexpected drift or failed migrations.

### Step 3 — Deploy Backend Application
- **If on Vercel (Option B):** Trigger production deployment from protected `main` branch (`vercel-build` runs `prisma generate` ONLY — never `prisma db push`). Confirm Function Region = `bom1` (Mumbai) and Node = `20.x`.
- **If on Private VPC/VPS with Express + PgBouncer + PostgreSQL (Option A — Recommended):**
  1. Build immutable Docker image tagged with Git SHA.
  2. Roll out zero-downtime blue/green or rolling restart behind Nginx/Caddy + Cloudflare WAF.
  3. Keep `backend-kappa-eosin-51.vercel.app` forwarding `/api/*` as a temporary compatibility reverse proxy until all tester APKs migrate to the custom domain (`api.hmtestate.in`).

### Step 4 — Post-Deployment Smoke & Health Checks
Execute immediately within 2 minutes of cutover:
1. `GET /api/health` → HTTP `200`, confirms:
   - API process alive + build Git SHA
   - Live PostgreSQL `SELECT 1` round-trip (`< 50ms`)
   - Redis ping OK
   - Zero secret/credential exposure (masked DB host only)
2. Verify unauthenticated `GET /api/v1/properties` returns HTTP `200` with paginated listings and **zero** owner phone numbers/emails.
3. Verify `GET /api/v1/admin/overview` unauthenticated returns HTTP `401`.
4. Verify `/.well-known/assetlinks.json` returns HTTP `200` with `com.aistudio.vastumestate.kxpqzr` SHA-256 fingerprint.

---

## 3. Centralized Error Logging & Observability (Zero PII)

To support debugging at 7.5M-user scale without leaking sensitive user data:

- **Structured JSON Logger (`pino` / `winston`):**
  - Include: `timestamp`, `level`, `requestId` (UUID per request), `method`, `route`, `statusCode`, `latencyMs`, `userId` (UUID only), `role`, `errorCode`.
  - **Strict Redaction List (NEVER log):** `authorization`, `cookie`, `password`, `passwordHash`, `otp`, `token`, `refreshToken`, `phone`, `ownerPhone`, `buyerPhone`, `email`, `razorpaySignature`, `DATABASE_URL`, `RAZORPAY_KEY_SECRET`.
- **Client-Safe Error Contract:**
  - Never send `err.message` or stack traces to clients in HTTP `500` responses. Return `{ "success": false, "error": "Internal server error", "requestId": "<uuid>" }`.
- **Alert Thresholds:**
  - 5xx error rate `> 1%` over 5 minutes → immediate Pager/Slack/Email alert.
  - API p95 latency `> 500ms` over 5 minutes → alert.
  - PostgreSQL active connections `> 75%` of `max_connections` → alert.
  - Razorpay webhook verification failure spike → security alert.
  - Daily backup job failure or missing off-site upload → critical alert.

---

## 4. Immediate Rollback Triggers & Execution

Trigger an immediate application rollback if any of the following occur within 30 minutes of deployment:
- `GET /api/health` fails 2 consecutive checks.
- 5xx rate exceeds `1%` or login/payment success rate drops below `98%`.
- Unintended PII exposure detected in any API payload.

**Rollback Action:**
1. **Application Rollback (`< 60 seconds`):**
   - Vercel: Dashboard → Deployments → select previous tagged stable deployment → **Instant Rollback**.
   - VPS/Docker: Re-point load balancer / `docker compose up -d` to previous immutable Git SHA image.
2. **Database Rollback:**
   - Because all migrations follow the **expand-and-contract** pattern (additive first), rolling back the application code remains 100% compatible with the migrated schema without dropping data!
   - Full point-in-time DB restore is reserved strictly for catastrophic data corruption (see `MIGRATION_AND_ROLLBACK_PLAN.md`).
