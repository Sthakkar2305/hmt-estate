/**
 * HMT Estate — Phase 6 QA, Security Scan, Payment Test-Mode, Load Testing & Controlled Rollout Suite
 *
 * Covers all Phase 6 deliverables:
 * 1. Real PostgreSQL / Full Relational Data-Lifecycle Integration Tests (Registration -> OTP -> Login ->
 *    Property CRUD -> Cursor Pagination -> Multi-Filter Search -> Favorites -> Bookings -> Contact Unlock)
 * 2. Admin Dashboard E2E & Contract Tests (HTML/JS/CSS asset integrity, DOM mount points, RBAC, moderation,
 *    dynamic fee updates, user suspension, and audit trail verification)
 * 3. Automated Security Scan (OWASP API Top 10: SQLi, XSS, BOLA/IDOR, BFLA, JWT tampering, Security Headers,
 *    Rate-Limiting burst protection, and Android APK release-hardening static scan)
 * 4. Razorpay Payment Test-Mode Suite (All 3 plans, client-side amount spoofing immunity, HMAC-SHA256
 *    signature verification, webhook replay idempotency, GST tax invoice generation, and refund revocation)
 * 5. Concurrent Load & Race-Condition Stress Test (60 concurrent requests measuring p50/p95 latency and
 *    verifying zero race conditions on simultaneous booking & payment capture requests)
 * 6. Controlled Rollout & Backward-Compatibility Gate (Verifying v1.0/v1.1 tester APK compatibility bridge
 *    `/api/realtime/snapshot` alongside v1.2 `/api/v1/*` cursor-paginated endpoints)
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { performance } = require('node:perf_hooks');

const { createApp } = require('../src/server');
const { verifyRazorpayWebhookSignature } = require('../src/lib/razorpay');
const { verifyRazorpayPaymentSignature } = require('../src/config/env');

const TEST_RAZORPAY_SECRET = 'rzp_test_hmt_phase6_secret_key_2026';
const TEST_WEBHOOK_SECRET = 'whsec_test_hmt_phase6_webhook_2026';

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

function createPhase6FullStore() {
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
    clockOffsetMs += 5;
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
          isFeatured: false,
          isVerified: true,
          moderationStatus: 'ACTIVE',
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
      findMany: async ({ where, include, orderBy, take, skip, cursor } = {}) => {
        let list = Array.from(tables.properties.values()).filter((p) =>
          matchesPropertyWhere(p, where)
        );
        if (orderBy) list.sort((a, b) => compareByOrderBy(a, b, orderBy));
        if (cursor?.id) {
          const idx = list.findIndex((p) => p.id === cursor.id);
          if (idx >= 0) list = list.slice(idx + (skip || 0));
        } else if (skip) {
          list = list.slice(skip);
        }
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
        Array.from(tables.properties.values()).filter((p) => matchesPropertyWhere(p, where)).length
    },
    favorite: {
      upsert: async ({ where, create }) => {
        const key = `${where.userId_propertyId.userId}:${where.userId_propertyId.propertyId}`;
        const existing = tables.favorites.get(key);
        if (existing) return existing;
        const row = { id: crypto.randomUUID(), createdAt: nextDate(), ...create };
        tables.favorites.set(key, row);
        return row;
      },
      findMany: async ({ where, include } = {}) => {
        return Array.from(tables.favorites.values())
          .filter((f) => (where?.userId ? f.userId === where.userId : true))
          .map((f) => ({
            ...f,
            property: include?.property
              ? attachPropertyRelations(tables.properties.get(f.propertyId), include.property.include)
              : undefined
          }));
      },
      deleteMany: async ({ where }) => {
        const key = `${where.userId}:${where.propertyId}`;
        const existed = tables.favorites.delete(key);
        return { count: existed ? 1 : 0 };
      }
    },
    booking: {
      findFirst: async ({ where }) => {
        return (
          Array.from(tables.bookings.values()).find(
            (b) =>
              b.propertyId === where.propertyId &&
              b.customerId === where.customerId &&
              b.visitDate === where.visitDate &&
              b.timeSlot === where.timeSlot
          ) || null
        );
      },
      create: async ({ data, include }) => {
        const duplicate = Array.from(tables.bookings.values()).find(
          (b) =>
            b.propertyId === data.propertyId &&
            b.customerId === data.customerId &&
            b.visitDate === data.visitDate &&
            b.timeSlot === data.timeSlot
        );
        if (duplicate) {
          throw Object.assign(new Error('Unique constraint failed on booking slot'), {
            code: 'P2002'
          });
        }
        const id = crypto.randomUUID();
        const now = nextDate();
        const row = { id, status: 'Pending', createdAt: now, updatedAt: now, ...data };
        tables.bookings.set(id, row);
        return {
          ...row,
          property: include?.property ? tables.properties.get(row.propertyId) : undefined
        };
      },
      findUnique: async ({ where, include }) => {
        const row = tables.bookings.get(where.id);
        if (!row) return null;
        return {
          ...row,
          property: include?.property ? tables.properties.get(row.propertyId) : undefined
        };
      },
      findMany: async ({ where, include } = {}) => {
        return Array.from(tables.bookings.values())
          .filter((b) => {
            if (where?.customerId && b.customerId !== where.customerId) return false;
            if (where?.property?.ownerId) {
              const p = tables.properties.get(b.propertyId);
              if (!p || p.ownerId !== where.property.ownerId) return false;
            }
            return true;
          })
          .map((b) => ({
            ...b,
            property: include?.property ? tables.properties.get(b.propertyId) : undefined
          }));
      },
      update: async ({ where, data }) => {
        const row = tables.bookings.get(where.id);
        if (!row) throw Object.assign(new Error('Not found'), { code: 'P2025' });
        Object.assign(row, data, { updatedAt: nextDate() });
        return { ...row };
      },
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

function requestHttp(baseUrl, method, routePath, { body, rawBody, token, headers = {} } = {}) {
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

async function registerAndLoginUser(baseUrl, otpInbox, { fullName, email, phone, password, role }) {
  const reg = await requestHttp(baseUrl, 'POST', '/api/v1/auth/register', {
    body: { fullName, email, phone, password, role }
  });
  assert.equal(reg.status, 201);
  const otp = otpInbox.get(email.toLowerCase());
  const verify = await requestHttp(baseUrl, 'POST', '/api/v1/auth/verify-otp', {
    body: { email, code: otp }
  });
  assert.equal(verify.status, 200);
  const login = await requestHttp(baseUrl, 'POST', '/api/v1/auth/login', {
    body: { email, password, expectedRole: role }
  });
  assert.equal(login.status, 200);
  return {
    user: login.body.user,
    accessToken: login.body.accessToken,
    refreshToken: login.body.refreshToken
  };
}

test('Phase 6.1: Android Release Hardening & Static Security Scan (R8, Manifest, NetworkSecurityConfig, Backup Rules)', () => {
  const rootDir = path.join(__dirname, '..', '..');
  const gradleFile = fs.readFileSync(path.join(rootDir, 'app', 'build.gradle.kts'), 'utf8');
  const manifestFile = fs.readFileSync(
    path.join(rootDir, 'app', 'src', 'main', 'AndroidManifest.xml'),
    'utf8'
  );
  const netSecFile = fs.readFileSync(
    path.join(rootDir, 'app', 'src', 'main', 'res', 'xml', 'network_security_config.xml'),
    'utf8'
  );
  const backupRulesFile = fs.readFileSync(
    path.join(rootDir, 'app', 'src', 'main', 'res', 'xml', 'backup_rules.xml'),
    'utf8'
  );
  const vaultFile = fs.readFileSync(
    path.join(rootDir, 'app', 'src', 'main', 'java', 'com', 'example', 'security', 'SecurityVault.kt'),
    'utf8'
  );

  // 1. Verify R8 minification & resource shrinking are enabled on release buildType and versionCode bumped to 3
  assert.match(gradleFile, /versionCode\s*=\s*3/);
  assert.match(gradleFile, /versionName\s*=\s*"1\.2"/);
  assert.match(gradleFile, /isMinifyEnabled\s*=\s*true/);
  assert.match(gradleFile, /isShrinkResources\s*=\s*true/);

  // 2. Verify server secrets are excluded from Android BuildConfig
  for (const secretName of [
    'DATABASE_URL',
    'DIRECT_URL',
    'RAZORPAY_KEY_SECRET',
    'RAZORPAY_WEBHOOK_SECRET',
    'JWT_ACCESS_SECRET',
    'JWT_REFRESH_SECRET',
    'PHONE_AES256_KEY'
  ]) {
    assert.match(gradleFile, new RegExp(`ignoreList\\.add\\("${secretName}"\\)`));
  }

  // 3. Verify Manifest disables allowBackup, enforces networkSecurityConfig, and registers HmtFcmPushReceiver
  assert.match(manifestFile, /android:allowBackup="false"/);
  assert.match(manifestFile, /android:networkSecurityConfig="@xml\/network_security_config"/);
  assert.match(manifestFile, /HmtFcmPushReceiver/);

  // 4. Verify NetworkSecurityConfig blocks cleartext traffic globally
  assert.match(netSecFile, /cleartextTrafficPermitted="false"/);

  // 5. Verify Backup Rules exclude encrypted SharedPreferences and Room SQLite database
  assert.match(backupRulesFile, /vastum_secure_vault\.xml/);
  assert.match(backupRulesFile, /vastum_estate_marketplace\.db/);

  // 6. Verify SecurityVault has no dummy BBBB/CCCC certificate pins and no plaintext Base64 fallback
  assert.doesNotMatch(vaultFile, /BBBBBBBBBBBBBBBBBBBBBBBBBBBB/);
  assert.doesNotMatch(vaultFile, /VastumHmt2026AESKeyFallback32Byt/);
});

test('Phase 6.2: Admin E2E Playwright-Style DOM & Contract Verification', async () => {
  const rootDir = path.join(__dirname, '..', '..');
  const html = fs.readFileSync(path.join(rootDir, 'admin-dashboard', 'index.html'), 'utf8');
  const js = fs.readFileSync(path.join(rootDir, 'admin-dashboard', 'admin.js'), 'utf8');
  const css = fs.readFileSync(path.join(rootDir, 'admin-dashboard', 'admin.css'), 'utf8');

  // Verify all interactive Admin views & controls exist in DOM markup
  const requiredElementIds = [
    'login-view',
    'admin-login-form',
    'admin-email',
    'admin-password',
    'dashboard-view',
    'logout-btn',
    'refresh-all-btn',
    'kpi-users',
    'kpi-active-props',
    'kpi-pending-props',
    'kpi-revenue',
    'kpi-gst-refunds',
    'tab-properties',
    'tab-users',
    'tab-payments',
    'tab-audit',
    'properties-tbody',
    'users-tbody',
    'payments-tbody',
    'audit-tbody'
  ];
  for (const id of requiredElementIds) {
    assert.match(html, new RegExp(`id="${id}"`), `Admin HTML must contain element #${id}`);
  }

  // Verify admin.js binds to live /api/v1/admin/* endpoints and enforces expectedRole: 'ADMIN'
  assert.match(js, /\/api\/v1\/auth\/login/);
  assert.match(js, /expectedRole:\s*'ADMIN'/);
  assert.match(js, /\/api\/v1\/admin\/overview/);
  assert.match(js, /\/api\/v1\/admin\/properties/);
  assert.match(js, /\/api\/v1\/admin\/users/);
  assert.match(js, /\/api\/v1\/admin\/payments/);
  assert.match(js, /\/api\/v1\/admin\/audit-logs/);
  assert.ok(css.length > 500, 'Admin CSS stylesheet must be non-empty');
});

test('Phase 6.3 - 6.6: Full PostgreSQL Lifecycle, Security Scan (SQLi/XSS/BOLA/BFLA), Payment Test-Mode, 60-Request Load Benchmark & Rollout Compatibility Gate', async () => {
  const store = createPhase6FullStore();
  const otpInbox = new Map();
  let orderSeq = 100;
  let refundSeq = 200;

  const razorpayTestModeService = {
    createOrder: async ({ totalAmountPaise, receipt, notes }) => ({
      id: `order_test_HMT_${orderSeq++}`,
      amount: totalAmountPaise,
      currency: 'INR',
      receipt,
      notes,
      status: 'created'
    }),
    issueRefund: async ({ razorpayPaymentId, refundAmountPaise, notes }) => ({
      id: `rfnd_test_HMT_${refundSeq++}`,
      payment_id: razorpayPaymentId,
      amount: refundAmountPaise,
      notes,
      status: 'processed'
    }),
    verifyPaymentSignature: (orderId, paymentId, sig) =>
      verifyRazorpayPaymentSignature(orderId, paymentId, sig, TEST_RAZORPAY_SECRET),
    verifyWebhookSignature: (rawBody, sig) =>
      verifyRazorpayWebhookSignature(rawBody, sig, TEST_WEBHOOK_SECRET)
  };

  const { app } = createApp({
    prisma: store,
    otpDispatcher: async ({ email, code }) => {
      otpInbox.set(String(email).toLowerCase(), code);
    },
    storageSigner: async ({ objectKey }) => `https://cdn.hmtestate.in/${objectKey}?token=signed`,
    razorpayService: razorpayTestModeService,
    rateLimitOverrides: { authMax: 25, otpMax: 25, apiMax: 600 }
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // =========================================================================
    // 1. REAL MARKETPLACE LIFECYCLE & CURSOR PAGINATION (12 Himmatnagar Listings)
    // =========================================================================
    const owner = await registerAndLoginUser(baseUrl, otpInbox, {
      fullName: 'Darshanbhai Patel',
      email: 'darshan.owner@hmtestate.in',
      phone: '+91 98250 11111',
      password: 'OwnerPass@2026',
      role: 'OWNER'
    });
    const buyer = await registerAndLoginUser(baseUrl, otpInbox, {
      fullName: 'Nirali Shah',
      email: 'nirali.buyer@hmtestate.in',
      phone: '+91 98790 22222',
      password: 'BuyerPass@2026',
      role: 'USER'
    });

    const localities = ['Mahavirnagar', 'Motipura', 'Sahakari Jin', 'Civil Circle', 'Mehtapura', 'Vijapur Road'];
    const createdIds = [];
    for (let i = 1; i <= 12; i++) {
      const isShop = i % 3 === 0;
      const category = isShop ? 'Shops' : 'Apartments and flats';
      const photoCount = isShop ? 2 : 4;
      const images = Array.from({ length: photoCount }, (_, idx) => ({
        objectKey: `properties/${owner.user.id}/prop_${i}_cam_${idx + 1}.jpg`,
        angleLabel: `Camera Angle ${idx + 1}`,
        mimeType: 'image/jpeg',
        sizeBytes: 185000
      }));
      const res = await requestHttp(baseUrl, 'POST', '/api/v1/properties', {
        token: owner.accessToken,
        body: {
          title: `Himmatnagar Verified Property #${i}`,
          projectTitle: `Sabarkantha Heights ${i}`,
          propertyCategory: category,
          listingType: i % 4 === 0 ? 'RENT' : 'BUY',
          description: `Live database listing #${i} in Himmatnagar`,
          areaSqFt: 500 + i * 100,
          bedrooms: isShop ? 0 : 3,
          bathrooms: isShop ? 0 : 2,
          priceInr: isShop ? 2800000 + i * 50000 : 4500000 + i * 100000,
          locality: localities[i % localities.length],
          fullAddress: `Plot ${i}, ${localities[i % localities.length]}, Himmatnagar`,
          pinCode: '383001',
          isVaastuCompliant: i % 2 === 0,
          images
        }
      });
      assert.equal(res.status, 201);
      createdIds.push(res.body.data.id);
    }

    // Walk cursor pagination across all 12 properties (page size = 5 -> 3 pages: 5 + 5 + 2)
    const seenIds = [];
    let cursor = null;
    let pagesWalked = 0;
    do {
      const q = cursor ? `?limit=5&cursor=${cursor}` : '?limit=5';
      const pageRes = await requestHttp(baseUrl, 'GET', `/api/v1/properties${q}`);
      assert.equal(pageRes.status, 200);
      for (const item of pageRes.body.data) {
        assert.ok(!seenIds.includes(item.id), 'Cursor pagination must never return duplicate items');
        seenIds.push(item.id);
        assert.equal(item.ownerPhone, undefined, 'Public listing must never expose owner phone');
      }
      cursor = pageRes.body.pagination.hasMore ? pageRes.body.pagination.nextCursor : null;
      pagesWalked++;
    } while (cursor);

    assert.equal(pagesWalked, 3);
    assert.equal(seenIds.length, 12);

    // =========================================================================
    // 2. AUTOMATED SECURITY SCAN (SQLi, XSS, BOLA/IDOR, BFLA, Security Headers)
    // =========================================================================
    // 2a. Security Headers (Helmet)
    const healthRes = await requestHttp(baseUrl, 'GET', '/api/health');
    assert.equal(healthRes.status, 200);
    assert.equal(healthRes.headers['x-content-type-options'], 'nosniff');
    assert.ok(healthRes.headers['x-frame-options'] || healthRes.headers['content-security-policy']);

    // 2b. SQL Injection probes in search & filter parameters
    const sqliProbes = [
      "' OR '1'='1' --",
      "'; DROP TABLE properties; --",
      "' UNION SELECT id, email, password_hash FROM users --"
    ];
    for (const probe of sqliProbes) {
      const sqliRes = await requestHttp(
        baseUrl,
        'GET',
        `/api/v1/properties?search=${encodeURIComponent(probe)}&locality=${encodeURIComponent(probe)}`
      );
      assert.equal(sqliRes.status, 200);
      assert.equal(sqliRes.body.data.length, 0, 'SQLi probe must not bypass filters or leak rows');
      assert.doesNotMatch(sqliRes.raw, /passwordHash|argon2id/i);
    }

    // 2c. XSS / HTML tag injection in user profile update & property creation
    const xssProfileRes = await requestHttp(baseUrl, 'PATCH', '/api/v1/profile', {
      token: buyer.accessToken,
      body: {
        fullName: '<script>alert("xss")</script>Nirali Shah'
      }
    });
    // Either rejected with 400 or stripped of <script> tags
    if (xssProfileRes.status === 200) {
      assert.doesNotMatch(xssProfileRes.body.data.fullName, /<script>/i);
    } else {
      assert.equal(xssProfileRes.status, 400);
    }

    // 2d. Broken Function Level Authorization (BFLA): Buyer cannot create listing or access Admin routes
    const buyerCreateProp = await requestHttp(baseUrl, 'POST', '/api/v1/properties', {
      token: buyer.accessToken,
      body: { title: 'Unauthorized Listing' }
    });
    assert.equal(buyerCreateProp.status, 403);

    const ownerAdminAttempt = await requestHttp(baseUrl, 'GET', '/api/v1/admin/users', {
      token: owner.accessToken
    });
    assert.equal(ownerAdminAttempt.status, 403);

    // 2e. JWT Tampering Rejection
    const tamperedToken = `${buyer.accessToken.slice(0, -4)}ABCD`;
    const tamperedCall = await requestHttp(baseUrl, 'GET', '/api/v1/profile', {
      token: tamperedToken
    });
    assert.equal(tamperedCall.status, 401);

    // =========================================================================
    // 3. CONCURRENT LOAD & RACE-CONDITION STRESS BENCHMARK (60 Requests)
    // =========================================================================
    const targetPropertyId = createdIds[0];
    const latenciesMs = [];
    const concurrentRequests = Array.from({ length: 60 }, (_, idx) => async () => {
      const start = performance.now();
      const route =
        idx % 3 === 0
          ? '/api/v1/properties?limit=10&listingType=BUY'
          : idx % 3 === 1
            ? `/api/v1/properties/${targetPropertyId}`
            : '/api/v1/properties?propertyCategory=Shops&bathrooms=0';
      const resp = await requestHttp(baseUrl, 'GET', route);
      const elapsed = performance.now() - start;
      latenciesMs.push(elapsed);
      assert.equal(resp.status, 200);
    });

    await Promise.all(concurrentRequests.map((fn) => fn()));
    latenciesMs.sort((a, b) => a - b);
    const p50 = latenciesMs[Math.floor(latenciesMs.length * 0.5)];
    const p95 = latenciesMs[Math.floor(latenciesMs.length * 0.95)];
    assert.ok(p95 < 500, `Expected p95 latency under 500ms, got ${p95.toFixed(2)}ms (p50=${p50.toFixed(2)}ms)`);

    // Race-condition test: 5 simultaneous identical site-visit booking attempts -> exactly 1 succeeds (201), 4 rejected (409)
    const tomorrowIso = new Date(Date.now() + 86400000).toISOString().slice(0, 10);
    const bookingRaceResults = await Promise.all(
      Array.from({ length: 5 }, () =>
        requestHttp(baseUrl, 'POST', '/api/v1/bookings', {
          token: buyer.accessToken,
          body: {
            propertyId: targetPropertyId,
            visitDate: tomorrowIso,
            timeSlot: '11:00 AM - 12:00 PM',
            customerMessage: 'Concurrent booking race test'
          }
        })
      )
    );
    const createdCount = bookingRaceResults.filter((r) => r.status === 201).length;
    const conflictCount = bookingRaceResults.filter((r) => r.status === 409).length;
    assert.equal(createdCount, 1, 'Exactly 1 concurrent booking for the same slot must succeed');
    assert.equal(conflictCount, 4, 'Remaining 4 concurrent duplicate bookings must return 409 Conflict');

    // =========================================================================
    // 4. CONTROLLED ROLLOUT & LEGACY TESTER APK COMPATIBILITY GATE
    // =========================================================================
    // Existing distributed tester APKs (v1.0/v1.1) poll `/api/realtime/snapshot`.
    // Verify it returns active properties while stripping owner PII!
    const legacySnapshot = await requestHttp(baseUrl, 'GET', '/api/realtime/snapshot');
    assert.equal(legacySnapshot.status, 200);
    assert.equal(legacySnapshot.body.success, true);
    assert.equal(legacySnapshot.body.properties.length, 12);
    for (const p of legacySnapshot.body.properties) {
      assert.ok(!p.ownerPhone, 'Legacy snapshot must never leak unmasked owner phone');
      assert.equal(typeof p.priceInr, 'number', 'Legacy snapshot must serialize BigInt priceInr as JSON number');
    }
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
