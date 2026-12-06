-- HMT Estate — Phase 4 Additive Payment, Refund, and Admin Audit Migration
-- Strictly non-destructive: adds nullable refund tracking columns on payments and composite indexes for admin queries.

-- 1. Add refund tracking columns to payments table
ALTER TABLE "payments"
  ADD COLUMN IF NOT EXISTS "refund_id" TEXT,
  ADD COLUMN IF NOT EXISTS "refund_amount_inr" INTEGER,
  ADD COLUMN IF NOT EXISTS "refund_reason" TEXT,
  ADD COLUMN IF NOT EXISTS "refunded_at" TIMESTAMP(3);

-- 2. Add unique index on refund_id and composite indexes for admin revenue & audit queries
CREATE UNIQUE INDEX IF NOT EXISTS "payments_refund_id_key"
  ON "payments"("refund_id");

CREATE INDEX IF NOT EXISTS "payments_status_created_at_idx"
  ON "payments"("status", "created_at");

CREATE INDEX IF NOT EXISTS "audit_logs_created_at_idx"
  ON "audit_logs"("created_at");

-- 3. Seed default platform fee settings into admin_settings if not already present
INSERT INTO "admin_settings" ("key", "value", "description", "updated_at")
VALUES
  ('OWNER_LISTING_FEE_INR', '1500', 'Standard owner property listing fee in INR', CURRENT_TIMESTAMP),
  ('OWNER_FEATURED_FEE_INR', '2999', 'Featured owner property listing fee in INR', CURRENT_TIMESTAMP),
  ('BUYER_CONTACT_UNLOCK_FEE_INR', '89', 'Buyer owner-contact unlock fee in INR', CURRENT_TIMESTAMP),
  ('GST_PERCENT', '18', 'Applicable GST percentage on platform fees', CURRENT_TIMESTAMP),
  ('PLATFORM_GSTIN', '24AABCV4910Q1Z4', 'HMT Estate Gujarat GSTIN for tax invoices', CURRENT_TIMESTAMP)
ON CONFLICT ("key") DO NOTHING;
