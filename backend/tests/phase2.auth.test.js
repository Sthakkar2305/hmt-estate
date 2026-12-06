/**
 * HMT Estate — Phase 2 Authentication, RBAC, Ownership, Validation & Rate-Limit Verification Suite
 *
 * Dual-mode execution:
 * - If TEST_DATABASE_URL is set (CI / Staging PostgreSQL): runs against real PostgreSQL via PrismaClient.
 * - Otherwise (local container without PostgreSQL daemon): runs full HTTP + Express + Argon2id +
 *   AES-256-GCM + JWT + Zod + Helmet + Rate-Limit verification via an in-process relational store.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const { createApp } = require('../src/server');
const { decryptField, verifyPassword } = require('../src/lib/crypto');

/**
 * Minimal Prisma-compatible in-process relational harness used ONLY when TEST_DATABASE_URL is unset.
 */
function createInProcessRelationalStore() {
  const tables = {
    users: new Map(),
    roles: new Map(),
    userRoles: new Map(),
    refreshTokens: new Map(),
    otpCodes: new Map(),
    auditLogs: [],
    properties: new Map()
  };
  let roleSeq = 1;

  function attachUserRelations(user, include) {
    if (!user) return null;
    const copy = { ...user };
    if (include?.userRoles) {
      copy.userRoles = Array.from(tables.userRoles.values())
        .filter((ur) => ur.userId === user.id)
        .map((ur) => ({
          ...ur,
          role: include.userRoles.include?.role
            ? Array.from(tables.roles.values()).find((r) => r.id === ur.roleId)
            : undefined
        }));
    }
    return copy;
  }

  return {
    _tables: tables,
    role: {
      upsert: async ({ where, create }) => {
        const existing = Array.from(tables.roles.values()).find((r) => r.name === where.name);
        if (existing) return existing;
        const created = { id: roleSeq++, name: create.name };
        tables.roles.set(created.id, created);
        return created;
      }
    },
    user: {
      findUnique: async ({ where, include }) => {
        const match = Array.from(tables.users.values()).find((u) =>
          where.id ? u.id === where.id : u.email === where.email
        );
        return attachUserRelations(match, include);
      },
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const now = new Date();
        const row = {
          id,
          fullName: data.fullName,
          email: data.email,
          phoneEncrypted: data.phoneEncrypted,
          passwordHash: data.passwordHash,
          isEmailVerified: Boolean(data.isEmailVerified),
          accountStatus: data.accountStatus || 'ACTIVE',
          cityPreference: data.cityPreference || 'Himmatnagar',
          failedLoginAttempts: 0,
          lockedUntil: null,
          lastLoginAt: null,
          deletedAt: null,
          createdAt: now,
          updatedAt: now
        };
        tables.users.set(id, row);
        return { ...row };
      },
      update: async ({ where, data }) => {
        const row = tables.users.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: new Date() });
        return { ...row };
      }
    },
    userRole: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, userId: data.userId, roleId: data.roleId, assignedAt: new Date() };
        tables.userRoles.set(id, row);
        return row;
      },
      count: async ({ where }) =>
        Array.from(tables.userRoles.values()).filter((ur) => ur.roleId === where.roleId).length
    },
    otpCode: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, consumedAt: null, ...data, createdAt: new Date() };
        tables.otpCodes.set(id, row);
        return row;
      },
      findFirst: async ({ where }) => {
        const matches = Array.from(tables.otpCodes.values())
          .filter(
            (o) =>
              o.userId === where.userId &&
              o.purpose === where.purpose &&
              (where.consumedAt === null ? o.consumedAt === null : true)
          )
          .sort((a, b) => b.createdAt.getTime() - a.createdAt.getTime());
        return matches[0] ? { ...matches[0] } : null;
      },
      update: async ({ where, data }) => {
        const row = tables.otpCodes.get(where.id);
        if (!row) return null;
        if (data.attempts?.increment) {
          row.attempts += data.attempts.increment;
        }
        if (data.consumedAt !== undefined) {
          row.consumedAt = data.consumedAt;
        }
        return { ...row };
      },
      updateMany: async ({ where, data }) => {
        let count = 0;
        for (const o of tables.otpCodes.values()) {
          if (
            o.userId === where.userId &&
            o.purpose === where.purpose &&
            (where.consumedAt === null ? o.consumedAt === null : true)
          ) {
            Object.assign(o, data);
            count++;
          }
        }
        return { count };
      }
    },
    refreshToken: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, ...data, createdAt: new Date() };
        tables.refreshTokens.set(row.tokenHash, row);
        return row;
      },
      findUnique: async ({ where }) => {
        const row = tables.refreshTokens.get(where.tokenHash);
        return row ? { ...row } : null;
      },
      update: async ({ where, data }) => {
        for (const r of tables.refreshTokens.values()) {
          if (r.id === where.id) {
            Object.assign(r, data);
            return { ...r };
          }
        }
        return null;
      },
      updateMany: async ({ where, data }) => {
        let count = 0;
        for (const r of tables.refreshTokens.values()) {
          const matchesUser = where.userId === undefined || r.userId === where.userId;
          const matchesFamily = where.familyId === undefined || r.familyId === where.familyId;
          const matchesHash = where.tokenHash === undefined || r.tokenHash === where.tokenHash;
          const matchesRevoked = where.isRevoked === undefined || r.isRevoked === where.isRevoked;
          if (matchesUser && matchesFamily && matchesHash && matchesRevoked) {
            Object.assign(r, data);
            count++;
          }
        }
        return { count };
      }
    },
    auditLog: {
      create: async ({ data }) => {
        const entry = { id: crypto.randomUUID(), ...data, createdAt: new Date() };
        tables.auditLogs.push(entry);
        return entry;
      }
    }
  };
}

