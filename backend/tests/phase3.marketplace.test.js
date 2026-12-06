/**
 * HMT Estate — Phase 3 Real Marketplace Database Integration Test Suite
 * Covers:
 * 1. Additive migration safety (zero destructive DDL)
 * 2. S3/R2 Pre-Signed Media Uploads (RBAC, MIME/size validation, UUID key scoping)
 * 3. Property CRUD, Real Owner UUID Mapping, 0-Bathroom Shop, Photo Minimums, IDOR & Soft Delete
 * 4. Multi-Facet Search, Filters & Cursor Pagination (Zero PII leakage)
 * 5. Persistent Favorites (Idempotent POST/DELETE + cross-device GET)
 * 6. Site Visit Bookings (Duplicate slot 409, Owner notifications, Scoped GET, State Machine & IDOR)
 * 7. User Profile Persistence (AES-256-GCM phone update, Mass-Assignment 403, Password-verified Soft Delete)
 * 8. Contact Unlock Gate (402 before unlock -> decrypted owner phone + full address after unlock + /api/v1/unlocks)
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const { createApp } = require('../src/server');
const { decryptField } = require('../src/lib/crypto');

function matchesStringFilter(actual, cond) {
  const value = String(actual ?? '');
  if (typeof cond === 'string') return value === cond;
  if (cond && typeof cond === 'object') {
    const insensitive = cond.mode === 'insensitive';
    const hay = insensitive ? value.toLowerCase() : value;
    if (cond.equals !== undefined) {
      const needle = insensitive ? String(cond.equals).toLowerCase() : String(cond.equals);
      return hay === needle;
    }
    if (cond.contains !== undefined) {
      const needle = insensitive ? String(cond.contains).toLowerCase() : String(cond.contains);
      return hay.includes(needle);
    }
  }
  return true;
}

function matchesNumberFilter(actual, cond) {
  const num = Number(actual ?? 0);
  if (typeof cond === 'number') return num === cond;
  if (cond && typeof cond === 'object') {
    if (cond.gte !== undefined && num < cond.gte) return false;
    if (cond.lte !== undefined && num > cond.lte) return false;
    if (cond.gt !== undefined && num <= cond.gt) return false;
    if (cond.lt !== undefined && num >= cond.lt) return false;
    return true;
  }
  return true;
}

function matchesPropertyWhere(prop, where = {}) {
  if (!where) return true;
  if (where.deletedAt === null && prop.deletedAt !== null) return false;
  if (where.moderationStatus && prop.moderationStatus !== where.moderationStatus) return false;
  if (where.ownerId && prop.ownerId !== where.ownerId) return false;
  if (where.listingType && prop.listingType !== where.listingType) return false;
  if (where.city && !matchesStringFilter(prop.city, where.city)) return false;
  if (where.locality && !matchesStringFilter(prop.locality, where.locality)) return false;
  if (where.propertyCategory && !matchesStringFilter(prop.propertyCategory, where.propertyCategory)) return false;
  if (where.furnishingStatus && !matchesStringFilter(prop.furnishingStatus, where.furnishingStatus)) return false;
  if (where.priceInLakhs !== undefined && !matchesNumberFilter(prop.priceInLakhs, where.priceInLakhs)) return false;
  if (where.areaSqFt !== undefined && !matchesNumberFilter(prop.areaSqFt, where.areaSqFt)) return false;
  if (where.bedrooms !== undefined && !matchesNumberFilter(prop.bedrooms, where.bedrooms)) return false;
  if (where.bathrooms !== undefined && !matchesNumberFilter(prop.bathrooms, where.bathrooms)) return false;
  if (where.isVerified !== undefined && prop.isVerified !== where.isVerified) return false;
  if (where.isFeatured !== undefined && prop.isFeatured !== where.isFeatured) return false;
  if (where.isVaastuCompliant !== undefined && prop.isVaastuCompliant !== where.isVaastuCompliant) return false;
  if (where.id?.in && !where.id.in.includes(prop.id)) return false;
  if (Array.isArray(where.OR)) {
    const anyMatch = where.OR.some((clause) => {
      const key = Object.keys(clause)[0];
      return matchesStringFilter(prop[key], clause[key]);
    });
    if (!anyMatch) return false;
  }
  return true;
}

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

/**
 * Prisma-compatible in-process relational store for Phase 3 HTTP integration testing.
 */
