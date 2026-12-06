/**
 * HMT Estate (Himmatnagar, Sabarkantha) — Centralized Environment & Secrets Module (Phase 1 Hardened)
 * Safely loads environment variables from backend/.env, root /.env, or hosting process.env.
 * - Zero deterministic/predictable secret fallbacks (uses random ephemeral bytes in non-prod only).
 * - Safe buffer-length checked constant-time HMAC comparison for Razorpay signatures.
 * - Strict staging vs. production environment detection.
 */
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

function loadLocalEnvFiles() {
  try {
    // eslint-disable-next-line global-require
    const dotenv = require('dotenv');
    dotenv.config({ path: path.resolve(__dirname, '../../.env') });
    dotenv.config({ path: path.resolve(__dirname, '../../../.env') });
  } catch (_) {
    const candidatePaths = [
      path.resolve(__dirname, '../../.env'),
      path.resolve(__dirname, '../../../.env')
    ];
    for (const filePath of candidatePaths) {
      if (fs.existsSync(filePath)) {
        const content = fs.readFileSync(filePath, 'utf8');
        content.split(/\r?\n/).forEach((line) => {
          const trimmed = line.trim();
          if (!trimmed || trimmed.startsWith('#')) return;
          const eqIdx = trimmed.indexOf('=');
          if (eqIdx > 0) {
            const key = trimmed.slice(0, eqIdx).trim();
            const val = trimmed.slice(eqIdx + 1).trim().replace(/^['"]|['"]$/g, '');
            if (!process.env[key]) {
              process.env[key] = val;
            }
          }
        });
      }
    }
  }
}

loadLocalEnvFiles();

/**
 * Masks credentials in a PostgreSQL connection string so logs/health checks
 * never leak usernames or passwords.
 */
function maskDatabaseUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return 'NOT_CONFIGURED';
  try {
    const parsed = new URL(rawUrl);
    return `${parsed.protocol}//***:***@${parsed.host}${parsed.pathname}`;
  } catch (_) {
    return 'postgresql://***:***@configured-host:5432/database';
  }
}

function isPlaceholderSecret(val) {
  if (!val || typeof val !== 'string') return true;
  const trimmed = val.trim();
  if (trimmed.length < 16) return true;
  return (
    trimmed.includes('replace_with') ||
    trimmed.includes('YOUR_') ||
    trimmed.includes('change_me')
  );
}

const rawDatabaseUrl = process.env.DATABASE_URL || '';
const rawDirectUrl = process.env.DIRECT_URL || rawDatabaseUrl;

if (rawDatabaseUrl && !process.env.DIRECT_URL) {
  process.env.DIRECT_URL = rawDatabaseUrl;
}

const isDatabaseConfigured =
  (rawDatabaseUrl.startsWith('postgres://') || rawDatabaseUrl.startsWith('postgresql://')) &&
  !rawDatabaseUrl.includes('YOUR_PRISMA_USER') &&
  !rawDatabaseUrl.includes('YOUR_DB_USER');

const isDatabasePooled =
  rawDatabaseUrl.includes('pgbouncer=true') ||
  rawDatabaseUrl.includes(':6432/') ||
  rawDatabaseUrl.includes(':6543/') ||
  rawDatabaseUrl.includes('-pooler.');

const nodeEnv = (process.env.NODE_ENV || 'development').toLowerCase();
const appEnv = (process.env.APP_ENV || (nodeEnv === 'production' ? 'production' : 'staging')).toLowerCase();
const isProduction = nodeEnv === 'production' && appEnv === 'production';

const hasJwtAccessSecret = !isPlaceholderSecret(process.env.JWT_ACCESS_SECRET);
const hasJwtRefreshSecret = !isPlaceholderSecret(process.env.JWT_REFRESH_SECRET);
const hasPhoneAesKey = !isPlaceholderSecret(process.env.PHONE_AES256_KEY);

// Ephemeral in-memory random secrets for local/staging dev ONLY — never predictable static strings!
const ephemeralJwtAccess = crypto.randomBytes(32).toString('hex');
const ephemeralJwtRefresh = crypto.randomBytes(32).toString('hex');
const ephemeralPhoneAes = crypto.randomBytes(32).toString('hex');

const corsOriginsRaw =
  process.env.CORS_ALLOWED_ORIGINS || 'https://backend-kappa-eosin-51.vercel.app';
const corsAllowedList = corsOriginsRaw
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean);