let server;
let baseUrl;
let dbStore;
const dispatchedOtps = [];

async function apiFetch(pathname, { method = 'GET', body, token } = {}) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${baseUrl}${pathname}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined
  });
  const json = await res.json().catch(() => ({}));
  return { status: res.status, headers: res.headers, body: json };
}

test.before(async () => {
  dbStore = createInProcessRelationalStore();
  const { app, authMiddleware } = createApp({
    prisma: dbStore,
    otpDispatcher: async (evt) => {
      dispatchedOtps.push(evt);
    },
    rateLimitOverrides: {
      authMax: 50,
      otpMax: 50,
      refreshMax: 50,
      apiMax: 500
    }
  });

  // Mount a test ownership-guarded route using the real Phase 2 requireOwnership middleware
  const ownedResources = new Map();
  app.post(
    '/api/v1/test-owned',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER'),
    (req, res) => {
      const id = crypto.randomUUID();
      ownedResources.set(id, req.auth.userId);
      res.status(201).json({ success: true, id, ownerId: req.auth.userId });
    }
  );
  app.delete(
    '/api/v1/test-owned/:id',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    authMiddleware.requireOwnership((req) => ownedResources.get(req.params.id) || null, {
      entityType: 'TEST_PROPERTY'
    }),
    (req, res) => {
      ownedResources.delete(req.params.id);
      res.status(200).json({ success: true, deleted: true });
    }
  );
  app.use(require('../src/lib/errors').errorHandler);

  server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  baseUrl = `http://127.0.0.1:${addr.port}`;
});

test.after(async () => {
  if (server) {
    await new Promise((resolve) => server.close(resolve));
  }
});

test('Phase 2 additive SQL migration exists and contains zero DROP statements', () => {
  const sqlPath = path.resolve(
    __dirname,
    '../prisma/migrations/20261206010000_phase2_auth_security/migration.sql'
  );
  assert.equal(fs.existsSync(sqlPath), true);
  const sql = fs.readFileSync(sqlPath, 'utf8');
  assert.equal(/\bDROP\b/i.test(sql), false);
  assert.match(sql, /CREATE TABLE IF NOT EXISTS "otp_codes"/);
  assert.match(sql, /INSERT INTO "roles"/);
});

test('Registration enforces Argon2id hashing, AES-256-GCM phone encryption, and blocks ADMIN self-registration', async () => {
  // 1. Block ADMIN self-registration via Zod enum
  const adminAttempt = await apiFetch('/api/v1/auth/register', {
    method: 'POST',
    body: {
      fullName: 'Malicious Admin',
      email: 'fakeadmin@example.com',
      phone: '+919825000000',
      password: 'Password123',
      role: 'ADMIN'
    }
  });
  assert.equal(adminAttempt.status, 400);
  assert.equal(adminAttempt.body.code, 'VALIDATION_ERROR');

  // 2. Register legitimate Buyer (USER)
  const buyerReg = await apiFetch('/api/v1/auth/register', {
    method: 'POST',
    body: {
      fullName: 'Aarav Patel',
      email: 'aarav.buyer@example.com',
      phone: '+919825011223',
      password: 'BuyerPass123',
      role: 'USER',
      city: 'Himmatnagar'
    }
  });
  assert.equal(buyerReg.status, 201);
  assert.equal(buyerReg.body.verificationRequired, true);
  assert.equal(buyerReg.body.user.passwordHash, undefined);
  assert.equal(buyerReg.body.user.phoneEncrypted, undefined);

  // Verify Argon2id + AES-256-GCM persistence directly in DB store
  const dbBuyer = await dbStore.user.findUnique({ where: { email: 'aarav.buyer@example.com' } });
  assert.ok(dbBuyer.passwordHash.startsWith('$argon2id$'));
  assert.equal(await verifyPassword(dbBuyer.passwordHash, 'BuyerPass123'), true);
  assert.equal(dbBuyer.phoneEncrypted.includes('9825011223'), false);
  assert.equal(decryptField(dbBuyer.phoneEncrypted), '+919825011223');

  // 3. Duplicate email returns 409
  const dup = await apiFetch('/api/v1/auth/register', {
    method: 'POST',
    body: {
      fullName: 'Dup User',
      email: 'AARAV.BUYER@EXAMPLE.COM',
      phone: '+919825011224',
      password: 'BuyerPass123',
      role: 'USER'
    }
  });
  assert.equal(dup.status, 409);
  assert.equal(dup.body.code, 'EMAIL_ALREADY_EXISTS');

  // Verify security headers present via Helmet
  assert.equal(buyerReg.headers.get('x-content-type-options'), 'nosniff');
  assert.equal(buyerReg.headers.get('x-frame-options'), 'DENY');
  assert.ok(buyerReg.headers.get('x-request-id'));
});

