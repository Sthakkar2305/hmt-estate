/**
 * HMT Estate (Himmatnagar, Sabarkantha Edition) — Real-Time Prisma PostgreSQL API
 * Phase 1 & Phase 2 Hardened:
 * - Helmet security headers + strict CORS allowlist + tiered rate limiting
 * - /api/v1/auth/* (Argon2id, OTP, password reset, rotating refresh tokens, RBAC, ownership)
 * - Centralized Zod validation & PII-free structured error handling
 * - Safe health check with live PostgreSQL latency verification
 * - Backward-compatible redacted legacy /api/realtime/* routes for existing tester APKs
 */
const express = require('express');
const cors = require('cors');
const crypto = require('crypto');
const { env, safeTimingEqual } = require('./config/env');
const { logger } = require('./lib/logger');
const { errorHandler } = require('./lib/errors');
const { createSecurityHeaders, createRateLimiters } = require('./middleware/security');
const path = require('path');
const { createAuthMiddleware } = require('./middleware/auth');
const { createMediaStorageService } = require('./lib/storage');
const { createRazorpayService } = require('./lib/razorpay');
const { createAuthRouter } = require('./routes/auth.routes');
const { createUploadsRouter } = require('./routes/uploads.routes');
const { createPropertiesRouter } = require('./routes/properties.routes');
const { createFavoritesRouter } = require('./routes/favorites.routes');
const { createBookingsRouter } = require('./routes/bookings.routes');
const { createProfileRouter, createUnlocksRouter } = require('./routes/profile.routes');
const { createPaymentsRouter, createInvoicesRouter } = require('./routes/payments.routes');
const { createAdminRouter } = require('./routes/admin.routes');
const { PrismaClient } = require('@prisma/client');

const ACTIVE_LAUNCH_CITY = env.server.activeCity;
const COMING_SOON_GUJARAT_CITIES = [
  'Ahmedabad',
  'Gandhinagar',
  'Mehsana',
  'Modasa',
  'Idar',
  'Palanpur',
  'Surat',
  'Vadodara',
  'Rajkot'
];

function isAuthorizedLegacyAdmin(req) {
  const configuredKey = env.security.legacySyncAdminKey;
  if (!configuredKey) return false;
  const providedKey = req.header('x-hmt-admin-key') || '';
  return safeTimingEqual(configuredKey, providedKey);
}

function sanitizePublicProperty(prop) {
  return {
    ...prop,
    priceInr:
      prop.priceInr !== null && prop.priceInr !== undefined
        ? Number(prop.priceInr)
        : Math.round(Number(prop.priceInLakhs || 0) * 100000),
    securityDepositInr:
      prop.securityDepositInr !== null && prop.securityDepositInr !== undefined
        ? Number(prop.securityDepositInr)
        : Math.round(Number(prop.securityDepositLakhs || 0) * 100000),
    ownerPhone: '',
    ownerEmail: ''
  };
}

function createDefaultPrismaClient() {
  const globalForPrisma = globalThis;
  const client =
    globalForPrisma.__vastumPrisma ||
    new PrismaClient({
      datasources: env.database.url ? { db: { url: env.database.url } } : undefined
    });
  if (!env.server.isProduction) {
    globalForPrisma.__vastumPrisma = client;
  }
  return client;
}

/**
 * Factory allowing clean dependency injection of Prisma, OTP dispatcher,
 * and rate-limit store/overrides for real integration testing.
 */
