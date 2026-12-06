/**
 * HMT Estate — Phase 4 Server-Side Razorpay Service, Pricing & Webhook Signature Verifier
 * - Pricing is resolved strictly server-side from PostgreSQL admin_settings (never trusted from client body).
 * - Creates real Razorpay Orders via official SDK when credentials are configured, or via injected gateway in staging/tests.
 * - Verifies Razorpay order/payment HMAC-SHA256 signatures and raw-body Webhook HMAC-SHA256 signatures using constant-time comparison.
 */
const crypto = require('crypto');
const Razorpay = require('razorpay');
const { env, safeTimingEqual, verifyRazorpayPaymentSignature } = require('../config/env');

const DEFAULT_FEE_SETTINGS = Object.freeze({
  OWNER_LISTING_FEE_INR: 1500,
  OWNER_FEATURED_FEE_INR: 2999,
  BUYER_CONTACT_UNLOCK_FEE_INR: 89,
  GST_PERCENT: 18,
  PLATFORM_GSTIN: '24AABCV4910Q1Z4'
});

const PLAN_Catalog = Object.freeze({
  OWNER_STANDARD_LISTING: {
    code: 'OWNER_STANDARD_LISTING',
    label: 'Owner Standard Property Listing (90 Days)',
    settingKey: 'OWNER_LISTING_FEE_INR',
    defaultAmountInr: DEFAULT_FEE_SETTINGS.OWNER_LISTING_FEE_INR,
    validityDays: 90,
    isFeatured: false,
    allowedRoles: ['OWNER', 'ADMIN']
  },
  OWNER_FEATURED_LISTING: {
    code: 'OWNER_FEATURED_LISTING',
    label: 'Owner Featured Spotlight Listing (90 Days)',
    settingKey: 'OWNER_FEATURED_FEE_INR',
    defaultAmountInr: DEFAULT_FEE_SETTINGS.OWNER_FEATURED_FEE_INR,
    validityDays: 90,
    isFeatured: true,
    allowedRoles: ['OWNER', 'ADMIN']
  },
  BUYER_CONTACT_UNLOCK: {
    code: 'BUYER_CONTACT_UNLOCK',
    label: 'Verified Owner Contact & Exact Address Unlock',
    settingKey: 'BUYER_CONTACT_UNLOCK_FEE_INR',
    defaultAmountInr: DEFAULT_FEE_SETTINGS.BUYER_CONTACT_UNLOCK_FEE_INR,
    validityDays: 365,
    isFeatured: false,
    allowedRoles: ['USER', 'OWNER', 'ADMIN']
  }
});

/**
 * Verifies Razorpay Webhook signature (`X-Razorpay-Signature`) against the exact raw request body.
 */
function verifyRazorpayWebhookSignature(rawBodyBufferOrString, providedSignature, webhookSecretOverride) {
  const secret =
    webhookSecretOverride !== undefined ? webhookSecretOverride : env.razorpay.webhookSecret;
  if (!secret || !rawBodyBufferOrString || typeof providedSignature !== 'string' || !providedSignature) {
    return false;
  }
  const expected = crypto
    .createHmac('sha256', secret)
    .update(rawBodyBufferOrString)
    .digest('hex');
  return safeTimingEqual(expected, providedSignature);
}

/**
 * Resolves live pricing and GST configuration from PostgreSQL `admin_settings` with safe fallbacks.
 */