function createPhase3RelationalStore() {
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
    notifications: [],
    propertyUnlocks: new Map(),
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
      copy.owner = tables.users.get(prop.ownerId) ? { ...tables.users.get(prop.ownerId) } : null;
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
        Array.from(tables.users.values()).filter((u) => (where?.deletedAt === null ? u.deletedAt === null : true)).length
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
          const matchRevoked = where.isRevoked !== undefined ? row.isRevoked === where.isRevoked : true;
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
      findMany: async ({ where, include, orderBy, take, cursor, skip } = {}) => {
        let list = Array.from(tables.properties.values()).filter((p) => matchesPropertyWhere(p, where));
        if (orderBy) {
          list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        }
        if (cursor?.id) {
          const idx = list.findIndex((p) => p.id === cursor.id);
          if (idx >= 0) {
            list = list.slice(idx + (skip || 0));
          } else {
            list = [];
          }
        }
        if (take !== undefined) {
          list = list.slice(0, take);
        }
        return list.map((p) => attachPropertyRelations(p, include));
      },
      count: async ({ where } = {}) =>
        Array.from(tables.properties.values()).filter((p) => matchesPropertyWhere(p, where)).length,
      update: async ({ where, data, include }) => {
        const row = tables.properties.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: nextDate() });
        return attachPropertyRelations(row, include);
      }
    },
    favorite: {
      findUnique: async ({ where }) => {
        const key = `${where.userId_propertyId.userId}:${where.userId_propertyId.propertyId}`;
        const row = tables.favorites.get(key);
        return row ? { ...row } : null;
      },
      findMany: async ({ where, include, orderBy } = {}) => {
        let list = Array.from(tables.favorites.values()).filter((f) => {
          if (where?.userId && f.userId !== where.userId) return false;
          if (where?.propertyId?.in && !where.propertyId.in.includes(f.propertyId)) return false;
          return true;
        });
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        return list.map((f) => ({
          ...f,
          property: include?.property
            ? attachPropertyRelations(tables.properties.get(f.propertyId), include.property.include)
            : undefined
        }));
      },
      create: async ({ data }) => {
        const key = `${data.userId}:${data.propertyId}`;
        const row = { ...data, createdAt: nextDate() };
        tables.favorites.set(key, row);
        return { ...row };
      },
      deleteMany: async ({ where }) => {
        let count = 0;
        for (const [k, f] of tables.favorites.entries()) {
          if (f.userId === where.userId && f.propertyId === where.propertyId) {
            tables.favorites.delete(k);
            count++;
          }
        }
        return { count };
      },
      count: async ({ where }) =>
        Array.from(tables.favorites.values()).filter((f) => (where?.userId ? f.userId === where.userId : true)).length
    },
    booking: {
      findFirst: async ({ where }) => {
        const found = Array.from(tables.bookings.values()).find(
          (b) =>
            (!where.propertyId || b.propertyId === where.propertyId) &&
            (!where.customerId || b.customerId === where.customerId) &&
            (!where.visitDate || b.visitDate === where.visitDate) &&
            (!where.timeSlot || b.timeSlot === where.timeSlot)
        );
        return found ? { ...found } : null;
      },
      findUnique: async ({ where }) => {
        const row = tables.bookings.get(where.id);
        return row ? { ...row } : null;
      },
      findMany: async ({ where, orderBy, take } = {}) => {
        let list = Array.from(tables.bookings.values()).filter((b) => {
          if (where?.customerId && b.customerId !== where.customerId) return false;
          if (where?.status && b.status !== where.status) return false;
          if (where?.propertyId?.in && !where.propertyId.in.includes(b.propertyId)) return false;
          return true;
        });
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        if (take !== undefined) list = list.slice(0, take);
        return list.map((b) => ({ ...b }));
      },
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const now = nextDate();
        const row = { id, ownerNote: null, createdAt: now, updatedAt: now, ...data };
        tables.bookings.set(id, row);
        return { ...row };
      },
      update: async ({ where, data }) => {
        const row = tables.bookings.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: nextDate() });
        return { ...row };
      },
      count: async ({ where } = {}) =>
        Array.from(tables.bookings.values()).filter((b) =>
          where?.customerId ? b.customerId === where.customerId : true
        ).length
    },
    propertyUnlock: {
      create: async ({ data }) => {
        const id = crypto.randomUUID();
        const row = { id, createdAt: nextDate(), ...data };
        const key = `${row.propertyId}:${row.buyerId}`;
        tables.propertyUnlocks.set(key, row);
        return { ...row };
      },
      findUnique: async ({ where }) => {
        const key = `${where.propertyId_buyerId.propertyId}:${where.propertyId_buyerId.buyerId}`;
        const row = tables.propertyUnlocks.get(key);
        return row ? { ...row } : null;
      },
      findMany: async ({ where, orderBy } = {}) => {
        let list = Array.from(tables.propertyUnlocks.values()).filter((u) => {
          if (where?.buyerId && u.buyerId !== where.buyerId) return false;
          if (where?.propertyId?.in && !where.propertyId.in.includes(u.propertyId)) return false;
          return true;
        });
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        return list.map((u) => ({ ...u }));
      },
      count: async ({ where } = {}) =>
        Array.from(tables.propertyUnlocks.values()).filter((u) =>
          where?.buyerId ? u.buyerId === where.buyerId : true
        ).length
    },
    notification: {
      create: async ({ data }) => {
        const row = { id: crypto.randomUUID(), isRead: false, createdAt: nextDate(), ...data };
        tables.notifications.push(row);
        return { ...row };
      },
      count: async ({ where } = {}) =>
        tables.notifications.filter(
          (n) =>
            (!where?.userId || n.userId === where.userId) &&
            (where?.isRead !== undefined ? n.isRead === where.isRead : true)
        ).length
    },
    auditLog: {
      create: async ({ data }) => {
        const row = { id: crypto.randomUUID(), createdAt: nextDate(), ...data };
        tables.auditLogs.push(row);
        return row;
      }
    }
  };
}

