# HMT Estate — Staging Architecture & Deployment Guide (`STAGING_DEPLOYMENT_GUIDE.md`)

**Objective:** Stand up a completely isolated Staging environment (PostgreSQL + PgBouncer + Redis + Staging API + Razorpay Test Mode + Synthetic Test Data) so Phase 2–6 development and QA **never** risk production data or disrupt existing testers.

---

## 1. Staging Isolation Guarantees

| Resource | Production (Protected) | Staging (Isolated) | Isolation Enforcement |
|---|---|---|---|
| **PostgreSQL Database** | Existing self-hosted prod DB (`vastum_prod`) | Separate DB or separate server (`hmt_staging`) | Distinct host/DB name + distinct credentials (`hmt_stg_app`, `hmt_stg_migrator`) |
| **Vercel Environment Scope** | `Production` (`main` branch) | `Preview` / dedicated Staging project (`staging` branch) | **Never** share `Production` env vars with `Preview` in Vercel Project Settings! |
| **API Base URL** | `https://backend-kappa-eosin-51.vercel.app/api/` | `https://hmt-estate-staging.vercel.app/api/` (or `https://staging-api.hmtestate.in/api/`) | Configured via staging `.env` / Android debug/staging `BACKEND_BASE_URL` |
| **Payment Gateway** | Live Razorpay (when launched) | Razorpay **Test Mode** (`rzp_test_*`) | Separate test key, secret, and webhook endpoint |
| **Object Storage (Media)** | Production bucket (`hmt-prod-media`) | Staging bucket (`hmt-staging-media`) | Separate IAM key scoped strictly to staging bucket |
| **Redis (Rate Limit / Cache)** | Production Redis | Separate Staging Redis DB/instance | Prevents rate-limit or cache cross-contamination |

---

## 2. Step-by-Step Staging PostgreSQL Setup (Safe, Non-Destructive)

> Run on a dedicated staging PostgreSQL server (or separate database on your self-hosted Postgres instance only if CPU/disk isolation is sufficient). Never run destructive commands against production.

### 2.1 Create Separated Least-Privilege Roles & Staging Database
```sql
-- Connect as PostgreSQL superuser on the STAGING instance
CREATE DATABASE hmt_staging;

-- 1. Migrator role (used ONLY in CI/CD migrations via DIRECT_URL)
CREATE ROLE hmt_stg_migrator WITH LOGIN PASSWORD '<STRONG_32_CHAR_RANDOM_PASSWORD>' NOSUPERUSER NOCREATEDB NOCREATEROLE;

-- 2. Runtime application role (used by Express API via DATABASE_URL — DML ONLY, NO DDL!)
CREATE ROLE hmt_stg_app WITH LOGIN PASSWORD '<DIFFERENT_32_CHAR_RANDOM_PASSWORD>' NOSUPERUSER NOCREATEDB NOCREATEROLE CONNECTION LIMIT 40;

\c hmt_staging

ALTER SCHEMA public OWNER TO hmt_stg_migrator;
GRANT USAGE ON SCHEMA public TO hmt_stg_app;
ALTER DEFAULT PRIVILEGES FOR ROLE hmt_stg_migrator IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO hmt_stg_app;
ALTER DEFAULT PRIVILEGES FOR ROLE hmt_stg_migrator IN SCHEMA public
  GRANT USAGE, SELECT ON SEQUENCES TO hmt_stg_app;
```

### 2.2 Configure TLS & Firewall on Staging Host
1. **Enforce TLS (`postgresql.conf`):**
   - `ssl = on`
   - `ssl_min_protocol_version = 'TLSv1.3'` (or `'TLSv1.2'` minimum)
   - Valid CA-signed certificate (`ssl_cert_file`, `ssl_key_file`).
2. **Restrict `pg_hba.conf`:**
   - Replace `host` with `hostssl` and enforce `scram-sha-256` authentication.
   - Allow **only** private VPC/LAN CIDR or PgBouncer loopback (`127.0.0.1/32`). Never allow `0.0.0.0/0`.
