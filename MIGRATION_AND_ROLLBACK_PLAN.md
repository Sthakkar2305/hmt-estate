# HMT Estate — Backup, Baseline Migration & Rollback Plan (`MIGRATION_AND_ROLLBACK_PLAN.md`)

**Rule:** Never run `prisma db push --accept-data-loss`, `prisma migrate reset`, `TRUNCATE`, or `DROP` on production. Every schema change must be preceded by a verified backup and follow an additive expand-and-contract migration pattern.

---

## 1. Step 4 — Mandatory Pre-Migration Backup & Isolated Restore Verification

Execute these steps on your self-hosted PostgreSQL host **before touching any schema or running any Prisma command**:

### 1.1 Create Logical Custom-Format Backup + Checksum
```bash
export BACKUP_TS=$(date -u +%Y%m%d_%H%M%S)
export BACKUP_DIR="/var/backups/hmt_estate"
mkdir -p "$BACKUP_DIR" && chmod 700 "$BACKUP_DIR"

# 1. Create consistent transactional custom-format dump (non-blocking for reads/writes)
pg_dump \
  --format=custom \
  --compress=9 \
  --no-owner \
  --no-acl \
  --verbose \
  --dbname="$PROD_READ_OR_BACKUP_URL" \
  --file="$BACKUP_DIR/hmt_prod_${BACKUP_TS}.dump"

# 2. Create human-readable schema-only snapshot for documentation & diffing
pg_dump \
  --schema-only \
  --no-owner \
  --no-acl \
  --dbname="$PROD_READ_OR_BACKUP_URL" \
  --file="$BACKUP_DIR/hmt_prod_schema_${BACKUP_TS}.sql"

# 3. Generate SHA-256 checksum & verify archive integrity
sha256sum "$BACKUP_DIR/hmt_prod_${BACKUP_TS}.dump" > "$BACKUP_DIR/hmt_prod_${BACKUP_TS}.sha256"
pg_restore --list "$BACKUP_DIR/hmt_prod_${BACKUP_TS}.dump" | head -n 40
```

### 1.2 Record Production Pre-Migration Baseline Row Counts (Read-Only)
```sql
SELECT table_name,
       (xpath('/row/cnt/text()', query_to_xml(format('SELECT count(*) AS cnt FROM %I.%I', table_schema, table_name), false, true, '')))[1]::text::int AS exact_row_count
FROM information_schema.tables
WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
ORDER BY table_name;
```

### 1.3 Restore Into a Separate Test Database & Verify 100% Parity
```bash
# Run on a SEPARATE verification/staging PostgreSQL instance — NEVER production!
createdb -h "$VERIFY_HOST" -U "$VERIFY_USER" "hmt_restore_verify_${BACKUP_TS}"

pg_restore \
  --verbose \
  --no-owner \
  --no-acl \
  --exit-on-error \
  --dbname="postgresql://${VERIFY_USER}@${VERIFY_HOST}:5432/hmt_restore_verify_${BACKUP_TS}?sslmode=require" \
  "$BACKUP_DIR/hmt_prod_${BACKUP_TS}.dump"
```
**Verification Criteria:**
1. `pg_restore` exits with code `0` and zero errors.
2. Exact row-count query on `hmt_restore_verify_${BACKUP_TS}` matches production row counts table-for-table (100% match across `users`, `properties`, `bookings`, `payments`, `property_unlocks`, etc.).
3. Copy encrypted dump + `.sha256` to off-site object storage (S3/R2 bucket with versioning + retention lock).

---

## 2. Safe Transition From `prisma db push` to Versioned `prisma migrate deploy`

Because `/backend/prisma/migrations/` does not exist yet and production already contains live tester tables, we MUST **baseline** without altering or dropping any existing table:

### Step A — Generate Baseline SQL Against the Restored Copy (NOT Production)
```bash
cd backend
mkdir -p prisma/migrations/20261205000000_baseline_init

# Diff empty state against the actual schema currently in production (using restored verify DB)
npx prisma migrate diff \
  --from-empty \
  --to-url "$VERIFY_DB_DIRECT_URL" \
  --script > prisma/migrations/20261205000000_baseline_init/migration.sql
```
Inspect `migration.sql` carefully to confirm it matches existing production tables and contains zero `DROP` statements.

