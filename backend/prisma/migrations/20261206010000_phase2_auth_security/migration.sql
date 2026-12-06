-- HMT Estate — Phase 2 Additive Auth & Security Migration
-- Strictly non-destructive (additive columns, new otp_codes table, index, and canonical RBAC roles).

-- 1. Add account security & lockout tracking columns to users
ALTER TABLE "users"
  ADD COLUMN IF NOT EXISTS "city_preference" TEXT NOT NULL DEFAULT 'Himmatnagar',
  ADD COLUMN IF NOT EXISTS "failed_login_attempts" INTEGER NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS "locked_until" TIMESTAMP(3),
  ADD COLUMN IF NOT EXISTS "last_login_at" TIMESTAMP(3);

-- 2. Create otp_codes table for email verification & password reset
CREATE TABLE IF NOT EXISTS "otp_codes" (
    "id" TEXT NOT NULL,
    "user_id" TEXT NOT NULL,
    "purpose" TEXT NOT NULL,
    "code_hash" TEXT NOT NULL,
    "attempts" INTEGER NOT NULL DEFAULT 0,
    "expires_at" TIMESTAMP(3) NOT NULL,
    "consumed_at" TIMESTAMP(3),
    "created_at" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "otp_codes_pkey" PRIMARY KEY ("id")
);

-- 3. Add indexes for OTP lookups and refresh-token family revocation
CREATE INDEX IF NOT EXISTS "otp_codes_user_id_purpose_consumed_at_idx"
  ON "otp_codes"("user_id", "purpose", "consumed_at");

CREATE INDEX IF NOT EXISTS "refresh_tokens_family_id_idx"
  ON "refresh_tokens"("family_id");

-- 4. Add FK constraint for otp_codes -> users (idempotent)
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'otp_codes_user_id_fkey'
  ) THEN
    ALTER TABLE "otp_codes"
      ADD CONSTRAINT "otp_codes_user_id_fkey"
      FOREIGN KEY ("user_id") REFERENCES "users"("id")
      ON DELETE CASCADE ON UPDATE CASCADE;
  END IF;
END
$$;

-- 5. Seed canonical RBAC roles idempotently
INSERT INTO "roles" ("name") VALUES ('USER'), ('OWNER'), ('ADMIN')
ON CONFLICT ("name") DO NOTHING;
