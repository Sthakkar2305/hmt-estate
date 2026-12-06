# HMT Estate — Phase 2 Implementation Plan: Backend Security & Authentication (`PHASE_2_IMPLEMENTATION_PLAN.md`)

**Prerequisite Gate:** Do **NOT** start Phase 2 code changes until Phase 1 is completed and approved:
1. Verified production PostgreSQL backup & isolated restore test completed.
2. Isolated Staging PostgreSQL + PgBouncer + Staging API environment live (with Preview env decoupled from Production).
3. Baseline Prisma migration (`20261205000000_baseline_init`) resolved on Staging and `prisma db push --accept-data-loss` removed.

---

## 1. Phase 2 Goals & Deliverables

Build an independently verified, production-grade authentication, authorization, validation, and rate-limiting layer in `/backend` (deployed to **Staging** first, preserving existing production tester compatibility):

1. Server-side registration & login with **Argon2id** password hashing (`users`, `roles`, `user_roles`).
2. Email/Phone **OTP verification** and **password reset** flow (`otp_codes` table with hashed 6-digit OTPs, 10-min TTL, max 5 attempts).
3. Short-lived **JWT Access Tokens (15m)** + **Rotating Refresh Tokens (30d)** stored hashed in `refresh_tokens` with token-family reuse detection and logout revocation.
4. Strict **RBAC (`USER`, `OWNER`, `ADMIN`)** and **Resource Ownership Middleware** (eliminating IDOR).
5. **AES-256-GCM field-level encryption** utility for `users.phone_encrypted` (random 12-byte IV per write, auth tag verified on read).
6. **Zod validation** on every request body/query/param + **centralized PII-free error handler** + **structured JSON logging**.
7. **Redis-backed Rate Limiting** (`express-rate-limit` + `rate-limit-redis`), **Helmet** security headers, and **strict CORS allowlist**.

---

## 2. Additive Phase 2 Prisma Migration (`*_phase2_auth_security`)

Zero breaking changes to existing tables:
- Seed lookup rows in `roles`: `USER`, `OWNER`, `ADMIN`.
- Add nullable security columns to `users`: `city_preference VARCHAR(64) DEFAULT 'Himmatnagar'`, `failed_login_attempts INT DEFAULT 0`, `locked_until TIMESTAMPTZ NULL`, `last_login_at TIMESTAMPTZ NULL`.
- Add `@@index([familyId])` on `refresh_tokens`.
- Add new table `otp_codes`:
  - `id UUID PK`, `user_id UUID FK -> users(id) ON DELETE CASCADE`, `purpose VARCHAR(32)` (`VERIFY_EMAIL` | `PASSWORD_RESET`), `code_hash VARCHAR(128)`, `attempts INT DEFAULT 0`, `expires_at TIMESTAMPTZ`, `consumed_at TIMESTAMPTZ NULL`, `created_at TIMESTAMPTZ DEFAULT now()`.
  - Index on `(user_id, purpose, consumed_at)`.

---

## 3. Backend Modular Structure to Implement in `/backend/src/`

| Module Path | Responsibility |
|---|---|
| `src/config/env.js` | Fail-fast validation (remove predictable JWT/AES fallback strings); fix `verifyRazorpayPaymentSignature` buffer-length check before `timingSafeEqual`. |
| `src/lib/logger.js` | Structured JSON logger (`pino`) with strict redaction of passwords, tokens, phones, emails, and secrets. |
| `src/lib/crypto.js` | Argon2id (`argon2.hash` / `argon2.verify`), AES-256-GCM encrypt/decrypt for phone numbers, SHA-256 token hashing (`refresh_tokens.token_hash`, `otp_codes.code_hash`). |
| `src/middleware/security.js` | `helmet()` (HSTS, nosniff, frameguard, CSP), strict `cors()` allowlist, request ID correlation (`X-Request-Id`), Redis-backed rate limiters (`authLimiter`, `otpLimiter`, `apiLimiter`). |
| `src/middleware/validate.js` | Reusable Zod validation middleware for `req.body`, `req.query`, and `req.params`. |
| `src/middleware/auth.js` | `requireAuth` (verifies Bearer JWT + checks `user.accountStatus === 'ACTIVE'`), `requireRole(...roles)`, `requireOwnership(resourceFetcher)`. |
| `src/middleware/errorHandler.js` | Centralized error handler returning standardized `{ success: false, code, message, requestId }` — never exposes Prisma/SQL details or stack traces. |
| `src/routes/auth.routes.js` | Full `/api/v1/auth/*` endpoints (see contract table below). |
| `src/routes/health.routes.js` | Hardened `GET /api/health` (live DB `SELECT 1`, Redis ping, Git SHA, masked DB host). |