### Step B — Test Baseline Resolution on Staging / Restored Verify DB First
```bash
# Mark the baseline as already applied without re-running CREATE TABLE
DIRECT_URL="$VERIFY_DB_DIRECT_URL" DATABASE_URL="$VERIFY_DB_DIRECT_URL" \
  npx prisma migrate resolve --applied "20261205000000_baseline_init"

# Verify zero schema drift
DIRECT_URL="$VERIFY_DB_DIRECT_URL" DATABASE_URL="$VERIFY_DB_DIRECT_URL" \
  npx prisma migrate status
```
Expected output: `Database schema is up to date!`

### Step C — Remove Destructive Build Script in `/backend/package.json`
Once approved and baselined:
- Replace `"vercel-build": "prisma generate && prisma db push --accept-data-loss"`
- With `"vercel-build": "prisma generate"` (and run `prisma migrate deploy` strictly as a gated CI/CD release step using `hmt_migrator` credentials, never implicitly inside a web build).

---

## 3. Expand-and-Contract Reversible Migration Rules (Phases 2–5)

All upcoming schema changes (e.g., `otp_codes`, `device_push_tokens`, `price_inr BigInt`, `property_unlocks` FKs, pagination indexes) MUST follow 3 safe phases:

1. **Expand (Safe, Backward-Compatible):**
   - Add new tables (`otp_codes`, `device_push_tokens`, `reviews`).
   - Add new columns as **nullable** or with safe non-PII defaults (`price_inr BIGINT NULL`, `property_id UUID NULL` on `property_unlocks`).
   - Add indexes using `CREATE INDEX CONCURRENTLY` (outside transactions) so live queries are never locked.
2. **Dual-Write & Backfill (Zero Downtime):**
   - Deploy API code that writes both old and new columns.
   - Run throttled batch backfill scripts (`UPDATE ... WHERE id IN (SELECT id ... LIMIT 1000)`) and verify 0 null residuals.
3. **Contract (Only After Full Rollout + 14-Day Bake):**
   - Enforce `NOT NULL` / `UNIQUE` constraints via `NOT VALID` → `VALIDATE CONSTRAINT` (avoids long table locks!).
   - Drop legacy columns only after all old APK versions are retired.

---

## 4. Rollback Runbook

### Scenario A — Application Regression After Expand Migration (Most Common)
- **Impact:** Zero data loss.
- **Action:**
  1. Roll back application deployment to previous Git SHA (Vercel Instant Rollback or previous Docker image).
  2. Leave additive DB columns/tables in place (previous app ignores them safely).
  3. Investigate root cause on staging before re-deploying.

### Scenario B — Failed Partial Migration During `prisma migrate deploy`
- **Action:**
  1. Do **not** run `prisma migrate reset`.
  2. Inspect `_prisma_migrations` (`SELECT migration_name, finished_at, logs FROM _prisma_migrations ORDER BY started_at DESC LIMIT 5;`).
  3. Apply the pre-written manual compensating SQL (e.g., `DROP INDEX CONCURRENTLY IF EXISTS ...` or `ALTER TABLE ... DROP COLUMN IF EXISTS ...` for newly added empty columns only).
  4. Mark rolled back via `npx prisma migrate resolve --rolled-back "<migration_name>"`.

### Scenario C — Catastrophic Data Corruption (Emergency PITR / Dump Restore)
- **Requires Explicit Owner Approval + Maintenance Banner:**
  1. Put API into read-only maintenance mode (`503 Maintenance`).
  2. Preserve current corrupted DB as `hmt_prod_forensic_<ts>` (never overwrite evidence).
  3. Restore verified pre-release backup (or PITR WAL target timestamp immediately prior to incident) into new database, verify row counts & checksums, swap connection target, and exit maintenance mode.