function createApp({
  prisma,
  otpDispatcher,
  storageService,
  storageSigner,
  razorpayService,
  razorpayGateway,
  rateLimitStore,
  rateLimitOverrides
} = {}) {
  const db = prisma || createDefaultPrismaClient();
  const mediaStorage = storageService || createMediaStorageService({ signerOverride: storageSigner });
  const paymentGateway = razorpayService || createRazorpayService({ gatewayOverride: razorpayGateway });
  const app = express();
  app.disable('x-powered-by');
  app.set('trust proxy', 1);

  // 1. Correlation Request ID
  app.use((req, res, next) => {
    const incomingId = req.header('x-request-id');
    req.requestId = incomingId && incomingId.length <= 64 ? incomingId : crypto.randomUUID();
    res.setHeader('X-Request-Id', req.requestId);
    next();
  });

  // 2. Helmet security headers + strict CORS allowlist + JSON limit
  app.use(createSecurityHeaders());
  app.use(
    cors({
      origin: (origin, callback) => {
        if (!origin) return callback(null, true);
        if (env.server.corsAllowedList.includes(origin)) return callback(null, true);
        return callback(null, false);
      },
      methods: ['GET', 'POST', 'PATCH', 'PUT', 'DELETE', 'OPTIONS'],
      allowedHeaders: [
        'Content-Type',
        'Authorization',
        'X-Request-Id',
        'X-Vastum-Client-Id',
        'X-Vastum-Region',
        'X-Hmt-Admin-Key',
        'X-Razorpay-Signature',
        'X-Razorpay-Event-Id'
      ]
    })
  );
  app.use(
    express.json({
      limit: '2mb',
      verify: (req, _res, buf) => {
        if (buf && buf.length) {
          req.rawBody = buf.toString('utf8');
        }
      }
    })
  );

  // Serve authenticated live Admin Command Center static SPA
  app.use(
    '/admin-dashboard',
    express.static(path.resolve(__dirname, '../../admin-dashboard'), {
      index: 'index.html'
    })
  );

  const limiters = createRateLimiters({ store: rateLimitStore, overrides: rateLimitOverrides });
  const authMiddleware = createAuthMiddleware(db);

  // Apply baseline API rate limiter across /api/*
  app.use('/api', limiters.apiLimiter);

  // 3. Phase 2 Authenticated Auth Router (/api/v1/auth/*)
  app.use(
    '/api/v1/auth',
    createAuthRouter({
      prisma: db,
      authMiddleware,
      limiters,
      otpDispatcher
    })
  );

  // 4. Phase 3 Real Marketplace Database Routers (/api/v1/*)
  app.use(
    '/api/v1/uploads',
    createUploadsRouter({
      authMiddleware,
      storageService: mediaStorage,
      limiters
    })
  );
  app.use(
    '/api/v1/properties',
    createPropertiesRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );
  app.use(
    '/api/v1/favorites',
    createFavoritesRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );
  app.use(
    '/api/v1/bookings',
    createBookingsRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );
  app.use(
    '/api/v1/profile',
    createProfileRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );
  app.use(
    '/api/v1/unlocks',
    createUnlocksRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );

  // 5. Phase 4 Server-Side Razorpay Payments, Invoices & Live Admin Routers
  app.use(
    '/api/v1/payments',
    createPaymentsRouter({
      prisma: db,
      authMiddleware,
      razorpayService: paymentGateway,
      limiters
    })
  );
  app.use(
    '/api/v1/invoices',
    createInvoicesRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );
  app.use(
    '/api/v1/admin',
    createAdminRouter({
      prisma: db,
      authMiddleware,
      limiters
    })
  );

  // Phase 2 RBAC Verification Probes (Protected role-specific session checks)
  app.get(
    '/api/v1/buyer/session-check',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('USER', 'ADMIN'),
    (req, res) => res.json({ success: true, portal: 'BUYER', userId: req.auth.userId })
  );
  app.get(
    '/api/v1/seller/session-check',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    (req, res) => res.json({ success: true, portal: 'SELLER_HUB', userId: req.auth.userId })
  );
  app.get(
    '/api/v1/admin/session-check',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('ADMIN'),
    (req, res) => res.json({ success: true, portal: 'ADMIN', userId: req.auth.userId })
  );

  // 0A. ROOT & /API STATUS ENDPOINTS
  app.get(['/', '/api'], (req, res) => {
    return res.status(200).json({
      success: true,
      app: 'HMT Estate (Himmatnagar, Sabarkantha)',
      environment: env.server.appEnv,
      status: 'API Running',
      activeCity: ACTIVE_LAUNCH_CITY,
      databaseConfigured: env.database.isConfigured,
      endpoints: {
        health: '/api/health',
        authV1: '/api/v1/auth/*',
        uploadsV1: '/api/v1/uploads/presign',
        propertiesV1: '/api/v1/properties',
        favoritesV1: '/api/v1/favorites',
        bookingsV1: '/api/v1/bookings',
        profileV1: '/api/v1/profile',
        unlocksV1: '/api/v1/unlocks',
        paymentsV1: '/api/v1/payments/*',
        invoicesV1: '/api/v1/invoices/:paymentId',
        adminV1: '/api/v1/admin/*',
        adminDashboard: '/admin-dashboard',
        realtimeSnapshot: '/api/realtime/snapshot',
        realtimePush: '/api/realtime/push',
        assetLinks: '/.well-known/assetlinks.json'
      }
    });
  });

  // 0B. ANDROID DIGITAL ASSET LINKS
  app.get('/.well-known/assetlinks.json', (req, res) => {
    res.type('application/json');
    return res.json([
      {
        relation: [
          'delegate_permission/common.handle_all_urls',
          'delegate_permission/common.get_login_creds'
        ],
        target: {
          namespace: 'android_app',
          package_name: 'com.aistudio.vastumestate.kxpqzr',
          sha256_cert_fingerprints: [
            '3A:B4:A3:B7:46:1C:D6:84:7D:05:72:B2:EF:7F:52:C1:81:2C:5A:D6:D9:D0:A7:F7:8C:BE:94:E6:D5:3F:5F:B2'
          ]
        }
      }
    ]);
  });

  // 1. HARDENED HEALTH & DATABASE CONNECTIVITY ENDPOINT
  app.get('/api/health', async (req, res) => {
    const startedAt = Date.now();
    try {
      await db.$queryRaw`SELECT 1`;
      const dbLatencyMs = Date.now() - startedAt;
      const [propertyCount, bookingCount, userCount] = await Promise.all([
        db.property.count({ where: { deletedAt: null } }),
        db.booking.count(),
        db.user.count({ where: { deletedAt: null } })
      ]);
      return res.status(200).json({
        success: true,
        environment: env.server.appEnv,
        database: 'connected',
        dbLatencyMs,
        poolMode: env.database.isPooled ? 'pooled' : 'direct',
        maskedDbHost: env.database.maskedEndpoint,
        razorpayReady: env.razorpay.isConfigured,
        activeCity: ACTIVE_LAUNCH_CITY,
        district: env.server.activeDistrict,
        state: env.server.activeState,
        pinCodes: env.server.activePinCodes,
        counts: { properties: propertyCount, bookings: bookingCount, users: userCount },
        comingSoonCities: COMING_SOON_GUJARAT_CITIES,
        serverTimestamp: Date.now()
      });
    } catch (err) {
      logger.error('Health check database connectivity failure', {
        requestId: req.requestId,
        code: err.code || 'DB_CONNECT_ERR'
      });
      return res.status(503).json({
        success: false,
        environment: env.server.appEnv,
        database: 'unavailable',
        maskedDbHost: env.database.maskedEndpoint,
        activeCity: ACTIVE_LAUNCH_CITY,
        requestId: req.requestId,
        serverTimestamp: Date.now()
      });
    }
  });

  // 2. LEGACY REAL-TIME SNAPSHOT (Redacted compatibility route for existing v1.1 tester APKs)
  app.get('/api/realtime/snapshot', async (req, res, next) => {
    try {
      const isAdmin = isAuthorizedLegacyAdmin(req);
      const properties = await db.property.findMany({
        where: {
          deletedAt: null,
          city: ACTIVE_LAUNCH_CITY,
          ...(isAdmin ? {} : { moderationStatus: 'ACTIVE' })
        },
        orderBy: [{ isFeatured: 'desc' }, { updatedAt: 'desc' }],
        take: 200
      });

      if (!isAdmin) {
        return res.json({
          success: true,
          source: 'PRISMA_POSTGRESQL_REALTIME',
          activeCity: ACTIVE_LAUNCH_CITY,
          syncedAt: Date.now(),
          piiRedacted: true,
          properties: properties.map(sanitizePublicProperty),
          bookings: [],
          payments: [],
          unlocks: []
        });
      }

      const [bookings, payments, unlocks] = await Promise.all([
        db.booking.findMany({ orderBy: { updatedAt: 'desc' }, take: 100 }).catch(() => []),
        db.payment.findMany({ orderBy: { createdAt: 'desc' }, take: 100 }).catch(() => []),
        db.propertyUnlock.findMany({ orderBy: { createdAt: 'desc' }, take: 100 }).catch(() => [])
      ]);

      const ownerEarningsInr = payments
        .filter((p) => p.status === 'CAPTURED')
        .reduce((acc, p) => acc + Number(p.totalAmountInr || 0), 0);
      const buyerUnlockEarningsInr = unlocks.reduce(
        (acc, u) => acc + Number(u.amountPaidInr || 89),
        0
      );

      return res.json({
        success: true,
        source: 'PRISMA_POSTGRESQL_REALTIME',
        activeCity: ACTIVE_LAUNCH_CITY,
        syncedAt: Date.now(),
        earnings: {
          ownerRegistrationInr: ownerEarningsInr,
          buyerUnlockInr: buyerUnlockEarningsInr,
          totalEarningsInr: ownerEarningsInr + buyerUnlockEarningsInr
        },
        properties,
        bookings,
        payments,
        unlocks
      });
    } catch (err) {
      return next(err);
    }
  });

  // 3. LEGACY REAL-TIME MUTATION ENDPOINT (Guarded until Phase 3/4 cutover)
  app.post('/api/realtime/push', async (req, res, next) => {
    try {
      const { action, payload } = req.body || {};
      if (typeof action !== 'string' || !payload || typeof payload !== 'object') {
        return res.status(400).json({
          success: false,
          code: 'VALIDATION_ERROR',
          message: 'Invalid request payload.',
          requestId: req.requestId
        });
      }

      const privilegedActions = new Set(['MODERATE_PROPERTY', 'TOGGLE_FEATURED', 'DELETE_PROPERTY']);
      if (privilegedActions.has(action) && !isAuthorizedLegacyAdmin(req)) {
        logger.warn('Blocked unauthenticated privileged legacy mutation', {
          requestId: req.requestId,
          action
        });
        return res.status(403).json({
          success: false,
          code: 'FORBIDDEN',
          message: 'Admin authorization required for this operation.',
          requestId: req.requestId
        });
      }

      if (action === 'CREATE_PROPERTY') {
        if (
          payload.paymentMode === 'TEST_BYPASS' &&
          env.server.isProduction &&
          !env.server.allowTestBypass
        ) {
          return res.status(403).json({
            success: false,
            code: 'TEST_BYPASS_DISABLED',
            message: 'Test bypass is disabled in production.',
            requestId: req.requestId
          });
        }

        if (typeof payload.title !== 'string' || payload.title.trim().length < 3) {
          return res.status(400).json({
            success: false,
            code: 'VALIDATION_ERROR',
            message: 'Valid property title is required.',
            requestId: req.requestId
          });
        }

        const owner = await ensureDefaultOwnerInPostgres(db);
        const basePropertyData = {
          ownerId: owner.id,
          title: payload.title.trim().slice(0, 160),
          projectTitle: String(payload.projectTitle || 'Himmatnagar Enclave').slice(0, 120),
          propertyCategory: String(payload.propertyType || 'Residential homes').slice(0, 60),
          listingType: payload.listingMode === 'RENT' ? 'RENT' : 'BUY',
          description: String(payload.highlights || '').slice(0, 2000),
          areaSqFt: Math.max(50, Math.min(1000000, Number(payload.carpetAreaSqFt || 1500))),
          bedrooms: Math.max(0, Math.min(20, Number(payload.bedrooms ?? 0))),
          bathrooms: Math.max(0, Math.min(20, Number(payload.bathrooms ?? 0))),
          floorNumber: String(payload.floorInfo || 'G+1').slice(0, 40),
          furnishingStatus: String(payload.furnishingStatus || 'Semi-Furnished').slice(0, 40),
          parkingAvailable: Number(payload.parkingCount || 0) > 0,
          priceInLakhs: Math.max(0.01, Number(payload.priceInLakhs || 55.0)),
          securityDepositLakhs: Math.max(0, Number(payload.securityDepositLakhs || 0)),
          maintenanceInr: Math.max(0, Number(payload.maintenancePerMonth || 0)),
          isNegotiable: Boolean(payload.isNegotiable),
          state: 'Gujarat',
          city: ACTIVE_LAUNCH_CITY,
          locality: String(payload.locality || 'Mahavirnagar').slice(0, 80),
          fullAddress: String(payload.fullAddress || 'Himmatnagar, Sabarkantha').slice(0, 300),
          pinCode: String(payload.pinCode || '383001').slice(0, 10),
          latitude: Number(payload.latitude || 23.5969),
          longitude: Number(payload.longitude || 72.9698),
          reraNumber: payload.reraId ? String(payload.reraId).slice(0, 80) : null,
          isVaastuCompliant: Boolean(payload.isVaastuCompliant),
          photoAnglesCsv: String(payload.photoAnglesCsv || 'Camera Photo 1,Camera Photo 2').slice(0, 500),
          amenitiesCsv: String(payload.amenitiesCsv || '').slice(0, 500),
          moderationStatus: 'ACTIVE',
          isVerified: true,
          isFeatured: false
        };

        let created;
        try {
          created = await db.property.create({
            data: {
              ...basePropertyData,
              ownerName: String(payload.ownerName || owner.fullName).slice(0, 100),
              ownerPhone: String(payload.ownerPhone || '').slice(0, 24),
              ownerEmail: String(payload.ownerEmail || owner.email).slice(0, 120)
            }
          });
        } catch (_) {
          created = await db.property.create({ data: basePropertyData });
        }

        const feeInr = Number(payload.registrationFeeInr || 1500);
        try {
          await db.payment.create({
            data: {
              userId: owner.id,
              propertyId: created.id,
              razorpayOrderId: `order_Reg_${Date.now()}_${crypto.randomInt(100, 999)}`,
              razorpayPaymentId: `${payload.paymentMode || 'RAZORPAY'}_${Date.now()}`,
              planType: `Owner Registration (${payload.paymentMode || 'RAZORPAY'})`,
              amountInr: feeInr,
              gstInr: 0,
              totalAmountInr: feeInr,
              status: 'CAPTURED'
            }
          });
        } catch (payErr) {
          logger.warn('Non-fatal legacy payment log error', {
            requestId: req.requestId,
            code: payErr.code || 'PAY_LOG_ERR'
          });
        }
        return res.status(201).json({ success: true, data: sanitizePublicProperty(created) });
      }

      if (action === 'BUYER_UNLOCK') {
        if (
          payload.paymentMode === 'TEST_BYPASS' &&
          env.server.isProduction &&
          !env.server.allowTestBypass
        ) {
          return res.status(403).json({
            success: false,
            code: 'TEST_BYPASS_DISABLED',
            message: 'Test bypass is disabled in production.',
            requestId: req.requestId
          });
        }
        const unlockRecord = await db.propertyUnlock.create({
          data: {
            propertyTitle: String(payload.propertyTitle || 'Himmatnagar Property').slice(0, 160),
            locality: String(payload.locality || 'Himmatnagar').slice(0, 80),
            ownerName: String(payload.ownerName || 'Property Owner').slice(0, 100),
            ownerPhone: String(payload.ownerPhone || '').slice(0, 24),
            buyerName: String(payload.buyerName || 'Buyer').slice(0, 100),
            buyerEmail: String(payload.buyerEmail || '').slice(0, 120),
            buyerPhone: String(payload.buyerPhone || '').slice(0, 24),
            amountPaidInr: Number(payload.amountPaidInr || 89),
            paymentMode: String(payload.paymentMode || 'RAZORPAY').slice(0, 32),
            transactionId: String(payload.transactionId || `tx_${Date.now()}`).slice(0, 80)
          }
        });
        return res.status(201).json({ success: true, id: unlockRecord.id });
      }

      if (action === 'CREATE_BOOKING') {
        const customer = await ensureDefaultOwnerInPostgres(db);
        const targetProp = payload.propertyTitle
          ? await db.property.findFirst({
              where: { title: String(payload.propertyTitle), city: ACTIVE_LAUNCH_CITY, deletedAt: null }
            })
          : await db.property.findFirst({ where: { city: ACTIVE_LAUNCH_CITY, deletedAt: null } });
        if (!targetProp) {
          return res.status(404).json({
            success: false,
            code: 'NOT_FOUND',
            message: 'Property not found.',
            requestId: req.requestId
          });
        }
        const createdBooking = await db.booking.create({
          data: {
            propertyId: targetProp.id,
            customerId: customer.id,
            propertyTitle: String(payload.propertyTitle || targetProp.title).slice(0, 160),
            localityAndCity: String(payload.localityAndCity || 'Himmatnagar').slice(0, 100),
            visitorAlias: String(payload.visitorAlias || 'Verified Buyer').slice(0, 80),
            visitDate: String(payload.visitDate || '').slice(0, 32),
            timeSlot: String(payload.timeSlot || '').slice(0, 48),
            visitMode: String(payload.visitMode || 'In-Person Guided Visit').slice(0, 60),
            customerMessage: String(payload.notes || '').slice(0, 500),
            status: 'Pending'
          }
        });
        return res.status(201).json({ success: true, id: createdBooking.id });
      }

      if (action === 'MODERATE_PROPERTY') {
        const prop = await db.property.findFirst({
          where: { title: String(payload.title || ''), city: ACTIVE_LAUNCH_CITY, deletedAt: null }
        });
        if (prop) {
          const updated = await db.property.update({
            where: { id: prop.id },
            data: {
              moderationStatus: String(payload.moderationStatus || 'ACTIVE'),
              rejectionReason: payload.rejectionReason ? String(payload.rejectionReason).slice(0, 300) : null,
              isVerified: payload.moderationStatus === 'ACTIVE'
            }
          });
          return res.json({ success: true, id: updated.id, moderationStatus: updated.moderationStatus });
        }
      }

      if (action === 'TOGGLE_FEATURED') {
        const prop = await db.property.findFirst({
          where: { title: String(payload.title || ''), city: ACTIVE_LAUNCH_CITY, deletedAt: null }
        });
        if (prop) {
          const updated = await db.property.update({
            where: { id: prop.id },
            data: { isFeatured: Boolean(payload.isFeatured) }
          });
          return res.json({ success: true, id: updated.id, isFeatured: updated.isFeatured });
        }
      }

      if (action === 'DELETE_PROPERTY') {
        const prop = await db.property.findFirst({
          where: { title: String(payload.title || ''), city: ACTIVE_LAUNCH_CITY, deletedAt: null }
        });
        if (prop) {
          await db.property.update({
            where: { id: prop.id },
            data: { deletedAt: new Date() }
          });
        }
        return res.json({ success: true });
      }

      return res.status(400).json({
        success: false,
        code: 'UNSUPPORTED_ACTION',
        message: 'Unsupported action.',
        requestId: req.requestId
      });
    } catch (err) {
      return next(err);
    }
  });

  // Centralized PII-free error handler
  app.use(errorHandler);

  return { app, prisma: db, authMiddleware };
}

async function ensureDefaultOwnerInPostgres(db) {
  const existing = await db.user.findUnique({ where: { email: 'owner@hmtestate.in' } });
  if (existing) return existing;
  return db.user.create({
    data: {
      fullName: 'HMT Estate Property Owner',
      email: 'owner@hmtestate.in',
      phoneEncrypted: 'ENCRYPTED',
      passwordHash: 'argon2id_owner_account',
      isEmailVerified: true
    }
  });
}

// Lazily create default app instance when imported by Vercel/standalone runtime
let defaultInstance = null;
function getDefaultInstance() {
  if (!defaultInstance) {
    defaultInstance = createApp();
  }
  return defaultInstance;
}

module.exports = {
  createApp,
  get app() {
    return getDefaultInstance().app;
  },
  get prisma() {
    return getDefaultInstance().prisma;
  },
  ACTIVE_LAUNCH_CITY,
  COMING_SOON_GUJARAT_CITIES
};
