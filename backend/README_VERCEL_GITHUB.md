# Vastum Estate (Himmatnagar Edition) — Secure `.env`, Prisma PostgreSQL (`db.prisma.io`) & Vercel Deployment Guide

## 1. Security Architecture & `.gitignore` Protection
All sensitive files and credentials are strictly protected from accidental GitHub commits across `/.gitignore`, `/app/.gitignore`, and `/backend/.gitignore`:
- **Git-Ignored Secret Files**: `.env`, `.env.*`, `backend/.env`, `app/.env`, `*.jks`, `*.keystore`, `local.properties`, `node_modules/`, and `.vercel/` are never committed to GitHub.
- **Tracked Safe Templates**: `/.env.example` and `/backend/.env.example` contain safe placeholder keys only.
- **APK Credential Isolation**: In `/app/build.gradle.kts`, server-only secrets (`DATABASE_URL`, `DIRECT_URL`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`, `JWT_ACCESS_SECRET`, `JWT_REFRESH_SECRET`, `PHONE_AES256_KEY`, `S3_SECRET_ACCESS_KEY`, `REDIS_URL`) are explicitly listed in `secrets.ignoreList` so they are **never** compiled into the client Android APK `BuildConfig`.

## 2. Environment Modules
- **Backend Environment Module (`/backend/src/config/env.js`)**: Centralizes `DATABASE_URL`, `DIRECT_URL`, `BACKEND_BASE_URL`, `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`, `JWT_ACCESS_SECRET`, `JWT_REFRESH_SECRET`, `PHONE_AES256_KEY`, and `S3_*` settings with masked database host logging (`maskDatabaseUrl`) and timing-safe Razorpay HMAC-SHA256 verification.
- **Android Environment Module (`/app/src/main/java/com/example/security/EnvConfig.kt`)**: Centralizes client-safe `BuildConfig` variables (`BACKEND_BASE_URL`, `RAZORPAY_KEY_ID`, `GOOGLE_MAPS_API_KEY`, `API_CLIENT_ID`, `ACTIVE_LAUNCH_CITY`, `ENFORCE_HTTPS_ONLY`) and enforces HTTPS-only API connections.

## 3. Configuring Secrets in AI Studio & Vercel
1. **In Google AI Studio**: Open the **Secrets panel** in AI Studio to configure your `.env` values (`BACKEND_BASE_URL`, `RAZORPAY_KEY_ID`, `GOOGLE_MAPS_API_KEY`, etc.).
2. **In Vercel Dashboard** (for your Serverless Backend): Go to **Project Settings → Environment Variables** and add:
   - `DATABASE_URL` (your Prisma Postgres `postgres://...@db.prisma.io:5432/postgres?sslmode=require` connection string)
   - `DIRECT_URL` (same Prisma Postgres connection string)
   - `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET` (when ready)
   - `JWT_ACCESS_SECRET`, `JWT_REFRESH_SECRET`, `PHONE_AES256_KEY`
