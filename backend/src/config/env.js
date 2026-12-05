/**
 * Vastum Estate (Himmatnagar, Sabarkantha) — Centralized Environment & Secrets Module
 * Safely loads environment variables from backend/.env, root /.env, or Vercel Serverless
 * process.env. Never logs or exposes raw database passwords, JWT keys, or Razorpay secrets.
 */
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

// 1. Load dotenv if available, plus built-in fallback loader for backend/.env and root /.env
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
    return `${parsed.protocol}//***:***@${parsed.host}${parsed.pathname}${parsed.search}`;
  } catch (_) {
    return 'postgres://***:***@db.prisma.io:5432/postgres?sslmode=require';
  }
}

const rawDatabaseUrl = process.env.DATABASE_URL || '';
const rawDirectUrl = process.env.DIRECT_URL || rawDatabaseUrl;

// Ensure DIRECT_URL is populated for Prisma if only DATABASE_URL was set in .env / Vercel
if (rawDatabaseUrl && !process.env.DIRECT_URL) {
  process.env.DIRECT_URL = rawDatabaseUrl;
}

const isDatabaseConfigured =
  (rawDatabaseUrl.startsWith('postgres://') || rawDatabaseUrl.startsWith('postgresql://')) &&
  !rawDatabaseUrl.includes('YOUR_PRISMA_USER');

const env = Object.freeze({
  server: {
    nodeEnv: process.env.NODE_ENV || 'production',
    port: Number(process.env.PORT || 4000),
    backendBaseUrl: process.env.BACKEND_BASE_URL || 'https://backend-kappa-eosin-51.vercel.app/api/',
    activeCity: process.env.ACTIVE_LAUNCH_CITY || 'Himmatnagar',
    activeDistrict: process.env.ACTIVE_DISTRICT || 'Sabarkantha',
    activeState: process.env.ACTIVE_STATE || 'Gujarat',
    activePinCodes: (process.env.ACTIVE_PIN_CODES || '383001,383002').split(',').map((s) => s.trim()),
    corsAllowedOrigins: process.env.CORS_ALLOWED_ORIGINS || '*'
  },
  database: {
    url: rawDatabaseUrl,
    directUrl: rawDirectUrl,
    isConfigured: isDatabaseConfigured,
    maskedEndpoint: maskDatabaseUrl(rawDatabaseUrl)
  },
  razorpay: {
    keyId: process.env.RAZORPAY_KEY_ID || '',
    keySecret: process.env.RAZORPAY_KEY_SECRET || '',
    webhookSecret: process.env.RAZORPAY_WEBHOOK_SECRET || '',
    isConfigured:
      Boolean(process.env.RAZORPAY_KEY_ID) &&
      Boolean(process.env.RAZORPAY_KEY_SECRET) &&
      !String(process.env.RAZORPAY_KEY_SECRET).includes('YOUR_RAZORPAY')
  },
  security: {
    jwtAccessSecret:
      process.env.JWT_ACCESS_SECRET || crypto.createHash('sha256').update('vastum_default_jwt_access').digest('hex'),
    jwtRefreshSecret:
      process.env.JWT_REFRESH_SECRET || crypto.createHash('sha256').update('vastum_default_jwt_refresh').digest('hex'),
    jwtAccessExpiresIn: process.env.JWT_ACCESS_EXPIRES_IN || '15m',
    jwtRefreshExpiresIn: process.env.JWT_REFRESH_EXPIRES_IN || '30d',
    phoneAes256Key:
      process.env.PHONE_AES256_KEY || crypto.createHash('sha256').update('vastum_phone_aes_key').digest('hex'),
    adminBootstrapSecret: process.env.ADMIN_BOOTSTRAP_SECRET || ''
  },
  storage: {
    s3Endpoint: process.env.S3_ENDPOINT || 'https://s3.ap-south-1.amazonaws.com',
    s3Region: process.env.S3_REGION || 'ap-south-1',
    s3BucketName: process.env.S3_BUCKET_NAME || 'vastum-himmatnagar-property-media',
    s3AccessKeyId: process.env.S3_ACCESS_KEY_ID || '',
    s3SecretAccessKey: process.env.S3_SECRET_ACCESS_KEY || '',
    redisUrl: process.env.REDIS_URL || ''
  }
});

/**
 * Verifies Razorpay order/payment HMAC-SHA256 signature using RAZORPAY_KEY_SECRET from .env
 */
function verifyRazorpayPaymentSignature(orderId, paymentId, providedSignature) {
  if (!env.razorpay.keySecret || !orderId || !paymentId || !providedSignature) {
    return false;
  }
  const expected = crypto
    .createHmac('sha256', env.razorpay.keySecret)
    .update(`${orderId}|${paymentId}`)
    .digest('hex');
  return crypto.timingSafeEqual(Buffer.from(expected), Buffer.from(providedSignature));
}

module.exports = {
  env,
  maskDatabaseUrl,
  verifyRazorpayPaymentSignature
};
