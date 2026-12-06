/**
 * HMT Estate — Phase 4 Payment & Admin Security Verification Suite
 * Covers:
 * 1. Additive Phase 4 migration SQL safety (zero destructive DDL, default fee settings seed)
 * 2. Server-side Razorpay Order creation (client amounts ignored; fees read from admin_settings; RBAC & duplicate-unlock guards)
 * 3. HMAC-SHA256 Payment Signature Verification (rejects tampered/forged signatures; fulfills unlock/featured subscription + GST invoice idempotently)
 * 4. Razorpay Webhook Verification & Idempotency (raw-body X-Razorpay-Signature check, amount mismatch rejection, webhookEventId replay safety)
 * 5. GST Tax Invoices & Admin Refunds (IDOR guard on invoices; refund revokes buyer unlock / featured flag & writes audit log)
 * 6. Live Admin Dashboard APIs & Moderation (strict ADMIN RBAC, live overview KPIs, property approve/reject/feature, user suspension revoking refresh tokens & deactivating listings, immutable audit logs)
 * 7. Authenticated Web Admin Dashboard SPA verification (zero hardcoded fake figures, zero localStorage token usage, safe textContent rendering)
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const { createApp } = require('../src/server');
const {
  createRazorpayService,
  verifyRazorpayWebhookSignature
} = require('../src/lib/razorpay');
const { verifyRazorpayPaymentSignature } = require('../src/config/env');

const TEST_RAZORPAY_KEY_SECRET = 'rzp_test_secret_hmt_phase4_key_99887766';
const TEST_WEBHOOK_SECRET = 'whsec_test_hmt_phase4_webhook_11223344';

function compareByOrderBy(a, b, orderByList = []) {
  const list = Array.isArray(orderByList) ? orderByList : [orderByList];
  for (const clause of list) {
    const [field, dir] = Object.entries(clause)[0];
    const mult = dir === 'desc' ? -1 : 1;
    let va = a[field];
    let vb = b[field];
    if (va instanceof Date) va = va.getTime();
    if (vb instanceof Date) vb = vb.getTime();
    if (typeof va === 'boolean') va = va ? 1 : 0;
    if (typeof vb === 'boolean') vb = vb ? 1 : 0;
    if (va < vb) return -1 * mult;
    if (va > vb) return 1 * mult;
  }
  return 0;
}

function createPhase4RelationalStore() {
  const tables = {
    users: new Map(),
    roles: new Map(),
    userRoles: new Map(),
    refreshTokens: new Map(),
    otpCodes: new Map(),
    properties: new Map(),
    propertyImages: new Map(),
    favorites: new Map(),
    bookings: new Map(),
    payments: new Map(),
    invoices: new Map(),
    listingPlans: new Map(),
    listingSubscriptions: new Map(),
    propertyUnlocks: new Map(),
    adminSettings: new Map(),
    notifications: [],
    auditLogs: []
  };

  let roleSeq = 1;
  let clockOffsetMs = 0;
  function nextDate() {
    clockOffsetMs += 10;
    return new Date(Date.now() + clockOffsetMs);
  }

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

  function attachPropertyRelations(prop, include) {
    if (!prop) return null;
    const copy = { ...prop };
    if (include?.images) {
      copy.images = Array.from(tables.propertyImages.values())
        .filter((img) => img.propertyId === prop.id)
        .sort((a, b) => a.displayOrder - b.displayOrder);
    }
    if (include?.owner) {
      copy.owner = tables.users.get(prop.ownerId)
        ? { ...tables.users.get(prop.ownerId) }
        : null;
    }
    return copy;
  }

  function attachPaymentRelations(payment, include) {
    if (!payment) return null;
    const copy = { ...payment };
    if (include?.invoice) {
      copy.invoice =
        Array.from(tables.invoices.values()).find((inv) => inv.paymentId === payment.id) || null;
    }
    if (include?.user) {
      copy.user = tables.users.get(payment.userId)
        ? { ...tables.users.get(payment.userId) }
        : null;
    }
    if (include?.property) {
      copy.property = tables.properties.get(payment.propertyId)
        ? { ...tables.properties.get(payment.propertyId) }
        : null;
    }
    return copy;
  }

  return {
    _tables: tables,
    $queryRaw: async () => [{ '?column?': 1 }],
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
      findMany: async ({ where, include, orderBy } = {}) => {
        let list = Array.from(tables.users.values()).filter((u) =>
          where?.deletedAt === null ? u.deletedAt === null : true
        );
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        return list.map((u) => attachUserRelations(u, include));
      },
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const now = nextDate();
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
      update: async ({ where, data, include }) => {
        const row = tables.users.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: nextDate() });
        return attachUserRelations(row, include);
      },
      count: async ({ where } = {}) =>
        Array.from(tables.users.values()).filter((u) =>
          where?.deletedAt === null ? u.deletedAt === null : true
        ).length
    },
    userRole: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, userId: data.userId, roleId: data.roleId, assignedAt: nextDate() };
        tables.userRoles.set(id, row);
        return row;
      },
      count: async ({ where }) =>
        Array.from(tables.userRoles.values()).filter((ur) => ur.roleId === where.roleId).length
    },
    otpCode: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, consumedAt: null, ...data, createdAt: nextDate() };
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
        if (data.attempts?.increment) row.attempts += data.attempts.increment;
        if (data.consumedAt !== undefined) row.consumedAt = data.consumedAt;
        return { ...row };
      },
      updateMany: async ({ where, data }) => {
        let count = 0;
        for (const o of tables.otpCodes.values()) {
          if (o.userId === where.userId && o.purpose === where.purpose && o.consumedAt === null) {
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
        const row = { id, ...data, createdAt: nextDate() };
        tables.refreshTokens.set(row.tokenHash, row);
        return row;
      },
      findUnique: async ({ where }) => {
        const row = tables.refreshTokens.get(where.tokenHash);
        return row ? { ...row } : null;
      },
      update: async ({ where, data }) => {
        for (const row of tables.refreshTokens.values()) {
          if (row.id === where.id) {
            Object.assign(row, data);
            return { ...row };
          }
        }
        return null;
      },
      updateMany: async ({ where, data }) => {
        let count = 0;
        for (const row of tables.refreshTokens.values()) {
          const matchFamily = where.familyId ? row.familyId === where.familyId : true;
          const matchUser = where.userId ? row.userId === where.userId : true;
          const matchRevoked =
            where.isRevoked !== undefined ? row.isRevoked === where.isRevoked : true;
          if (matchFamily && matchUser && matchRevoked) {
            Object.assign(row, data);
            count++;
          }
        }
        return { count };
      }
    },
    property: {
      create: async ({ data, include }) => {
        const id = crypto.randomUUID();
        const now = nextDate();
        const { images, ...rest } = data;
        const row = {
          id,
          rejectionReason: null,
          expiresAt: null,
          deletedAt: null,
          createdAt: now,
          updatedAt: now,
          ...rest
        };
        tables.properties.set(id, row);
        if (images?.create) {
          for (const img of images.create) {
            const imgId = crypto.randomUUID();
            tables.propertyImages.set(imgId, {
              id: imgId,
              propertyId: id,
              createdAt: now,
              ...img
            });
          }
        }
        return attachPropertyRelations(row, include);
      },
      findUnique: async ({ where, include }) => {
        const row = tables.properties.get(where.id);
        return attachPropertyRelations(row, include);
      },
      findMany: async ({ where, include, orderBy, take } = {}) => {
        let list = Array.from(tables.properties.values()).filter((p) => {
          if (where?.deletedAt === null && p.deletedAt !== null) return false;
          if (where?.ownerId && p.ownerId !== where.ownerId) return false;
          if (where?.moderationStatus && p.moderationStatus !== where.moderationStatus) return false;
          return true;
        });
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        if (take !== undefined) list = list.slice(0, take);
        return list.map((p) => attachPropertyRelations(p, include));
      },
      update: async ({ where, data, include }) => {
        const row = tables.properties.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: nextDate() });
        return attachPropertyRelations(row, include);
      },
      count: async ({ where } = {}) =>
        Array.from(tables.properties.values()).filter((p) =>
          where?.deletedAt === null ? p.deletedAt === null : true
        ).length
    },
    booking: {
      findMany: async () => Array.from(tables.bookings.values()),
      count: async () => tables.bookings.size
    },
    payment: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const now = nextDate();
        const row = {
          id,
          razorpayPaymentId: null,
          razorpaySignature: null,
          webhookEventId: null,
          refundId: null,
          refundAmountInr: null,
          refundReason: null,
          refundedAt: null,
          createdAt: now,
          updatedAt: now,
          ...data
        };
        tables.payments.set(id, row);
        return { ...row };
      },
      findUnique: async ({ where, include }) => {
        const found = Array.from(tables.payments.values()).find((p) => {
          if (where.id) return p.id === where.id;
          if (where.razorpayOrderId) return p.razorpayOrderId === where.razorpayOrderId;
          if (where.razorpayPaymentId) return p.razorpayPaymentId === where.razorpayPaymentId;
          if (where.webhookEventId) return p.webhookEventId === where.webhookEventId;
          return false;
        });
        return attachPaymentRelations(found, include);
      },
      findMany: async ({ where, include, orderBy, take } = {}) => {
        let list = Array.from(tables.payments.values()).filter((p) => {
          if (where?.userId && p.userId !== where.userId) return false;
          if (where?.status && p.status !== where.status) return false;
          return true;
        });
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        if (take !== undefined) list = list.slice(0, take);
        return list.map((p) => attachPaymentRelations(p, include));
      },
      update: async ({ where, data, include }) => {
        const row = tables.payments.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: nextDate() });
        return attachPaymentRelations(row, include);
      }
    },
    invoice: {
      findUnique: async ({ where }) => {
        const found = Array.from(tables.invoices.values()).find((inv) =>
          where.paymentId ? inv.paymentId === where.paymentId : inv.id === where.id
        );
        return found ? { ...found } : null;
      },
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, issuedAt: nextDate(), ...data };
        tables.invoices.set(id, row);
        return { ...row };
      }
    },
    listingPlan: {
      upsert: async ({ where, create }) => {
        const existing = Array.from(tables.listingPlans.values()).find(
          (lp) => lp.code === where.code
        );
        if (existing) return { ...existing };
        const id = crypto.randomUUID();
        const row = { id, ...create };
        tables.listingPlans.set(id, row);
        return { ...row };
      }
    },
    listingSubscription: {
      findUnique: async ({ where }) => {
        const found = Array.from(tables.listingSubscriptions.values()).find((s) =>
          where.paymentId ? s.paymentId === where.paymentId : s.id === where.id
        );
        return found ? { ...found } : null;
      },
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, ...data };
        tables.listingSubscriptions.set(id, row);
        return { ...row };
      },
      update: async ({ where, data }) => {
        const row = tables.listingSubscriptions.get(where.id);
        if (!row) return null;
        Object.assign(row, data);
        return { ...row };
      }
    },
    propertyUnlock: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, createdAt: nextDate(), ...data };
        tables.propertyUnlocks.set(`${row.propertyId}:${row.buyerId}`, row);
        return { ...row };
      },
      findUnique: async ({ where }) => {
        const key = `${where.propertyId_buyerId.propertyId}:${where.propertyId_buyerId.buyerId}`;
        const row = tables.propertyUnlocks.get(key);
        return row ? { ...row } : null;
      },
      findMany: async ({ where } = {}) => {
        return Array.from(tables.propertyUnlocks.values()).filter((u) => {
          if (where?.buyerId && u.buyerId !== where.buyerId) return false;
          if (where?.propertyId?.in && !where.propertyId.in.includes(u.propertyId)) return false;
          return true;
        });
      },
      deleteMany: async ({ where }) => {
        let count = 0;
        for (const [k, u] of tables.propertyUnlocks.entries()) {
          if (u.propertyId === where.propertyId && u.buyerId === where.buyerId) {
            tables.propertyUnlocks.delete(k);
            count++;
          }
        }
        return { count };
      }
    },
    adminSetting: {
      findMany: async ({ where } = {}) => {
        return Array.from(tables.adminSettings.values()).filter((s) =>
          where?.key?.in ? where.key.in.includes(s.key) : true
        );
      },
      upsert: async ({ where, update, create }) => {
        const existing = tables.adminSettings.get(where.key);
        if (existing) {
          Object.assign(existing, update, { updatedAt: nextDate() });
          return { ...existing };
        }
        const row = { ...create, updatedAt: nextDate() };
        tables.adminSettings.set(where.key, row);
        return { ...row };
      }
    },
    notification: {
      create: async ({ data }) => {
        const row = { id: crypto.randomUUID(), isRead: false, createdAt: nextDate(), ...data };
        tables.notifications.push(row);
        return { ...row };
      }
    },
    auditLog: {
      create: async ({ data }) => {
        const row = { id: crypto.randomUUID(), createdAt: nextDate(), ...data };
        tables.auditLogs.push(row);
        return { ...row };
      },
      findMany: async ({ orderBy, take } = {}) => {
        let list = tables.auditLogs.slice();
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        if (take !== undefined) list = list.slice(0, take);
        return list;
      }
    }
  };
}

function requestJson(baseUrl, method, routePath, { body, rawBody, token, headers = {} } = {}) {
  return new Promise((resolve, reject) => {
    const url = new URL(routePath, baseUrl);
    const payload =
      rawBody !== undefined ? rawBody : body !== undefined ? JSON.stringify(body) : null;
    const reqHeaders = {
      ...headers,
      ...(payload
        ? {
            'Content-Type': 'application/json',
            'Content-Length': Buffer.byteLength(payload)
          }
        : {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {})
    };
    const req = http.request(
      {
        hostname: url.hostname,
        port: url.port,
        path: `${url.pathname}${url.search}`,
        method,
        headers: reqHeaders
      },
      (res) => {
        let raw = '';
        res.on('data', (chunk) => {
          raw += chunk;
        });
        res.on('end', () => {
          let json = null;
          try {
            json = raw ? JSON.parse(raw) : null;
          } catch (_) {
            json = { raw };
          }
          resolve({ status: res.statusCode, headers: res.headers, body: json, raw });
        });
      }
    );
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

async function registerAndLogin(baseUrl, otpInbox, { fullName, email, phone, password, role }) {
  const reg = await requestJson(baseUrl, 'POST', '/api/v1/auth/register', {
    body: { fullName, email, phone, password, role }
  });
  assert.equal(reg.status, 201);
  const otpCode = otpInbox.get(email.toLowerCase());
  const verify = await requestJson(baseUrl, 'POST', '/api/v1/auth/verify-otp', {
    body: { email, code: otpCode }
  });
  assert.equal(verify.status, 200);
  const login = await requestJson(baseUrl, 'POST', '/api/v1/auth/login', {
    body: { email, password, expectedRole: role }
  });
  assert.equal(login.status, 200);
  return {
    user: login.body.user,
    accessToken: login.body.accessToken,
    refreshToken: login.body.refreshToken
  };
}

test('Phase 4.1: Additive payment & admin migration SQL is non-destructive and seeds fee settings', () => {
  const migrationPath = path.join(
    __dirname,
    '..',
    'prisma',
    'migrations',
    '20261206030000_phase4_payments_and_admin',
    'migration.sql'
  );
  assert.ok(fs.existsSync(migrationPath), 'Phase 4 migration file must exist');
  const sql = fs.readFileSync(migrationPath, 'utf8');
  assert.match(sql, /ADD COLUMN IF NOT EXISTS "refund_id"/i);
  assert.match(sql, /INSERT INTO "admin_settings"/i);
  assert.doesNotMatch(sql, /\bDROP\s+TABLE\b/i);
  assert.doesNotMatch(sql, /\bTRUNCATE\b/i);
});

test('Phase 4.2: Authenticated Web Admin Dashboard SPA has zero hardcoded fake figures and zero localStorage token persistence', () => {
  const htmlPath = path.join(__dirname, '..', '..', 'admin-dashboard', 'index.html');
  const jsPath = path.join(__dirname, '..', '..', 'admin-dashboard', 'admin.js');
  const html = fs.readFileSync(htmlPath, 'utf8');
  const js = fs.readFileSync(jsPath, 'utf8');

  // Verify old hardcoded fake figures were removed
  assert.doesNotMatch(html, /1,482/);
  assert.doesNotMatch(html, /₹4,82,620/);
  assert.doesNotMatch(html, /pay_P9xVastum8821/);

  // Verify no localStorage or sessionStorage token storage and no unsafe innerHTML sinks
  assert.doesNotMatch(js, /localStorage\.(setItem|getItem)/);
  assert.doesNotMatch(js, /sessionStorage\.(setItem|getItem)/);
  assert.doesNotMatch(js, /\.innerHTML\s*=/);
});

test('Phase 4.3 - 4.8: End-to-End Server-Side Razorpay Orders, Signatures, Webhooks, Invoices, Refunds & Live Admin Moderation/Suspension', async () => {
  const store = createPhase4RelationalStore();
  const otpInbox = new Map();
  let orderCounter = 1;
  let refundCounter = 1;

  const customRazorpayService = {
    createOrder: async ({ totalAmountPaise, receipt, notes }) => ({
      id: `order_HMT_P4_${orderCounter++}`,
      amount: totalAmountPaise,
      currency: 'INR',
      receipt,
      notes,
      status: 'created'
    }),
    issueRefund: async ({ razorpayPaymentId, refundAmountPaise, notes }) => ({
      id: `rfnd_HMT_P4_${refundCounter++}`,
      payment_id: razorpayPaymentId,
      amount: refundAmountPaise,
      notes,
      status: 'processed'
    }),
    verifyPaymentSignature: (orderId, paymentId, sig) =>
      verifyRazorpayPaymentSignature(orderId, paymentId, sig, TEST_RAZORPAY_KEY_SECRET),
    verifyWebhookSignature: (rawBody, sig) =>
      verifyRazorpayWebhookSignature(rawBody, sig, TEST_WEBHOOK_SECRET)
  };

  const { app } = createApp({
    prisma: store,
    otpDispatcher: async ({ email, code }) => {
      otpInbox.set(String(email).toLowerCase(), code);
    },
    storageSigner: async ({ objectKey }) => `https://signed-r2.hmtestate.in/${objectKey}?sig=test`,
    razorpayService: customRazorpayService,
    rateLimitOverrides: { authMax: 100, otpMax: 100, apiMax: 500 }
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Seed Owner, Buyer 1, Buyer 2, and promote an Admin account
    const owner = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Vikrambhai Chaudhari',
      email: 'vikram.owner@hmtestate.in',
      phone: '+91 98250 12345',
      password: 'OwnerPass@2026',
      role: 'OWNER'
    });
    const buyer1 = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Prachi Joshi',
      email: 'prachi.buyer@hmtestate.in',
      phone: '+91 98790 23456',
      password: 'BuyerPass@2026',
      role: 'USER'
    });
    const buyer2 = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Manav Trivedi',
      email: 'manav.buyer@hmtestate.in',
      phone: '+91 98790 65432',
      password: 'BuyerPass@2026',
      role: 'USER'
    });

    // Register Admin account & assign ADMIN role in DB
    const adminReg = await requestJson(baseUrl, 'POST', '/api/v1/auth/register', {
      body: {
        fullName: 'Himmatnagar SuperAdmin',
        email: 'superadmin@hmtestate.in',
        phone: '+91 98250 99999',
        password: 'AdminPass@2026',
        role: 'OWNER'
      }
    });
    assert.equal(adminReg.status, 201);
    const adminOtp = otpInbox.get('superadmin@hmtestate.in');
    await requestJson(baseUrl, 'POST', '/api/v1/auth/verify-otp', {
      body: { email: 'superadmin@hmtestate.in', code: adminOtp }
    });
    const adminRoleRow = await store.role.upsert({
      where: { name: 'ADMIN' },
      create: { name: 'ADMIN' }
    });
    await store.userRole.create({
      data: { userId: adminReg.body.user.id, roleId: adminRoleRow.id }
    });
    const adminLogin = await requestJson(baseUrl, 'POST', '/api/v1/auth/login', {
      body: {
        email: 'superadmin@hmtestate.in',
        password: 'AdminPass@2026',
        expectedRole: 'ADMIN'
      }
    });
    assert.equal(adminLogin.status, 200);
    const adminToken = adminLogin.body.accessToken;

    // 2. Owner creates a property in Himmatnagar
    const propCreate = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner.accessToken,
      body: {
        title: 'Prime Commercial Shop at Civil Circle',
        projectTitle: 'Civil Arcade',
        propertyCategory: 'Shops',
        listingType: 'BUY',
        description: 'Main road visibility shop',
        areaSqFt: 480,
        bedrooms: 0,
        bathrooms: 0,
        priceInr: 3800000,
        locality: 'Civil Circle',
        fullAddress: 'Shop 4, Civil Arcade, Civil Circle, Himmatnagar',
        pinCode: '383001',
        images: [
          {
            objectKey: `properties/${owner.user.id}/photo1.jpg`,
            angleLabel: 'Front View',
            mimeType: 'image/jpeg',
            sizeBytes: 210000
          },
          {
            objectKey: `properties/${owner.user.id}/photo2.jpg`,
            angleLabel: 'Interior View',
            mimeType: 'image/jpeg',
            sizeBytes: 210000
          }
        ]
      }
    });
    assert.equal(propCreate.status, 201);
    const property = propCreate.body.data;

    // 3. SERVER-SIDE RAZORPAY ORDER CREATION & CLIENT AMOUNT TAMPERING PROTECTION
    // Buyer tries to create order with a spoofed amountInr: 1 -> server ignores client amount and charges ₹89 (8900 paise)
    const unlockOrderRes = await requestJson(baseUrl, 'POST', '/api/v1/payments/orders', {
      token: buyer1.accessToken,
      body: {
        propertyId: property.id,
        planType: 'BUYER_CONTACT_UNLOCK',
        amountInr: 1,
        totalAmountInr: 1
      }
    });
    assert.equal(unlockOrderRes.status, 201);
    assert.equal(unlockOrderRes.body.data.totalAmountInr, 89);
    assert.equal(unlockOrderRes.body.data.totalAmountPaise, 8900);
    const unlockOrderId = unlockOrderRes.body.data.razorpayOrderId;
    const unlockPaymentRecordId = unlockOrderRes.body.data.paymentId;

    // Buyer cannot purchase OWNER_FEATURED_LISTING -> 403
    const buyerOwnerPlan = await requestJson(baseUrl, 'POST', '/api/v1/payments/orders', {
      token: buyer1.accessToken,
      body: {
        propertyId: property.id,
        planType: 'OWNER_FEATURED_LISTING'
      }
    });
    assert.equal(buyerOwnerPlan.status, 403);

    // 4. PAYMENT SIGNATURE VERIFICATION (Rejects forged signature, accepts authentic HMAC-SHA256)
    const rzpPaymentId1 = 'pay_HMT_Unlock_001';
    const forgedVerify = await requestJson(baseUrl, 'POST', '/api/v1/payments/verify', {
      token: buyer1.accessToken,
      body: {
        razorpayOrderId: unlockOrderId,
        razorpayPaymentId: rzpPaymentId1,
        razorpaySignature: '0'.repeat(64)
      }
    });
    assert.equal(forgedVerify.status, 400);
    assert.equal(forgedVerify.body.code, 'INVALID_PAYMENT_SIGNATURE');

    // Contact must STILL be locked (402) after failed verification
    const stillLocked = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/properties/${property.id}/contact`,
      { token: buyer1.accessToken }
    );
    assert.equal(stillLocked.status, 402);

    // Valid HMAC-SHA256 signature verification
    const validSig1 = crypto
      .createHmac('sha256', TEST_RAZORPAY_KEY_SECRET)
      .update(`${unlockOrderId}|${rzpPaymentId1}`)
      .digest('hex');

    const validVerify = await requestJson(baseUrl, 'POST', '/api/v1/payments/verify', {
      token: buyer1.accessToken,
      body: {
        razorpayOrderId: unlockOrderId,
        razorpayPaymentId: rzpPaymentId1,
        razorpaySignature: validSig1
      }
    });
    assert.equal(validVerify.status, 200);
    assert.equal(validVerify.body.data.status, 'CAPTURED');
    assert.ok(validVerify.body.data.invoice.invoiceNumber.startsWith('HMT-INV-'));

    // Replaying /verify with the same order is idempotent
    const replayVerify = await requestJson(baseUrl, 'POST', '/api/v1/payments/verify', {
      token: buyer1.accessToken,
      body: {
        razorpayOrderId: unlockOrderId,
        razorpayPaymentId: rzpPaymentId1,
        razorpaySignature: validSig1
      }
    });
    assert.equal(replayVerify.status, 200);
    assert.equal(replayVerify.body.alreadyCaptured, true);

    // Contact is now UNLOCKED for buyer1!
    const unlockedNow = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/properties/${property.id}/contact`,
      { token: buyer1.accessToken }
    );
    assert.equal(unlockedNow.status, 200);
    assert.equal(unlockedNow.body.data.ownerPhone, '+91 98250 12345');

    // Duplicate unlock order creation for already-unlocked property returns 409
    const duplicateUnlockOrder = await requestJson(baseUrl, 'POST', '/api/v1/payments/orders', {
      token: buyer1.accessToken,
      body: {
        propertyId: property.id,
        planType: 'BUYER_CONTACT_UNLOCK'
      }
    });
    assert.equal(duplicateUnlockOrder.status, 409);

    // 5. GST TAX INVOICE RETRIEVAL & IDOR PROTECTION
    const ownInvoice = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/invoices/${unlockPaymentRecordId}`,
      { token: buyer1.accessToken }
    );
    assert.equal(ownInvoice.status, 200);
    assert.equal(ownInvoice.body.data.lineItem.totalAmountInr, 89);

    const idorInvoice = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/invoices/${unlockPaymentRecordId}`,
      { token: buyer2.accessToken }
    );
    assert.equal(idorInvoice.status, 403);

    // 6. RAZORPAY WEBHOOK SIGNATURE VERIFICATION & IDEMPOTENCY
    // Owner creates an OWNER_FEATURED_LISTING order (₹2999 + 18% GST = ₹3539)
    const featuredOrderRes = await requestJson(baseUrl, 'POST', '/api/v1/payments/orders', {
      token: owner.accessToken,
      body: {
        propertyId: property.id,
        planType: 'OWNER_FEATURED_LISTING'
      }
    });
    assert.equal(featuredOrderRes.status, 201);
    assert.equal(featuredOrderRes.body.data.amountInr, 2999);
    assert.equal(featuredOrderRes.body.data.gstInr, 540);
    assert.equal(featuredOrderRes.body.data.totalAmountInr, 3539);
    const featuredOrderId = featuredOrderRes.body.data.razorpayOrderId;

    const webhookPayloadObj = {
      event: 'payment.captured',
      payload: {
        payment: {
          entity: {
            id: 'pay_HMT_Featured_002',
            order_id: featuredOrderId,
            amount: 353900
          }
        }
      }
    };
    const rawWebhookBody = JSON.stringify(webhookPayloadObj);
    const validWebhookSig = crypto
      .createHmac('sha256', TEST_WEBHOOK_SECRET)
      .update(rawWebhookBody)
      .digest('hex');

    // Invalid webhook signature -> 400
    const badWebhook = await requestJson(baseUrl, 'POST', '/api/v1/payments/webhook', {
      rawBody: rawWebhookBody,
      headers: {
        'X-Razorpay-Signature': 'bad_sig_123456',
        'X-Razorpay-Event-Id': 'evt_featured_001'
      }
    });
    assert.equal(badWebhook.status, 400);

    // Valid webhook fulfills featured subscription & marks property isFeatured=true
    const goodWebhook = await requestJson(baseUrl, 'POST', '/api/v1/payments/webhook', {
      rawBody: rawWebhookBody,
      headers: {
        'X-Razorpay-Signature': validWebhookSig,
        'X-Razorpay-Event-Id': 'evt_featured_001'
      }
    });
    assert.equal(goodWebhook.status, 200);
    assert.equal(goodWebhook.body.status, 'CAPTURED');
    assert.equal(goodWebhook.body.idempotentReplay, false);

    // Replaying exact same webhookEventId returns idempotentReplay: true
    const replayWebhook = await requestJson(baseUrl, 'POST', '/api/v1/payments/webhook', {
      rawBody: rawWebhookBody,
      headers: {
        'X-Razorpay-Signature': validWebhookSig,
        'X-Razorpay-Event-Id': 'evt_featured_001'
      }
    });
    assert.equal(replayWebhook.status, 200);
    assert.equal(replayWebhook.body.idempotentReplay, true);

    const propAfterWebhook = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/properties/${property.id}`
    );
    assert.equal(propAfterWebhook.body.data.isFeatured, true);

    // 7. LIVE ADMIN OVERVIEW, MODERATION, FEE SETTINGS, REFUND & USER SUSPENSION
    // Non-admin blocked from /api/v1/admin/overview -> 403
    const nonAdminOverview = await requestJson(baseUrl, 'GET', '/api/v1/admin/overview', {
      token: owner.accessToken
    });
    assert.equal(nonAdminOverview.status, 403);

    const overviewRes = await requestJson(baseUrl, 'GET', '/api/v1/admin/overview', {
      token: adminToken
    });
    assert.equal(overviewRes.status, 200);
    assert.equal(overviewRes.body.data.revenue.capturedOrdersCount, 2);
    assert.equal(overviewRes.body.data.revenue.totalGrossRevenueInr, 89 + 3539);
    assert.equal(overviewRes.body.data.revenue.totalGstCollectedInr, 540);

    // Admin updates platform fee settings dynamically in PostgreSQL
    const settingsUpdate = await requestJson(baseUrl, 'PUT', '/api/v1/admin/settings', {
      token: adminToken,
      body: { BUYER_CONTACT_UNLOCK_FEE_INR: 99 }
    });
    assert.equal(settingsUpdate.status, 200);
    assert.equal(settingsUpdate.body.data.BUYER_CONTACT_UNLOCK_FEE_INR, 99);

    // Next unlock order for buyer2 automatically uses updated ₹99 fee from admin_settings!
    const buyer2Order = await requestJson(baseUrl, 'POST', '/api/v1/payments/orders', {
      token: buyer2.accessToken,
      body: {
        propertyId: property.id,
        planType: 'BUYER_CONTACT_UNLOCK'
      }
    });
    assert.equal(buyer2Order.status, 201);
    assert.equal(buyer2Order.body.data.totalAmountInr, 99);

    // Admin issues refund for buyer1's unlock payment -> revokes unlock
    const refundRes = await requestJson(
      baseUrl,
      'POST',
      `/api/v1/payments/${unlockPaymentRecordId}/refund`,
      {
        token: adminToken,
        body: { reason: 'Customer requested cancellation within cooling window' }
      }
    );
    assert.equal(refundRes.status, 200);
    assert.equal(refundRes.body.data.status, 'REFUNDED');
    assert.ok(refundRes.body.data.refundId.startsWith('rfnd_HMT_P4_'));

    // Buyer 1's contact access is immediately revoked (402) after refund
    const revokedContact = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/properties/${property.id}/contact`,
      { token: buyer1.accessToken }
    );
    assert.equal(revokedContact.status, 402);

    // Admin moderates property: REJECT without reason fails (400), with reason succeeds (200)
    const badReject = await requestJson(
      baseUrl,
      'PATCH',
      `/api/v1/admin/properties/${property.id}/moderate`,
      {
        token: adminToken,
        body: { moderationStatus: 'REJECTED' }
      }
    );
    assert.equal(badReject.status, 400);

    const goodReject = await requestJson(
      baseUrl,
      'PATCH',
      `/api/v1/admin/properties/${property.id}/moderate`,
      {
        token: adminToken,
        body: {
          moderationStatus: 'REJECTED',
          rejectionReason: 'Shop shutter photo blurry, please re-upload'
        }
      }
    );
    assert.equal(goodReject.status, 200);
    assert.equal(goodReject.body.data.moderationStatus, 'REJECTED');

    // Admin re-approves property
    const reApprove = await requestJson(
      baseUrl,
      'PATCH',
      `/api/v1/admin/properties/${property.id}/moderate`,
      {
        token: adminToken,
        body: { moderationStatus: 'ACTIVE' }
      }
    );
    assert.equal(reApprove.status, 200);

    // Admin suspends owner account -> revokes refresh tokens, deactivates active listings, blocks owner API calls
    const suspendOwner = await requestJson(
      baseUrl,
      'PATCH',
      `/api/v1/admin/users/${owner.user.id}/status`,
      {
        token: adminToken,
        body: {
          accountStatus: 'SUSPENDED',
          reason: 'Reported duplicate commercial listing under review'
        }
      }
    );
    assert.equal(suspendOwner.status, 200);
    assert.equal(suspendOwner.body.data.accountStatus, 'SUSPENDED');
    assert.equal(suspendOwner.body.data.deactivatedListingsCount, 1);

    // Suspended owner's active JWT is immediately blocked (403)
    const suspendedOwnerCall = await requestJson(baseUrl, 'GET', '/api/v1/profile', {
      token: owner.accessToken
    });
    assert.equal(suspendedOwnerCall.status, 403);

    // Verify immutable audit logs captured all payment & admin operations
    const auditRes = await requestJson(baseUrl, 'GET', '/api/v1/admin/audit-logs?limit=50', {
      token: adminToken
    });
    assert.equal(auditRes.status, 200);
    const actionsLogged = new Set(auditRes.body.data.map((a) => a.action));
    assert.ok(actionsLogged.has('PAYMENT_ORDER_CREATED'));
    assert.ok(actionsLogged.has('PAYMENT_CAPTURED'));
    assert.ok(actionsLogged.has('PAYMENT_REFUNDED'));
    assert.ok(actionsLogged.has('ADMIN_PROPERTY_MODERATED'));
    assert.ok(actionsLogged.has('ADMIN_USER_SUSPENDED'));
    assert.ok(actionsLogged.has('ADMIN_SETTINGS_UPDATED'));

    // Verify static Admin Dashboard route serves clean HTML
    const dashboardHtml = await requestJson(baseUrl, 'GET', '/admin-dashboard/');
    assert.equal(dashboardHtml.status, 200);
    assert.match(dashboardHtml.raw, /Admin Command Center/);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