---

## 4. Phase 2 API Contract (`/api/v1/auth/*`)

| Method & Route | Auth / Rate Limit | Request Schema (Zod) | DB Side Effects | Response |
|---|---|---|---|---|
| `POST /api/v1/auth/register` | Public • 5 req / 15m per IP | `{ fullName, email, phone, password (min 8), role: 'USER' \| 'OWNER', city }` (blocks `ADMIN` self-registration!) | Creates `users` (Argon2id + AES-GCM phone), `user_roles`, `otp_codes`, `audit_logs` | `201`: `{ user (no passwordHash/raw phone), verificationRequired: true }` |
| `POST /api/v1/auth/verify-otp` | Public • 5 req / 10m | `{ email, code (6 digits), purpose: 'VERIFY_EMAIL' }` | Verifies hashed OTP + expiry, sets `users.is_email_verified=true`, marks `consumed_at`, issues access + refresh token (`refresh_tokens`) | `200`: `{ accessToken, refreshToken, user, role }` |
| `POST /api/v1/auth/login` | Public • 5 req / 15m per IP+email | `{ email, password, expectedRole: 'USER' \| 'OWNER' \| 'ADMIN' }` | Verifies Argon2id hash, checks lockout (`locked_until`) & `account_status='ACTIVE'`, checks role match, creates `refresh_tokens` row + `audit_logs` | `200`: `{ accessToken, refreshToken, user, role }` (or `401`/`403`/`423`) |
| `POST /api/v1/auth/refresh` | Public • 20 req / 15m | `{ refreshToken }` | Looks up SHA-256 hash in `refresh_tokens`; if already revoked → **revokes entire `family_id`** (theft response) & returns `401`; else revokes old & issues rotated token pair | `200`: `{ accessToken, refreshToken }` |
| `POST /api/v1/auth/logout` | `requireAuth` | `{ refreshToken }` | Marks refresh token (and optionally family) `is_revoked=true`; writes `audit_logs` | `200`: `{ success: true }` |
| `POST /api/v1/auth/forgot-password` | Public • 3 req / 15m | `{ email }` | Always returns generic `200` (prevents email enumeration); if account exists, stores hashed OTP (`PASSWORD_RESET`) | `200`: `{ message: "If account exists, reset code sent" }` |
| `POST /api/v1/auth/reset-password` | Public • 5 req / 15m | `{ email, code, newPassword }` | Verifies OTP, updates `password_hash` (Argon2id), **revokes all existing `refresh_tokens`** for user | `200`: `{ success: true }` |
| `GET /api/v1/auth/me` | `requireAuth` | None | Reads current `users` + `user_roles` from PostgreSQL | `200`: `{ id, fullName, email, role, isEmailVerified, accountStatus }` |

---

## 5. Phase 2 Verification Criteria (Must All Pass on Staging Before Phase 3)

- [ ] **Real PostgreSQL Integration Suite (Vitest + Supertest):**
  - Register Buyer & Seller → verify Argon2id hash and AES-256-GCM encrypted phone in PostgreSQL.
  - Attempt registering `role: "ADMIN"` → rejected with `400`/`403`.
  - Login Buyer with `expectedRole: "OWNER"` → rejected with `403` (enforcing Cars24-style portal separation server-side).
  - Brute-force 6 wrong passwords → triggers `429`/`423` lockout persisted in DB/Redis.
  - Refresh token rotation works; replaying an already-rotated refresh token revokes the entire token family in `refresh_tokens`.
  - Password reset revokes all active sessions across devices.
  - Suspended user (`account_status='SUSPENDED'`) immediately receives `403` on `GET /api/v1/auth/me`.
  - Unset `JWT_ACCESS_SECRET` in `NODE_ENV=production` causes fail-fast startup exit.
  - Malformed JSON / SQLi payloads return `400` without leaking stack traces or Prisma messages.
- [ ] **Zero Impact Check:** Existing production tester APK (`versionCode = 2`) remains unaffected while Phase 2 runs and is verified exclusively on Staging.
