const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const {
  env,
  maskDatabaseUrl,
  safeTimingEqual,
  verifyRazorpayPaymentSignature
} = require('../src/config/env');
const { redactObject } = require('../src/lib/logger');

const BACKEND_ROOT = path.resolve(__dirname, '..');
const REPO_ROOT = path.resolve(__dirname, '../..');

test('package.json removes destructive prisma db push --accept-data-loss and pins Node 20.x', () => {
  const pkg = JSON.parse(fs.readFileSync(path.join(BACKEND_ROOT, 'package.json'), 'utf8'));
  const allScripts = Object.values(pkg.scripts || {}).join(' ');
  assert.equal(allScripts.includes('--accept-data-loss'), false);
  assert.equal(allScripts.includes('db push'), false);
  assert.equal(pkg.scripts['vercel-build'], 'prisma generate');
  assert.equal(pkg.engines?.node, '20.x');
});

test('versioned baseline Prisma migration exists with all 17 tables and zero DROP statements', () => {
  const lockPath = path.join(BACKEND_ROOT, 'prisma/migrations/migration_lock.toml');
  const sqlPath = path.join(
    BACKEND_ROOT,
    'prisma/migrations/20261206000000_baseline_init/migration.sql'
  );
  assert.equal(fs.existsSync(lockPath), true);
  assert.equal(fs.existsSync(sqlPath), true);

  const lockText = fs.readFileSync(lockPath, 'utf8');
  assert.match(lockText, /provider\s*=\s*"postgresql"/);

  const sql = fs.readFileSync(sqlPath, 'utf8');
  assert.equal(/\bDROP\s+TABLE\b/i.test(sql), false);
  const expectedTables = [
    'users',
    'roles',
    'user_roles',
    'properties',
    'property_images',
    'amenities',
    'property_amenities',
    'booking_slots',
    'bookings',
    'listing_plans',
    'listing_subscriptions',
    'payments',
    'invoices',
    'favorites',
    'notifications',
    'refresh_tokens',
    'audit_logs',
    'admin_settings',
    'property_unlocks'
  ];
  for (const table of expectedTables) {
    assert.match(sql, new RegExp(`CREATE TABLE "${table}"`), `Missing table ${table} in baseline SQL`);
  }
});

test('verifyRazorpayPaymentSignature validates HMAC-SHA256 safely without RangeError on wrong length', () => {
  const secret = 'rzp_test_secret_unit_check_12345';
  const orderId = 'order_HMT_001';
  const paymentId = 'pay_HMT_001';
  const validSig = crypto.createHmac('sha256', secret).update(`${orderId}|${paymentId}`).digest('hex');

  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, validSig, secret), true);
  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, 'short_sig', secret), false);
  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, `${validSig}extra`, secret), false);
  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, '', secret), false);
  assert.equal(safeTimingEqual('abc', 'abcdef'), false);
  assert.equal(safeTimingEqual('abc', 'abc'), true);
});

test('env.js eliminates predictable static fallback secrets and masks DB URLs', () => {
  const staticAccess = crypto.createHash('sha256').update('vastum_default_jwt_access').digest('hex');
  const staticRefresh = crypto.createHash('sha256').update('vastum_default_jwt_refresh').digest('hex');
  const staticPhone = crypto.createHash('sha256').update('vastum_phone_aes_key').digest('hex');

  assert.notEqual(env.security.jwtAccessSecret, staticAccess);
  assert.notEqual(env.security.jwtRefreshSecret, staticRefresh);
  assert.notEqual(env.security.phoneAes256Key, staticPhone);

  const masked = maskDatabaseUrl('postgresql://hmt_user:SuperSecretPass99@db.example.internal:6432/hmt_prod?sslmode=require');
  assert.equal(masked.includes('SuperSecretPass99'), false);
  assert.equal(masked.includes('hmt_user'), false);
  assert.match(masked, /^postgresql:\/\/\*\*\*:\*\*\*@db\.example\.internal:6432\/hmt_prod$/);
});

test('logger redacts PII, tokens, signatures, and embedded PostgreSQL credentials', () => {
  const sample = {
    requestId: 'req-123',
    email: 'buyer@example.com',
    ownerPhone: '+919825012345',
    password: 'MySecretPassword',
    nested: {
      authorization: 'Bearer eyJhbGciOiJIUzI1NiJ9.secret',
      errMsg: 'Failed connecting to postgresql://admin:TopSecret123@10.0.0.5:5432/hmt_prod'
    }
  };
  const clean = redactObject(sample);
  assert.equal(clean.requestId, 'req-123');
  assert.equal(clean.email, '[REDACTED]');
  assert.equal(clean.ownerPhone, '[REDACTED]');
  assert.equal(clean.password, '[REDACTED]');
  assert.equal(clean.nested.authorization, '[REDACTED]');
  assert.equal(clean.nested.errMsg.includes('TopSecret123'), false);
  assert.match(clean.nested.errMsg, /postgresql:\/\/\*\*\*:\*\*\*@10\.0\.0\.5:5432\/hmt_prod/);
});

test('docker-compose binds Postgres/PgBouncer/Redis strictly to 127.0.0.1 with no default passwords', () => {
  const compose = fs.readFileSync(path.join(BACKEND_ROOT, 'docker-compose.yml'), 'utf8');
  assert.equal(compose.includes('change_me_in_env'), false);
  assert.match(compose, /127\.0\.0\.1:5432:5432/);
  assert.match(compose, /127\.0\.0\.1:6432:5432/);
  assert.match(compose, /127\.0\.0\.1:6379:6379/);
  assert.match(compose, /POOL_MODE:\s*transaction/);
});

test('Vercel configs pin Mumbai region (bom1) and route assetlinks.json', () => {
  const rootVercel = JSON.parse(fs.readFileSync(path.join(REPO_ROOT, 'vercel.json'), 'utf8'));
  const backendVercel = JSON.parse(fs.readFileSync(path.join(BACKEND_ROOT, 'vercel.json'), 'utf8'));
  assert.deepEqual(rootVercel.regions, ['bom1']);
  assert.deepEqual(backendVercel.regions, ['bom1']);
  assert.equal(
    backendVercel.routes.some((r) => r.src.includes('assetlinks')),
    true
  );
});