async function resolveServerPlanPricing(prisma, planType) {
  const plan = PLAN_Catalog[planType];
  if (!plan) {
    throw new Error(`Unsupported payment planType: ${planType}`);
  }

  let baseAmountInr = plan.defaultAmountInr;
  let gstPercent = DEFAULT_FEE_SETTINGS.GST_PERCENT;
  let gstinNumber = DEFAULT_FEE_SETTINGS.PLATFORM_GSTIN;

  try {
    const rows = await prisma.adminSetting.findMany({
      where: {
        key: { in: [plan.settingKey, 'GST_PERCENT', 'PLATFORM_GSTIN'] }
      }
    });
    const map = new Map(rows.map((r) => [r.key, r.value]));
    if (map.has(plan.settingKey)) {
      const parsed = Number(map.get(plan.settingKey));
      if (Number.isFinite(parsed) && parsed > 0) baseAmountInr = Math.round(parsed);
    }
    if (map.has('GST_PERCENT')) {
      const parsedGst = Number(map.get('GST_PERCENT'));
      if (Number.isFinite(parsedGst) && parsedGst >= 0 && parsedGst <= 28) {
        gstPercent = Math.round(parsedGst);
      }
    }
    if (map.has('PLATFORM_GSTIN') && map.get('PLATFORM_GSTIN')) {
      gstinNumber = String(map.get('PLATFORM_GSTIN')).trim();
    }
  } catch (_) {
    // Use default fee catalog if admin_settings table has no custom overrides
  }

  // Buyer unlock fee ₹89 is inclusive/flat in HMT Estate; Owner listing plans include 18% GST breakdown
  let amountInr = baseAmountInr;
  let gstInr = 0;
  let totalAmountInr = baseAmountInr;

  if (planType !== 'BUYER_CONTACT_UNLOCK' && gstPercent > 0) {
    gstInr = Math.round((baseAmountInr * gstPercent) / 100);
    totalAmountInr = baseAmountInr + gstInr;
  }

  return {
    planCode: plan.code,
    planLabel: plan.label,
    validityDays: plan.validityDays,
    isFeatured: plan.isFeatured,
    amountInr,
    gstInr,
    totalAmountInr,
    totalAmountPaise: totalAmountInr * 100,
    gstinNumber
  };
}

function generateInvoiceNumber(paymentId) {
  const now = new Date();
  const yyyymm = `${now.getUTCFullYear()}${String(now.getUTCMonth() + 1).padStart(2, '0')}`;
  const suffix = String(paymentId || crypto.randomUUID())
    .replace(/[^a-zA-Z0-9]/g, '')
    .slice(0, 8)
    .toUpperCase();
  return `HMT-INV-${yyyymm}-${suffix}`;
}

function createRazorpayService({ gatewayOverride } = {}) {
  let sdkInstance = null;

  function getSdk() {
    if (gatewayOverride) return gatewayOverride;
    if (!sdkInstance) {
      if (!env.razorpay.isConfigured) {
        // Non-production staging fallback order generator when live Razorpay keys are not set in local container
        if (!env.server.isProduction) {
          return {
            orders: {
              create: async ({ amount, currency, receipt, notes }) => ({
                id: `order_stg_${crypto.randomBytes(8).toString('hex')}`,
                amount,
                currency,
                receipt,
                notes,
                status: 'created'
              })
            },
            payments: {
              refund: async (paymentId, { amount, notes }) => ({
                id: `rfnd_stg_${crypto.randomBytes(8).toString('hex')}`,
                payment_id: paymentId,
                amount,
                notes,
                status: 'processed'
              })
            }
          };
        }
        throw new Error('Razorpay credentials are not configured in production.');
      }
      sdkInstance = new Razorpay({
        key_id: env.razorpay.keyId,
        key_secret: env.razorpay.keySecret
      });
    }
    return sdkInstance;
  }

  async function createOrder({ totalAmountPaise, receipt, notes }) {
    const sdk = getSdk();
    return sdk.orders.create({
      amount: totalAmountPaise,
      currency: 'INR',
      receipt,
      notes
    });
  }

  async function issueRefund({ razorpayPaymentId, refundAmountPaise, notes }) {
    const sdk = getSdk();
    return sdk.payments.refund(razorpayPaymentId, {
      amount: refundAmountPaise,
      notes
    });
  }

  return {
    createOrder,
    issueRefund,
    verifyPaymentSignature: verifyRazorpayPaymentSignature,
    verifyWebhookSignature: verifyRazorpayWebhookSignature
  };
}

module.exports = {
  PLAN_Catalog,
  DEFAULT_FEE_SETTINGS,
  verifyRazorpayWebhookSignature,
  resolveServerPlanPricing,
  generateInvoiceNumber,
  createRazorpayService
};