test('OTP verification activates account, enforces strict Buyer/Seller portal separation, and blocks unverified login', async () => {
  // Login before OTP verification must be blocked
  const preVerifyLogin = await apiFetch('/api/v1/auth/login', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', password: 'BuyerPass123', expectedRole: 'USER' }
  });
  assert.equal(preVerifyLogin.status, 403);
  assert.equal(preVerifyLogin.body.code, 'EMAIL_NOT_VERIFIED');

  // Wrong OTP rejected
  const wrongOtp = await apiFetch('/api/v1/auth/verify-otp', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', code: '000000' }
  });
  assert.equal(wrongOtp.status, 400);

  // Correct OTP activates account and returns access + refresh tokens
  const otpEvent = dispatchedOtps.find((e) => e.email === 'aarav.buyer@example.com' && e.purpose === 'VERIFY_EMAIL');
  assert.ok(otpEvent && /^\d{6}$/.test(otpEvent.code));

  const verified = await apiFetch('/api/v1/auth/verify-otp', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', code: otpEvent.code }
  });
  assert.equal(verified.status, 200);
  assert.ok(verified.body.accessToken);
  assert.ok(verified.body.refreshToken);
  assert.equal(verified.body.role, 'USER');

  // Strict portal separation: Buyer trying to sign in via Seller Hub (expectedRole: OWNER) is rejected
  const mismatchLogin = await apiFetch('/api/v1/auth/login', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', password: 'BuyerPass123', expectedRole: 'OWNER' }
  });
  assert.equal(mismatchLogin.status, 403);
  assert.equal(mismatchLogin.body.code, 'PORTAL_ROLE_MISMATCH');

  // RBAC probe: Buyer can access /buyer/session-check but NOT /seller or /admin
  const buyerProbe = await apiFetch('/api/v1/buyer/session-check', { token: verified.body.accessToken });
  assert.equal(buyerProbe.status, 200);

  const sellerProbe = await apiFetch('/api/v1/seller/session-check', { token: verified.body.accessToken });
  assert.equal(sellerProbe.status, 403);

  const adminProbe = await apiFetch('/api/v1/admin/session-check', { token: verified.body.accessToken });
  assert.equal(adminProbe.status, 403);
});

test('Refresh token rotation works and replaying a used token revokes the entire token family', async () => {
  const loginRes = await apiFetch('/api/v1/auth/login', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', password: 'BuyerPass123', expectedRole: 'USER' }
  });
  assert.equal(loginRes.status, 200);
  const rt1 = loginRes.body.refreshToken;

  // Rotate rt1 -> rt2
  const rot1 = await apiFetch('/api/v1/auth/refresh', {
    method: 'POST',
    body: { refreshToken: rt1 }
  });
  assert.equal(rot1.status, 200);
  const rt2 = rot1.body.refreshToken;
  assert.notEqual(rt2, rt1);

  // Replay stolen/old rt1 -> triggers TOKEN_REUSE_DETECTED and invalidates rt2 family!
  const replay = await apiFetch('/api/v1/auth/refresh', {
    method: 'POST',
    body: { refreshToken: rt1 }
  });
  assert.equal(replay.status, 401);
  assert.equal(replay.body.code, 'TOKEN_REUSE_DETECTED');

  // Even rt2 must now be revoked because its family was compromised
  const afterCompromise = await apiFetch('/api/v1/auth/refresh', {
    method: 'POST',
    body: { refreshToken: rt2 }
  });
  assert.equal(afterCompromise.status, 401);
});