function requestJson(baseUrl, method, routePath, { body, token, headers = {} } = {}) {
  return new Promise((resolve, reject) => {
    const url = new URL(routePath, baseUrl);
    const payload = body !== undefined ? JSON.stringify(body) : null;
    const reqHeaders = {
      ...headers,
      ...(payload ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(payload) } : {}),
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
          resolve({ status: res.statusCode, headers: res.headers, body: json });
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
  assert.equal(reg.status, 201, `Register failed for ${email}: ${JSON.stringify(reg.body)}`);

  const otpCode = otpInbox.get(email.toLowerCase());
  assert.ok(otpCode, `OTP code not captured for ${email}`);

  const verify = await requestJson(baseUrl, 'POST', '/api/v1/auth/verify-otp', {
    body: { email, code: otpCode }
  });
  assert.equal(verify.status, 200, `Verify OTP failed for ${email}: ${JSON.stringify(verify.body)}`);

  const login = await requestJson(baseUrl, 'POST', '/api/v1/auth/login', {
    body: { email, password, expectedRole: role }
  });
  assert.equal(login.status, 200, `Login failed for ${email}: ${JSON.stringify(login.body)}`);

  return {
    user: login.body.user,
    accessToken: login.body.accessToken || login.body.tokens?.accessToken,
    refreshToken: login.body.refreshToken || login.body.tokens?.refreshToken
  };
}

test('Phase 3.1: Additive marketplace migration SQL contains zero destructive operations', () => {
  const migrationPath = path.join(
    __dirname,
    '..',
    'prisma',
    'migrations',
    '20261206020000_phase3_marketplace_integrity',
    'migration.sql'
  );
  assert.ok(fs.existsSync(migrationPath), 'Phase 3 migration file must exist');
  const sql = fs.readFileSync(migrationPath, 'utf8');
  assert.match(sql, /ADD COLUMN IF NOT EXISTS "price_inr"/i);
  assert.match(sql, /ADD COLUMN IF NOT EXISTS "property_id"/i);
  assert.match(sql, /CREATE UNIQUE INDEX IF NOT EXISTS/i);
  assert.doesNotMatch(sql, /\bDROP\s+TABLE\b/i);
  assert.doesNotMatch(sql, /\bTRUNCATE\b/i);
});

test('Phase 3.2 - 3.8: End-to-End Real Marketplace CRUD, Media Presign, Filters, Favorites, Bookings, Profile & Unlock Gate', async () => {
  const store = createPhase3RelationalStore();
  const otpInbox = new Map();
  const { app } = createApp({
    prisma: store,
    otpDispatcher: async ({ email, code }) => {
      otpInbox.set(String(email).toLowerCase(), code);
    },
    storageSigner: async ({ objectKey }) => `https://signed-r2.hmtestate.in/${objectKey}?sig=test`,
    rateLimitOverrides: { authMax: 100, otpMax: 100, apiMax: 500 }
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // Seed real authenticated users: Owner 1, Owner 2, Buyer 1, Buyer 2
    const owner1 = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Rajeshbhai Patel',
      email: 'rajesh.owner@hmtestate.in',
      phone: '+91 98250 11122',
      password: 'OwnerPass@2026',
      role: 'OWNER'
    });
    const owner2 = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Kiranbhai Shah',
      email: 'kiran.owner@hmtestate.in',
      phone: '+91 98250 33344',
      password: 'OwnerPass@2026',
      role: 'OWNER'
    });
    const buyer1 = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Aarav Mehta',
      email: 'aarav.buyer@hmtestate.in',
      phone: '+91 98790 55566',
      password: 'BuyerPass@2026',
      role: 'USER'
    });
    const buyer2 = await registerAndLogin(baseUrl, otpInbox, {
      fullName: 'Neha Desai',
      email: 'neha.buyer@hmtestate.in',
      phone: '+91 98790 77788',
      password: 'BuyerPass@2026',
      role: 'USER'
    });

    // --- TEST 2: S3 / R2 MEDIA PRE-SIGNING ---
    const buyerPresign = await requestJson(baseUrl, 'POST', '/api/v1/uploads/presign', {
      token: buyer1.accessToken,
      body: { mimeType: 'image/jpeg', sizeBytes: 250000, angleLabel: 'Front View' }
    });
    assert.equal(buyerPresign.status, 403, 'Buyers must not be allowed to presign property photos');

    const badMimePresign = await requestJson(baseUrl, 'POST', '/api/v1/uploads/presign', {
      token: owner1.accessToken,
      body: { mimeType: 'image/svg+xml', sizeBytes: 10000 }
    });
    assert.equal(badMimePresign.status, 400, 'SVG/non-raster MIME types must be rejected');

    const oversizedPresign = await requestJson(baseUrl, 'POST', '/api/v1/uploads/presign', {
      token: owner1.accessToken,
      body: { mimeType: 'image/jpeg', sizeBytes: 6 * 1024 * 1024 }
    });
    assert.equal(oversizedPresign.status, 400, 'Files over 5 MB must be rejected');

    const photoKeys = [];
    for (const angleLabel of ['Front Entrance', 'Interior View', 'Master Suite']) {
      const presign = await requestJson(baseUrl, 'POST', '/api/v1/uploads/presign', {
        token: owner1.accessToken,
        body: { mimeType: 'image/jpeg', sizeBytes: 320000, angleLabel }
      });
      assert.equal(presign.status, 200);
      assert.ok(presign.body.data.objectKey.startsWith(`properties/${owner1.user.id}/`));
      assert.ok(presign.body.data.uploadUrl.includes(presign.body.data.objectKey));
      assert.ok(presign.body.data.cdnUrl.includes(presign.body.data.objectKey));
      photoKeys.push({
        objectKey: presign.body.data.objectKey,
        angleLabel,
        mimeType: 'image/jpeg',
        sizeBytes: 320000
      });
    }

    // --- TEST 3: PROPERTY CRUD, REAL OWNER UUID, 0-BATH SHOP, PHOTO MINIMUMS & IDOR ---
    // 3a. City restriction (non-Himmatnagar rejected)
    const wrongCity = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner1.accessToken,
      body: {
        title: 'Ahmedabad Penthouse',
        propertyCategory: 'Shops',
        listingType: 'BUY',
        areaSqFt: 500,
        bedrooms: 0,
        bathrooms: 0,
        priceInr: 1850000,
        city: 'Ahmedabad',
        locality: 'Navrangpura',
        fullAddress: 'CG Road, Ahmedabad',
        pinCode: '380009',
        images: photoKeys.slice(0, 2)
      }
    });
    assert.equal(wrongCity.status, 400);

    // 3b. Residential Home with only 2 photos rejected (minimum 3)
    const homeTooFewPhotos = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner1.accessToken,
      body: {
        title: '3 BHK Bungalow in Mahavirnagar',
        propertyCategory: 'Residential homes',
        listingType: 'BUY',
        areaSqFt: 1850,
        bedrooms: 3,
        bathrooms: 3,
        priceInr: 6500000,
        locality: 'Mahavirnagar',
        fullAddress: 'Plot 14, Shantinagar Society, Mahavirnagar, Himmatnagar',
        pinCode: '383001',
        images: photoKeys.slice(0, 2)
      }
    });
    assert.equal(homeTooFewPhotos.status, 400);

    // 3c. Cross-owner media key spoofing rejected (403)
    const spoofedMedia = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner2.accessToken,
      body: {
        title: 'Spoofed Photo Shop',
        propertyCategory: 'Shops',
        listingType: 'RENT',
        areaSqFt: 350,
        bedrooms: 0,
        bathrooms: 0,
        priceInr: 18000,
        locality: 'Tower Chowk',
        fullAddress: 'Shop 5, Tower Chowk, Himmatnagar',
        pinCode: '383001',
        images: photoKeys.slice(0, 2)
      }
    });
    assert.equal(spoofedMedia.status, 403);
    assert.equal(spoofedMedia.body.code, 'FORBIDDEN_MEDIA_KEY');

    // 3d. Create valid Shop with 0 bathrooms & 2 camera photos (direct INR pricing)
    const shopRes = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner1.accessToken,
      body: {
        title: 'Corner Main Road Retail Shop',
        projectTitle: 'Tower Plaza',
        propertyCategory: 'Shops',
        listingType: 'RENT',
        description: 'Prime footfall shop with shutter',
        areaSqFt: 420,
        bedrooms: 0,
        bathrooms: 0,
        furnishingStatus: 'Unfurnished',
        priceInr: 16500,
        securityDepositInr: 50000,
        locality: 'Tower Chowk',
        fullAddress: 'Shop 12, Ground Floor, Tower Plaza, Himmatnagar',
        pinCode: '383001',
        isVaastuCompliant: true,
        images: photoKeys.slice(0, 2)
      }
    });
    assert.equal(shopRes.status, 201);
    const shopProp = shopRes.body.data;
    assert.equal(shopProp.ownerId, owner1.user.id);
    assert.equal(shopProp.bathrooms, 0);
    assert.equal(shopProp.priceInr, 16500);
    assert.equal(shopProp.images.length, 2);

    // 3e. Create 2 more properties (Residential Home + Commercial Office) for search & cursor pagination
    const homeRes = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner1.accessToken,
      body: {
        title: '3 BHK Vaastu Bungalow Mahavirnagar',
        projectTitle: 'Shantinagar Greens',
        propertyCategory: 'Residential homes',
        listingType: 'BUY',
        description: 'East facing bungalow with garden',
        areaSqFt: 2100,
        bedrooms: 3,
        bathrooms: 3,
        furnishingStatus: 'Semi-Furnished',
        priceInr: 7200000,
        locality: 'Mahavirnagar',
        fullAddress: 'Plot 21, Shantinagar Greens, Mahavirnagar, Himmatnagar',
        pinCode: '383001',
        isVaastuCompliant: true,
        images: photoKeys
      }
    });
    assert.equal(homeRes.status, 201);
    const homeProp = homeRes.body.data;

    const owner2Keys = [];
    for (const label of ['Office Lobby', 'Workstation', 'Cabin']) {
      const p = await requestJson(baseUrl, 'POST', '/api/v1/uploads/presign', {
        token: owner2.accessToken,
        body: { mimeType: 'image/webp', sizeBytes: 180000, angleLabel: label }
      });
      owner2Keys.push({
        objectKey: p.body.data.objectKey,
        angleLabel: label,
        mimeType: 'image/webp',
        sizeBytes: 180000
      });
    }
    const officeRes = await requestJson(baseUrl, 'POST', '/api/v1/properties', {
      token: owner2.accessToken,
      body: {
        title: 'Highway Touch Corporate Office',
        projectTitle: 'Motipura Business Hub',
        propertyCategory: 'Offices',
        listingType: 'BUY',
        description: 'NH-48 facing furnished office',
        areaSqFt: 1150,
        bedrooms: 0,
        bathrooms: 1,
        furnishingStatus: 'Fully Furnished',
        priceInr: 4500000,
        locality: 'Motipura',
        fullAddress: '302 Motipura Business Hub, NH-48, Himmatnagar',
        pinCode: '383001',
        isVaastuCompliant: false,
        images: owner2Keys
      }
    });
    assert.equal(officeRes.status, 201);
    const officeProp = officeRes.body.data;

    // 3f. IDOR check: Owner 2 tries to PATCH or DELETE Owner 1's property -> 403
    const idorPatch = await requestJson(baseUrl, 'PATCH', `/api/v1/properties/${homeProp.id}`, {
      token: owner2.accessToken,
      body: { priceInr: 100000 }
    });
    assert.equal(idorPatch.status, 403);

    const idorDelete = await requestJson(baseUrl, 'DELETE', `/api/v1/properties/${homeProp.id}`, {
      token: owner2.accessToken
    });
    assert.equal(idorDelete.status, 403);

    // Owner 1 updates own property successfully
    const validPatch = await requestJson(baseUrl, 'PATCH', `/api/v1/properties/${homeProp.id}`, {
      token: owner1.accessToken,
      body: { priceInr: 6900000, isNegotiable: false }
    });
    assert.equal(validPatch.status, 200);
    assert.equal(validPatch.body.data.priceInr, 6900000);
    assert.equal(validPatch.body.data.isNegotiable, false);

    // --- TEST 4: MULTI-FACET SEARCH, FILTERS & CURSOR PAGINATION (ZERO PII) ---
    const page1 = await requestJson(baseUrl, 'GET', '/api/v1/properties?sort=PRICE_LOW_HIGH&limit=2');
    assert.equal(page1.status, 200);
    assert.equal(page1.body.data.length, 2);
    assert.equal(page1.body.pagination.totalCount, 3);
    assert.equal(page1.body.pagination.hasMore, true);
    assert.ok(page1.body.pagination.nextCursor);
    // Verify ascending price & zero owner PII on public list
    assert.ok(page1.body.data[0].priceInr <= page1.body.data[1].priceInr);
    assert.equal(page1.body.data[0].ownerPhone, undefined);
    assert.equal(page1.body.data[0].ownerEmail, undefined);
    assert.equal(page1.body.data[0].fullAddress, `${shopProp.locality}, Himmatnagar`);

    const page2 = await requestJson(
      baseUrl,
      'GET',
      `/api/v1/properties?sort=PRICE_LOW_HIGH&limit=2&cursor=${page1.body.pagination.nextCursor}`
    );
    assert.equal(page2.status, 200);
    assert.equal(page2.body.data.length, 1);
    assert.equal(page2.body.pagination.hasMore, false);
    const seenIds = new Set([...page1.body.data.map((p) => p.id), ...page2.body.data.map((p) => p.id)]);
    assert.equal(seenIds.size, 3, 'Cursor pagination must yield all 3 unique records without duplicates');

    // Filter by Shop + 0 bathrooms + RENT
    const shopFilter = await requestJson(
      baseUrl,
      'GET',
      '/api/v1/properties?listingType=RENT&category=Shops&bathrooms=0'
    );
    assert.equal(shopFilter.status, 200);
    assert.equal(shopFilter.body.data.length, 1);
    assert.equal(shopFilter.body.data[0].id, shopProp.id);

    // Filter by BUY + locality=Mahavirnagar + minBudgetInr=5000000 + vaastuOnly=true
    const homeFilter = await requestJson(
      baseUrl,
      'GET',
      '/api/v1/properties?listingType=BUY&locality=Mahavirnagar&minBudgetInr=5000000&vaastuOnly=true'
    );
    assert.equal(homeFilter.status, 200);
    assert.equal(homeFilter.body.data.length, 1);
    assert.equal(homeFilter.body.data[0].id, homeProp.id);

    // Keyword query search
    const kwSearch = await requestJson(baseUrl, 'GET', '/api/v1/properties?query=Motipura');
    assert.equal(kwSearch.status, 200);
    assert.equal(kwSearch.body.data.length, 1);
    assert.equal(kwSearch.body.data[0].id, officeProp.id);

    // --- TEST 5: PERSISTENT FAVORITES ---
    const favAdd = await requestJson(baseUrl, 'POST', `/api/v1/favorites/${homeProp.id}`, {
      token: buyer1.accessToken
    });
    assert.equal(favAdd.status, 201);
    assert.equal(favAdd.body.data.saved, true);

    // Idempotent duplicate POST
    const favAddAgain = await requestJson(baseUrl, 'POST', `/api/v1/favorites/${homeProp.id}`, {
      token: buyer1.accessToken
    });
    assert.equal(favAddAgain.status, 200);

    const favList = await requestJson(baseUrl, 'GET', '/api/v1/favorites', {
      token: buyer1.accessToken
    });
    assert.equal(favList.status, 200);
    assert.equal(favList.body.count, 1);
    assert.equal(favList.body.data[0].id, homeProp.id);
    assert.equal(favList.body.data[0].isSaved, true);

    // Property list reflects isSaved=true for authenticated buyer1
    const buyerProps = await requestJson(baseUrl, 'GET', `/api/v1/properties/${homeProp.id}`, {
      token: buyer1.accessToken
    });
    assert.equal(buyerProps.status, 200);
    assert.equal(buyerProps.body.data.isSaved, true);
    assert.equal(buyerProps.body.data.isUnlocked, false);
    assert.equal(buyerProps.body.data.ownerPhone, undefined);

    const favRemove = await requestJson(baseUrl, 'DELETE', `/api/v1/favorites/${homeProp.id}`, {
      token: buyer1.accessToken
    });
    assert.equal(favRemove.status, 200);
    assert.equal(favRemove.body.data.saved, false);

    // --- TEST 6: SITE VISIT BOOKINGS, DUPLICATE 409, STATE MACHINE & IDOR ---
    // Self-booking blocked
    const selfBook = await requestJson(baseUrl, 'POST', '/api/v1/bookings', {
      token: owner1.accessToken,
      body: {
        propertyId: homeProp.id,
        visitDate: '2026-12-20',
        timeSlot: '11:00 AM - 12:00 PM'
      }
    });
    assert.equal(selfBook.status, 400);

    // Buyer 1 schedules visit
    const bookRes = await requestJson(baseUrl, 'POST', '/api/v1/bookings', {
      token: buyer1.accessToken,
      body: {
        propertyId: homeProp.id,
        visitDate: '2026-12-20',
        timeSlot: '11:00 AM - 12:00 PM',
        visitMode: 'In-Person Guided Visit',
        customerMessage: 'Coming with family'
      }
    });
    assert.equal(bookRes.status, 201);
    const booking = bookRes.body.data;
    assert.equal(booking.propertyId, homeProp.id);
    assert.equal(booking.customerId, buyer1.user.id);
    assert.equal(booking.status, 'Pending');

    // Duplicate slot rejected with 409
    const dupBook = await requestJson(baseUrl, 'POST', '/api/v1/bookings', {
      token: buyer1.accessToken,
      body: {
        propertyId: homeProp.id,
        visitDate: '2026-12-20',
        timeSlot: '11:00 AM - 12:00 PM'
      }
    });
    assert.equal(dupBook.status, 409);

    // Scoped GET: owner1 sees booking; owner2 sees 0; buyer1 sees 1
    const owner1Bookings = await requestJson(baseUrl, 'GET', '/api/v1/bookings?scope=owner', {
      token: owner1.accessToken
    });
    assert.equal(owner1Bookings.status, 200);
    assert.equal(owner1Bookings.body.count, 1);

    const owner2Bookings = await requestJson(baseUrl, 'GET', '/api/v1/bookings?scope=owner', {
      token: owner2.accessToken
    });
    assert.equal(owner2Bookings.status, 200);
    assert.equal(owner2Bookings.body.count, 0);

    // Buyer 2 (unrelated) tries to mutate Buyer 1's booking -> 403 IDOR
    const idorBooking = await requestJson(baseUrl, 'PATCH', `/api/v1/bookings/${booking.id}/status`, {
      token: buyer2.accessToken,
      body: { status: 'Cancelled' }
    });
    assert.equal(idorBooking.status, 403);

    // Buyer 1 cannot self-confirm -> 403
    const buyerSelfConfirm = await requestJson(baseUrl, 'PATCH', `/api/v1/bookings/${booking.id}/status`, {
      token: buyer1.accessToken,
      body: { status: 'Confirmed' }
    });
    assert.equal(buyerSelfConfirm.status, 403);

    // Owner 1 confirms & then completes visit
    const ownerConfirm = await requestJson(baseUrl, 'PATCH', `/api/v1/bookings/${booking.id}/status`, {
      token: owner1.accessToken,
      body: { status: 'Confirmed', ownerNote: 'Gate code 4021' }
    });
    assert.equal(ownerConfirm.status, 200);
    assert.equal(ownerConfirm.body.data.status, 'Confirmed');
    assert.equal(ownerConfirm.body.data.ownerNote, 'Gate code 4021');

    const ownerComplete = await requestJson(baseUrl, 'PATCH', `/api/v1/bookings/${booking.id}/status`, {
      token: owner1.accessToken,
      body: { status: 'Completed' }
    });
    assert.equal(ownerComplete.status, 200);
    assert.equal(ownerComplete.body.data.status, 'Completed');

    // Terminal state rejects further modification (409)
    const afterTerminal = await requestJson(baseUrl, 'PATCH', `/api/v1/bookings/${booking.id}/status`, {
      token: buyer1.accessToken,
      body: { status: 'Cancelled' }
    });
    assert.equal(afterTerminal.status, 409);

    // --- TEST 7: CONTACT UNLOCK GATE (402 -> UNLOCKED DECRYPTED PHONE + /api/v1/unlocks) ---
    const lockedContact = await requestJson(baseUrl, 'GET', `/api/v1/properties/${homeProp.id}/contact`, {
      token: buyer1.accessToken
    });
    assert.equal(lockedContact.status, 402);
    assert.equal(lockedContact.body.code, 'CONTACT_UNLOCK_REQUIRED');

    // Simulate verified payment unlock record written to property_unlocks
    await store.propertyUnlock.create({
      data: {
        propertyId: homeProp.id,
        buyerId: buyer1.user.id,
        propertyTitle: homeProp.title,
        locality: homeProp.locality,
        ownerName: owner1.user.fullName,
        ownerPhone: '',
        buyerName: buyer1.user.fullName,
        buyerEmail: buyer1.user.email,
        buyerPhone: '',
        amountPaidInr: 89,
        paymentMode: 'RAZORPAY',
        transactionId: 'pay_test_unlock_001'
      }
    });

    const unlockedContact = await requestJson(baseUrl, 'GET', `/api/v1/properties/${homeProp.id}/contact`, {
      token: buyer1.accessToken
    });
    assert.equal(unlockedContact.status, 200);
    assert.equal(unlockedContact.body.data.ownerPhone, '+91 98250 11122');
    assert.equal(
      unlockedContact.body.data.fullAddress,
      'Plot 21, Shantinagar Greens, Mahavirnagar, Himmatnagar'
    );

    const unlocksHistory = await requestJson(baseUrl, 'GET', '/api/v1/unlocks', {
      token: buyer1.accessToken
    });
    assert.equal(unlocksHistory.status, 200);
    assert.equal(unlocksHistory.body.count, 1);
    assert.equal(unlocksHistory.body.data[0].propertyId, homeProp.id);
    assert.equal(unlocksHistory.body.data[0].ownerPhone, '+91 98250 11122');

    // --- TEST 8: PROFILE PERSISTENCE, MASS-ASSIGNMENT BLOCK & PASSWORD-VERIFIED SOFT DELETE ---
    const profileGet = await requestJson(baseUrl, 'GET', '/api/v1/profile', {
      token: buyer1.accessToken
    });
    assert.equal(profileGet.status, 200);
    assert.equal(profileGet.body.data.email, 'aarav.buyer@hmtestate.in');
    assert.equal(profileGet.body.data.stats.bookingsCount, 1);
    assert.equal(profileGet.body.data.stats.unlocksCount, 1);
    assert.equal(profileGet.body.data.passwordHash, undefined);

    // Block mass assignment of role / accountStatus
    const massAssign = await requestJson(baseUrl, 'PATCH', '/api/v1/profile', {
      token: buyer1.accessToken,
      body: { fullName: 'Hacker', role: 'ADMIN', accountStatus: 'ACTIVE' }
    });
    assert.equal(massAssign.status, 403);
    assert.equal(massAssign.body.code, 'FORBIDDEN_FIELD_MODIFICATION');

    // Valid profile update encrypts new phone with AES-256-GCM
    const profilePatch = await requestJson(baseUrl, 'PATCH', '/api/v1/profile', {
      token: buyer1.accessToken,
      body: { fullName: 'Aarav K. Mehta', phone: '+91 98790 99900', cityPreference: 'Himmatnagar' }
    });
    assert.equal(profilePatch.status, 200);
    assert.equal(profilePatch.body.data.fullName, 'Aarav K. Mehta');
    assert.equal(profilePatch.body.data.phone, '+91 98790 99900');
    const rawUserRow = store._tables.users.get(buyer1.user.id);
    assert.notEqual(rawUserRow.phoneEncrypted, '+91 98790 99900');
    assert.equal(decryptField(rawUserRow.phoneEncrypted), '+91 98790 99900');

    // Soft delete property by owner1 removes it from public search
    const ownerDelete = await requestJson(baseUrl, 'DELETE', `/api/v1/properties/${shopProp.id}`, {
      token: owner1.accessToken
    });
    assert.equal(ownerDelete.status, 200);
    const afterDeleteSearch = await requestJson(baseUrl, 'GET', '/api/v1/properties');
    assert.equal(afterDeleteSearch.body.pagination.totalCount, 2);

    // Profile soft-delete rejects wrong password (401), accepts right password (200) & revokes tokens
    const badDelProfile = await requestJson(baseUrl, 'DELETE', '/api/v1/profile', {
      token: buyer2.accessToken,
      body: { currentPassword: 'WrongPassword!1' }
    });
    assert.equal(badDelProfile.status, 401);

    const goodDelProfile = await requestJson(baseUrl, 'DELETE', '/api/v1/profile', {
      token: buyer2.accessToken,
      body: { currentPassword: 'BuyerPass@2026' }
    });
    assert.equal(goodDelProfile.status, 200);
    assert.equal(goodDelProfile.body.deleted, true);

    // Subsequent authenticated request with soft-deleted account token is rejected with 401
    const deletedProfileRetry = await requestJson(baseUrl, 'GET', '/api/v1/profile', {
      token: buyer2.accessToken
    });
    assert.equal(deletedProfileRetry.status, 401);

    const buyer2Tokens = Array.from(store._tables.refreshTokens.values()).filter(
      (rt) => rt.userId === buyer2.user.id
    );
    assert.ok(buyer2Tokens.length >= 1 && buyer2Tokens.every((rt) => rt.isRevoked === true));
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
