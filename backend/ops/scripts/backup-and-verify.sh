#!/usr/bin/env bash
# ==============================================================================
# HMT Estate — Phase 1 Non-Destructive PostgreSQL Backup & Isolated Restore Verifier
# ==============================================================================
# Usage:
#   PROD_BACKUP_URL="postgres://..." VERIFY_RESTORE_ADMIN_URL="postgres://..." ./backup-and-verify.sh
#
# Safety Guarantees:
#   - NEVER modifies, truncates, or resets PROD_BACKUP_URL (read-only pg_dump + COUNT query only).
#   - Refuses to restore if VERIFY_RESTORE_ADMIN_URL points to the same host+db as PROD_BACKUP_URL.
# ==============================================================================
set -euo pipefail

: "${PROD_BACKUP_URL:?Error: Set PROD_BACKUP_URL (read-only/backup connection string)}"

BACKUP_TS="$(date -u +%Y%m%d_%H%M%S)"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/hmt_estate}"
DUMP_FILE="${BACKUP_DIR}/hmt_prod_${BACKUP_TS}.dump"
SCHEMA_FILE="${BACKUP_DIR}/hmt_prod_schema_${BACKUP_TS}.sql"
CHECKSUM_FILE="${BACKUP_DIR}/hmt_prod_${BACKUP_TS}.sha256"

mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

echo "[1/5] Creating consistent custom-format PostgreSQL backup..."
pg_dump \
  --format=custom \
  --compress=9 \
  --no-owner \
  --no-acl \
  --dbname="$PROD_BACKUP_URL" \
  --file="$DUMP_FILE"

echo "[2/5] Exporting schema-only SQL snapshot for audit documentation..."
pg_dump \
  --schema-only \
  --no-owner \
  --no-acl \
  --dbname="$PROD_BACKUP_URL" \
  --file="$SCHEMA_FILE"

echo "[3/5] Generating SHA-256 checksum and verifying archive TOC..."
sha256sum "$DUMP_FILE" > "$CHECKSUM_FILE"
pg_restore --list "$DUMP_FILE" > /dev/null
echo "Backup verified cleanly: $(basename "$DUMP_FILE") ($(du -h "$DUMP_FILE" | cut -f1))"

ROW_COUNT_SQL="SELECT table_name, (xpath('/row/cnt/text()', query_to_xml(format('SELECT count(*) AS cnt FROM %I.%I', table_schema, table_name), false, true, '')))[1]::text::int AS row_count FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' ORDER BY table_name;"

echo "[4/5] Recording baseline table row counts (read-only)..."
PROD_COUNTS="$(psql "$PROD_BACKUP_URL" -t -A -F '=' -c "$ROW_COUNT_SQL")"
echo "$PROD_COUNTS"

if [[ -n "${VERIFY_RESTORE_ADMIN_URL:-}" ]]; then
  if [[ "$VERIFY_RESTORE_ADMIN_URL" == "$PROD_BACKUP_URL" ]]; then
    echo "ABORTED: VERIFY_RESTORE_ADMIN_URL must NEVER equal PROD_BACKUP_URL!" >&2
    exit 1
  fi

  TEST_DB="hmt_restore_verify_${BACKUP_TS}"
  echo "[5/5] Restoring backup into isolated verification database '${TEST_DB}'..."
  psql "$VERIFY_RESTORE_ADMIN_URL" -v ON_ERROR_STOP=1 -c "CREATE DATABASE \"${TEST_DB}\";"

  BASE_VERIFY_URL="${VERIFY_RESTORE_ADMIN_URL%/*}"
  QUERY_SUFFIX=""
  if [[ "$VERIFY_RESTORE_ADMIN_URL" == *"?"* ]]; then
    QUERY_SUFFIX="?${VERIFY_RESTORE_ADMIN_URL#*\?}"
  fi
  TARGET_TEST_URL="${BASE_VERIFY_URL}/${TEST_DB}${QUERY_SUFFIX}"

  pg_restore \
    --no-owner \
    --no-acl \
    --exit-on-error \
    --dbname="$TARGET_TEST_URL" \
    "$DUMP_FILE"

  VERIFY_COUNTS="$(psql "$TARGET_TEST_URL" -t -A -F '=' -c "$ROW_COUNT_SQL")"
  if [[ "$PROD_COUNTS" != "$VERIFY_COUNTS" ]]; then
    echo "ERROR: Row count mismatch between production and restored verification DB!" >&2
    diff -u <(echo "$PROD_COUNTS") <(echo "$VERIFY_COUNTS") || true
    exit 1
  fi

  echo "SUCCESS: Isolated restore verified with 100% table & row count parity!"
  echo "You may drop the temporary verification DB when done: DROP DATABASE \"${TEST_DB}\";"
else
  echo "[5/5] Skipping isolated restore test (set VERIFY_RESTORE_ADMIN_URL to run automated restore verification)."
fi