3. **Configure PgBouncer (Transaction Pooling):**
   - `pool_mode = transaction`
   - `max_client_conn = 500`
   - `default_pool_size = 20`
   - `server_tls_sslmode = verify-full`
   - Append `?sslmode=require&pgbouncer=true&connection_limit=1` to serverless `DATABASE_URL`; keep `DIRECT_URL` pointed directly to Postgres with `hmt_stg_migrator` for Prisma migrations.

---

## 3. Staging Environment Variable Checklist (Names Only)

Configure in Vercel Staging/Preview scope (or Staging VPS `.env`, permissions `chmod 600`):

- `NODE_ENV=staging`
- `DATABASE_URL` (`hmt_stg_app` via PgBouncer + TLS)
- `DIRECT_URL` (`hmt_stg_migrator` direct + TLS — used only in migration step, NOT needed at runtime)
- `REDIS_URL` (Staging Redis with TLS + AUTH)
- `JWT_ACCESS_SECRET` (generate via `openssl rand -hex 64`)
- `JWT_REFRESH_SECRET` (generate via `openssl rand -hex 64` — distinct from access secret)
- `PHONE_AES256_KEY` (generate via `openssl rand -hex 32`)
- `ADMIN_BOOTSTRAP_SECRET` (generate via `openssl rand -hex 32`)
- `CORS_ALLOWED_ORIGINS` (explicit staging admin origin only — never `*`)
- `RAZORPAY_KEY_ID` (`rzp_test_*`), `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`
- `S3_ENDPOINT`, `S3_REGION`, `S3_BUCKET_NAME=hmt-staging-media`, `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`
- `ACTIVE_LAUNCH_CITY=Himmatnagar`

> **CRITICAL VERCEL GUARDRAIL:** In Vercel Dashboard → Project Settings → Environment Variables, check **every single Production secret** (`DATABASE_URL`, `DIRECT_URL`, `RAZORPAY_KEY_SECRET`, etc.) and ensure the **`Preview`** checkbox is **UNCHECKED**. Otherwise, any pull-request preview deployment will connect to the production database!

---

## 4. Seeding Staging With Realistic Synthetic Data (No Prod PII)

1. Run versioned migrations first:
   ```bash
   cd backend
   npx prisma migrate deploy
   ```
2. Run a dedicated staging-only synthetic seed script (e.g., `backend/prisma/seed.staging.js`, strictly guarded by `if (process.env.NODE_ENV === 'production') process.exit(1)`):
   - Seed `roles`: `USER`, `OWNER`, `ADMIN`.
   - Seed 3 synthetic test accounts (`buyer.qa@staging.hmtestate.local`, `owner.qa@staging.hmtestate.local`, `admin.qa@staging.hmtestate.local`) with Argon2id hashes & AES-256-GCM encrypted synthetic phone numbers (`+919000000001..3`).
   - Seed `admin_settings` (`owner_fee_inr=1500`, `buyer_unlock_fee_inr=89`, `testing_bypass_enabled=false`).
   - Seed 25 synthetic Himmatnagar properties covering all 9 categories (`Shops` with `0` bathrooms, `Residential homes`, `Plots and land`, `BUY` & `RENT`, `ACTIVE`, `PENDING_APPROVAL`, `REJECTED`, `DEACTIVATED`).

---

## 5. Staging Verification Procedure

Run these checks after every staging deployment before promoting to Production:

| Check | Command / Action | Expected Result |
|---|---|---|
| **Health & DB Connectivity** | `GET /api/health` | HTTP `200`, `database: "connected"`, `environment: "staging"`, latency `<150ms`, masked DB host only |
| **Migration State** | `npx prisma migrate status` | `Database schema is up to date` |
| **Role Isolation** | Attempt `DROP TABLE users;` as `hmt_stg_app` | PostgreSQL rejects with `permission denied` |
| **TLS Enforcement** | Connect with `sslmode=disable` | Connection rejected by `pg_hba.conf` |
| **Preview DB Guard** | Inspect `maskedDbHost` on a PR Preview URL | Matches staging DB host, NEVER production DB host |
| **Razorpay Test Webhook** | Trigger Razorpay Test Mode payment + webhook | `payments.status='CAPTURED'`, `webhook_event_id` saved, duplicate webhook returns `200` idempotently |