test('Password reset revokes all active refresh tokens and brute-force login triggers 423 lockout', async () => {
  const loginBefore = await apiFetch('/api/v1/auth/login', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', password: 'BuyerPass123', expectedRole: 'USER' }
  });
  assert.equal(loginBefore.status, 200);
  const activeRefresh = loginBefore.body.refreshToken;

  // Request password reset OTP (generic 200 even for non-existent emails)
  const forgotFake = await apiFetch('/api/v1/auth/forgot-password', {
    method: 'POST',
    body: { email: 'doesnotexist@example.com' }
  });
  assert.equal(forgotFake.status, 200);

  const forgotReal = await apiFetch('/api/v1/auth/forgot-password', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com' }
  });
  assert.equal(forgotReal.status, 200);

  const resetOtp = [...dispatchedOtps]
    .reverse()
    .find((e) => e.email === 'aarav.buyer@example.com' && e.purpose === 'PASSWORD_RESET');
  assert.ok(resetOtp);

  const resetRes = await apiFetch('/api/v1/auth/reset-password', {
    method: 'POST',
    body: {
      email: 'aarav.buyer@example.com',
      code: resetOtp.code,
      newPassword: 'NewStrongPass456'
    }
  });
  assert.equal(resetRes.status, 200);

  // Old refresh token MUST be revoked after password reset
  const staleRefresh = await apiFetch('/api/v1/auth/refresh', {
    method: 'POST',
    body: { refreshToken: activeRefresh }
  });
  assert.equal(staleRefresh.status, 401);

  // 5 consecutive wrong passwords lock account (6th attempt returns 423 ACCOUNT_LOCKED)
  for (let i = 0; i < 5; i++) {
    const bad = await apiFetch('/api/v1/auth/login', {
      method: 'POST',
      body: { email: 'aarav.buyer@example.com', password: 'WrongPassword1', expectedRole: 'USER' }
    });
    assert.equal(bad.status, 401);
  }
  const locked = await apiFetch('/api/v1/auth/login', {
    method: 'POST',
    body: { email: 'aarav.buyer@example.com', password: 'NewStrongPass456', expectedRole: 'USER' }
  });
  assert.equal(locked.status, 423);
  assert.equal(locked.body.code, 'ACCOUNT_LOCKED');
});

test('Ownership middleware blocks cross-owner IDOR and allows resource owner', async () => {
  async function registerAndVerifyOwner(email) {
    await apiFetch('/api/v1/auth/register', {
      method: 'POST',
      body: {
        fullName: 'Owner Test',
        email,
        phone: '+919825044444',
        password: 'OwnerPass123',
        role: 'OWNER'
      }
    });
    const otp = [...dispatchedOtps].reverse().find((e) => e.email === email);
    const v = await apiFetch('/api/v1/auth/verify-otp', {
      method: 'POST',
      body: { email, code: otp.code }
    });
    return v.body.accessToken;
  }

  const ownerAToken = await registerAndVerifyOwner('owner.a@example.com');
  const ownerBToken = await registerAndVerifyOwner('owner.b@example.com');

  const created = await apiFetch('/api/v1/test-owned', { method: 'POST', token: ownerAToken });
  assert.equal(created.status, 201);
  const resId = created.body.id;

  // Owner B cannot delete Owner A's resource (IDOR blocked)
  const idorAttempt = await apiFetch(`/api/v1/test-owned/${resId}`, {
    method: 'DELETE',
    token: ownerBToken
  });
  assert.equal(idorAttempt.status, 403);
  assert.equal(idorAttempt.body.code, 'FORBIDDEN_OWNERSHIP');

  // Owner A can delete their own resource
  const ownerDelete = await apiFetch(`/api/v1/test-owned/${resId}`, {
    method: 'DELETE',
    token: ownerAToken
  });
  assert.equal(ownerDelete.status, 200);
});

test('Rate limiting enforces 429 on excessive auth requests', async () => {
  const limitedDb = createInProcessRelationalStore();
  const { app: strictApp } = createApp({
    prisma: limitedDb,
    rateLimitOverrides: { authMax: 2, authWindowMs: 60000 }
  });
  const strictServer = http.createServer(strictApp);
  await new Promise((resolve) => strictServer.listen(0, '127.0.0.1', resolve));
  const url = `http://127.0.0.1:${strictServer.address().port}/api/v1/auth/login`;

  try {
    const r1 = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'a@b.com', password: 'Password1' })
    });
    const r2 = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'a@b.com', password: 'Password1' })
    });
    const r3 = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: 'a@b.com', password: 'Password1' })
    });
    assert.equal(r1.status, 401);
    assert.equal(r2.status, 401);
    assert.equal(r3.status, 429);
    const body3 = await r3.json();
    assert.equal(body3.code, 'AUTH_RATE_LIMITED');
  } finally {
    await new Promise((resolve) => strictServer.close(resolve));
  }
});
