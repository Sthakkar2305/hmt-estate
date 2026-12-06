-- HMT Estate — Phase 3 Additive Marketplace Integrity Migration
-- Strictly non-destructive: adds nullable exact-rupee BigInt columns, relational unlock keys, and search/pagination indexes.

-- 1. Add exact integer rupee columns to properties (dual-written alongside price_in_lakhs during transition)
ALTER TABLE "properties"
  ADD COLUMN IF NOT EXISTS "price_inr" BIGINT,
  ADD COLUMN IF NOT EXISTS "security_deposit_inr" BIGINT;

-- Backfill existing rows safely where price_inr is null
UPDATE "properties"
SET "price_inr" = ROUND("price_in_lakhs" * 100000)::BIGINT,
    "security_deposit_inr" = ROUND("security_deposit_lakhs" * 100000)::BIGINT
WHERE "price_inr" IS NULL;

-- 2. Add relational identifiers to property_unlocks for cross-device persistence & deduplication
ALTER TABLE "property_unlocks"
  ADD COLUMN IF NOT EXISTS "property_id" TEXT,
  ADD COLUMN IF NOT EXISTS "buyer_id" TEXT,
  ADD COLUMN IF NOT EXISTS "payment_id" TEXT;

-- 3. Add composite indexes for cursor pagination, owner dashboard, buyer bookings, and unlock lookups
CREATE INDEX IF NOT EXISTS "properties_owner_id_deleted_at_idx"
  ON "properties"("owner_id", "deleted_at");

CREATE INDEX IF NOT EXISTS "properties_moderation_status_deleted_at_is_featured_created_at_idx"
  ON "properties"("moderation_status", "deleted_at", "is_featured", "created_at");

CREATE INDEX IF NOT EXISTS "bookings_customer_id_created_at_idx"
  ON "bookings"("customer_id", "created_at");

CREATE UNIQUE INDEX IF NOT EXISTS "property_unlocks_property_id_buyer_id_key"
  ON "property_unlocks"("property_id", "buyer_id");

CREATE INDEX IF NOT EXISTS "property_unlocks_buyer_id_created_at_idx"
  ON "property_unlocks"("buyer_id", "created_at");