const env = Object.freeze({
  server: {
    nodeEnv,
    appEnv,
    isProduction,
    port: Number(process.env.PORT || 4000),
    backendBaseUrl:
      process.env.BACKEND_BASE_URL || 'https://backend-kappa-eosin-51.vercel.app/api/',
    activeCity: process.env.ACTIVE_LAUNCH_CITY || 'Himmatnagar',
    activeDistrict: process.env.ACTIVE_DISTRICT || 'Sabarkantha',
    activeState: process.env.ACTIVE_STATE || 'Gujarat',
    activePinCodes: (process.env.ACTIVE_PIN_CODES || '383001,383002')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean),
    corsAllowedOrigins: corsOriginsRaw,
    corsAllowedList,
    allowTestBypass:
      !isProduction && String(process.env.ALLOW_TEST_BYPASS || 'false').toLowerCase() === 'true'
  },
  database: {
    url: rawDatabaseUrl,
    directUrl: rawDirectUrl,
    isConfigured: isDatabaseConfigured,
    isPooled: isDatabasePooled,
    maskedEndpoint: maskDatabaseUrl(rawDatabaseUrl)
  },
  razorpay: {
    keyId: process.env.RAZORPAY_KEY_ID || '',
    keySecret: process.env.RAZORPAY_KEY_SECRET || '',
    webhookSecret: process.env.RAZORPAY_WEBHOOK_SECRET || '',
    isConfigured:
      Boolean(process.env.RAZORPAY_KEY_ID) &&
      !isPlaceholderSecret(process.env.RAZORPAY_KEY_SECRET)
  },
  security: {
    jwtAccessSecret: hasJwtAccessSecret ? process.env.JWT_ACCESS_SECRET : ephemeralJwtAccess,
    jwtRefreshSecret: hasJwtRefreshSecret ? process.env.JWT_REFRESH_SECRET : ephemeralJwtRefresh,
    hasConfiguredJwtSecrets: hasJwtAccessSecret && hasJwtRefreshSecret,
    jwtAccessExpiresIn: process.env.JWT_ACCESS_EXPIRES_IN || '15m',
    jwtRefreshExpiresIn: process.env.JWT_REFRESH_EXPIRES_IN || '30d',
    phoneAes256Key: hasPhoneAesKey ? process.env.PHONE_AES256_KEY : ephemeralPhoneAes,
    hasConfiguredPhoneAesKey: hasPhoneAesKey,
    adminBootstrapSecret: process.env.ADMIN_BOOTSTRAP_SECRET || '',
    legacySyncAdminKey: process.env.LEGACY_SYNC_ADMIN_KEY || ''
  },
  storage: {
    s3Endpoint: process.env.S3_ENDPOINT || 'https://s3.ap-south-1.amazonaws.com',
    s3Region: process.env.S3_REGION || 'ap-south-1',
    s3BucketName: process.env.S3_BUCKET_NAME || 'vastum-himmatnagar-property-media',
    s3PublicCdnUrl: process.env.S3_PUBLIC_CDN_URL || '',
    s3AccessKeyId: process.env.S3_ACCESS_KEY_ID || '',
    s3SecretAccessKey: process.env.S3_SECRET_ACCESS_KEY || '',
    redisUrl: process.env.REDIS_URL || ''
  }
});

/**
 * Safe constant-time string comparison (never throws RangeError on mismatched lengths).
 */
function safeTimingEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || !a || !b) {
    return false;
  }
  const bufA = Buffer.from(a, 'utf8');
  const bufB = Buffer.from(b, 'utf8');
  if (bufA.length !== bufB.length) {
    return false;
  }
  return crypto.timingSafeEqual(bufA, bufB);
}

/**
 * Verifies Razorpay order/payment HMAC-SHA256 signature using RAZORPAY_KEY_SECRET from env.
 * Guards buffer byte lengths before timingSafeEqual to prevent RangeError crashes.
 */
function verifyRazorpayPaymentSignature(orderId, paymentId, providedSignature, secretOverride) {
  const secret = secretOverride !== undefined ? secretOverride : env.razorpay.keySecret;
  if (!secret || !orderId || !paymentId || typeof providedSignature !== 'string' || !providedSignature) {
    return false;
  }
  const expected = crypto
    .createHmac('sha256', secret)
    .update(`${orderId}|${paymentId}`)
    .digest('hex');
  return safeTimingEqual(expected, providedSignature);
}

/**
 * Validates that mandatory cryptographic secrets are explicitly configured before
 * serving authenticated traffic in production.
 */
function assertProductionSecrets() {
  if (!env.server.isProduction) return true;
  const missing = [];
  if (!env.database.isConfigured) missing.push('DATABASE_URL');
  if (!env.security.hasConfiguredJwtSecrets) missing.push('JWT_ACCESS_SECRET / JWT_REFRESH_SECRET');
  if (!env.security.hasConfiguredPhoneAesKey) missing.push('PHONE_AES256_KEY');
  if (missing.length > 0) {
    throw new Error(`Missing required production environment variables: ${missing.join(', ')}`);
  }
  return true;
}

module.exports = {
  env,
  maskDatabaseUrl,
  safeTimingEqual,
  verifyRazorpayPaymentSignature,
  assertProductionSecrets
};
