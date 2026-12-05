/**
 * Vastum Estate (Himmatnagar, Sabarkantha Edition) — Real-Time Prisma PostgreSQL Serverless API
 * Deployed via GitHub -> Vercel. Connects to Serverless PostgreSQL (Neon / Vercel Postgres / Supabase)
 * so any device anywhere in the world sees real-time Himmatnagar property listings, visit bookings,
 * and admin moderation changes.
 */
const express = require('express');
const cors = require('cors');
const crypto = require('crypto');
const jwt = require('jsonwebtoken');
const argon2 = require('argon2');
const Razorpay = require('razorpay');
const { env, verifyRazorpayPaymentSignature } = require('./config/env');
const { PrismaClient } = require('@prisma/client');

const app = express();

// Global Prisma singleton for Vercel Serverless warm starts (reads DATABASE_URL from env module)
const globalForPrisma = globalThis;
const prisma =
  globalForPrisma.__vastumPrisma ||
  new PrismaClient({
    datasources: env.database.url ? { db: { url: env.database.url } } : undefined
  });
if (env.server.nodeEnv !== 'production') {
  globalForPrisma.__vastumPrisma = prisma;
}

app.use(
  cors({
    origin: env.server.corsAllowedOrigins === '*' ? true : env.server.corsAllowedOrigins.split(',')
  })
);
app.use(express.json({ limit: '2mb' }));

// Security Headers
app.use((req, res, next) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Strict-Transport-Security', 'max-age=63072000; includeSubDomains; preload');
  next();
});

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

// 0A. ROOT & /API STATUS ENDPOINTS (Prevents "Cannot GET /" when opened in browser)
app.get(['/', '/api'], (req, res) => {
  return res.status(200).json({
    success: true,
    app: 'HMT Estate (Himmatnagar, Sabarkantha)',
    status: 'Serverless API Running on Vercel',
    activeCity: ACTIVE_LAUNCH_CITY,
    databaseConfigured: env.database.isConfigured,
    endpoints: {
      health: '/api/health',
      realtimeSnapshot: '/api/realtime/snapshot',
      realtimePush: '/api/realtime/push',
      assetLinks: '/.well-known/assetlinks.json'
    }
  });
});

// 0B. ANDROID DIGITAL ASSET LINKS (Connected to signing.keystore SHA-256 & com.aistudio.vastumestate.kxpqzr)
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
          '69:80:FD:C1:9B:01:DE:27:D2:1E:2F:6D:04:02:F5:EB:54:C3:EA:C6:57:32:74:75:E8:7B:6D:1C:68:EF:DF:93'
        ]
      }
    }
  ]);
});

// 1. REAL-TIME PRISMA POSTGRESQL HEALTH & AUTO-SEED ENDPOINT
app.get('/api/health', async (req, res) => {
  try {
    const [propertyCount, bookingCount, userCount] = await Promise.all([
      prisma.property.count(),
      prisma.booking.count(),
      prisma.user.count()
    ]);
    return res.json({
      success: true,
      database: 'Prisma PostgreSQL Connected (Real-Time Live)',
      maskedDbHost: env.database.maskedEndpoint,
      razorpayReady: env.razorpay.isConfigured,
      platform: 'Vastum Estate Serverless API (Vercel)',
      activeCity: ACTIVE_LAUNCH_CITY,
      district: env.server.activeDistrict,
      state: env.server.activeState,
      pinCodes: env.server.activePinCodes,
      counts: { properties: propertyCount, bookings: bookingCount, users: userCount },
      comingSoonCities: COMING_SOON_GUJARAT_CITIES,
      serverTimestamp: Date.now()
    });
  } catch (err) {
    return res.status(503).json({
      success: false,
      database: 'PostgreSQL DATABASE_URL pending configuration in Vercel settings',
      maskedDbHost: env.database.maskedEndpoint,
      activeCity: ACTIVE_LAUNCH_CITY,
      serverTimestamp: Date.now()
    });
  }
});

// 2. REAL-TIME SNAPSHOT ENDPOINT FOR ANDROID LIVE POLLING (/api/realtime/snapshot)
// Returns all active Himmatnagar properties, bookings, and platform config from PostgreSQL in one fast query
app.get('/api/realtime/snapshot', async (req, res) => {
  try {
    // Auto-seed initial Himmatnagar listings in PostgreSQL if database is brand new
    const count = await prisma.property.count();
    if (count === 0) {
      await seedInitialHimmatnagarDatabase();
    }

    const [properties, bookings, payments] = await Promise.all([
      prisma.property.findMany({
        where: { deletedAt: null, city: ACTIVE_LAUNCH_CITY },
        orderBy: [{ isFeatured: 'desc' }, { updatedAt: 'desc' }]
      }),
      prisma.booking.findMany({
        orderBy: { updatedAt: 'desc' },
        take: 100
      }),
      prisma.payment.findMany({
        orderBy: { createdAt: 'desc' },
        take: 100
      })
    ]);

    return res.json({
      success: true,
      source: 'PRISMA_POSTGRESQL_REALTIME',
      activeCity: ACTIVE_LAUNCH_CITY,
      syncedAt: Date.now(),
      properties,
      bookings,
      payments
    });
  } catch (err) {
    return res.status(500).json({
      success: false,
      error: 'Prisma PostgreSQL query failed. Ensure DATABASE_URL is set in Vercel.',
      details: err.message
    });
  }
});

// 3. REAL-TIME CLOUD MUTATION ENDPOINT (Create/Update Property, Booking, or Moderation in PostgreSQL)
app.post('/api/realtime/push', async (req, res) => {
  try {
    const { action, payload } = req.body;

    if (action === 'CREATE_PROPERTY') {
      const owner = await ensureDefaultOwnerInPostgres();
      const created = await prisma.property.create({
        data: {
          ownerId: owner.id,
          title: payload.title,
          projectTitle: payload.projectTitle || 'Himmatnagar Enclave',
          propertyCategory: payload.propertyType || 'Residential homes',
          listingType: payload.listingMode || 'BUY',
          description: payload.highlights || '',
          areaSqFt: Number(payload.carpetAreaSqFt || 1500),
          bedrooms: Number(payload.bedrooms || 3),
          bathrooms: Number(payload.bathrooms || 3),
          floorNumber: payload.floorInfo || 'G+1',
          furnishingStatus: payload.furnishingStatus || 'Semi-Furnished',
          parkingAvailable: Number(payload.parkingCount || 1) > 0,
          priceInLakhs: Number(payload.priceInLakhs || 55.0),
          securityDepositLakhs: Number(payload.securityDepositLakhs || 0),
          maintenanceInr: Number(payload.maintenancePerMonth || 1200),
          isNegotiable: Boolean(payload.isNegotiable),
          state: 'Gujarat',
          city: ACTIVE_LAUNCH_CITY,
          locality: payload.locality || 'Mahavirnagar',
          fullAddress: payload.fullAddress || 'Himmatnagar, Sabarkantha',
          pinCode: payload.pinCode || '383001',
          latitude: Number(payload.latitude || 23.5969),
          longitude: Number(payload.longitude || 72.9698),
          reraNumber: payload.reraId || 'PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA04199',
          isVaastuCompliant: Boolean(payload.isVaastuCompliant),
          photoAnglesCsv: payload.photoAnglesCsv || 'Front View,Interior,Master Suite',
          amenitiesCsv: payload.amenitiesCsv || '100% Ishanya Vaastu,24x7 Security',
          moderationStatus: payload.moderationStatus || 'PENDING_APPROVAL',
          isVerified: Boolean(payload.isVerified),
          isFeatured: Boolean(payload.isFeatured)
        }
      });
      return res.status(201).json({ success: true, data: created });
    }

    if (action === 'CREATE_BOOKING') {
      const customer = await ensureDefaultOwnerInPostgres();
      const firstProp = await prisma.property.findFirst({ where: { city: ACTIVE_LAUNCH_CITY } });
      if (!firstProp) {
        return res.status(404).json({ success: false, error: 'No property found in PostgreSQL' });
      }
      const createdBooking = await prisma.booking.create({
        data: {
          propertyId: firstProp.id,
          customerId: customer.id,
          propertyTitle: payload.propertyTitle,
          localityAndCity: payload.localityAndCity,
          visitorAlias: payload.visitorAlias,
          visitDate: payload.visitDate,
          timeSlot: payload.timeSlot,
          visitMode: payload.visitMode || 'In-Person Guided Visit',
          customerMessage: payload.notes || '',
          status: 'Pending'
        }
      });
      return res.status(201).json({ success: true, data: createdBooking });
    }

    if (action === 'MODERATE_PROPERTY') {
      const prop = await prisma.property.findFirst({
        where: { title: payload.title, city: ACTIVE_LAUNCH_CITY }
      });
      if (prop) {
        const updated = await prisma.property.update({
          where: { id: prop.id },
          data: {
            moderationStatus: payload.moderationStatus,
            rejectionReason: payload.rejectionReason || null,
            isVerified: payload.moderationStatus === 'ACTIVE'
          }
        });
        return res.json({ success: true, data: updated });
      }
    }

    return res.json({ success: true });
  } catch (err) {
    return res.status(500).json({ success: false, error: err.message });
  }
});

async function ensureDefaultOwnerInPostgres() {
  const existing = await prisma.user.findUnique({ where: { email: 'rajesh.owner@vastum.in' } });
  if (existing) return existing;
  return prisma.user.create({
    data: {
      fullName: 'Rajeshbhai Patel (Himmatnagar Owner)',
      email: 'rajesh.owner@vastum.in',
      phoneEncrypted: 'AES256GCM:******8891',
      passwordHash: 'argon2id_seeded_hash',
      isEmailVerified: true
    }
  });
}

async function seedInitialHimmatnagarDatabase() {
  const owner = await ensureDefaultOwnerInPostgres();
  await prisma.property.createMany({
    data: [
      {
        ownerId: owner.id,
        title: '4 BHK Royal Duplex Bungalow in Mahavirnagar',
        projectTitle: 'Surya Green Tenements & Bungalows',
        propertyCategory: 'Residential homes',
        listingType: 'BUY',
        description: 'Corner east-facing luxury bungalow in Himmatnagar Mahavirnagar with 5kW rooftop solar.',
        areaSqFt: 2650,
        bedrooms: 4,
        bathrooms: 4,
        floorNumber: 'G + 1 Independent Corner Bungalow',
        furnishingStatus: 'Fully Furnished',
        parkingAvailable: true,
        priceInLakhs: 115.0,
        securityDepositLakhs: 0,
        maintenanceInr: 1800,
        isNegotiable: true,
        state: 'Gujarat',
        city: 'Himmatnagar',
        locality: 'Mahavirnagar',
        fullAddress: 'Near Mahavirnagar Circle & Swaminarayan Mandir, Himmatnagar',
        pinCode: '383001',
        latitude: 23.6012,
        longitude: 72.9645,
        reraNumber: 'PR/GJ/SABARKANTHA/HIMMATNAGAR/RAA04112',
        isVaastuCompliant: true,
        photoAnglesCsv: 'Front Bungalow Elevation,Living Hall,Master Bedroom,Garden Verandah',
        amenitiesCsv: '100% Ishanya Vaastu,5kW Rooftop Solar,Private Garden Verandah,24x7 Security Gate',
        moderationStatus: 'ACTIVE',
        isVerified: true,
        isFeatured: true
      },
      {
        ownerId: owner.id,
        title: 'Prime Double-Height Showroom at Sahakari Jin',
        projectTitle: 'Shreeji Trade Center & Arcade',
        propertyCategory: 'Showrooms',
        listingType: 'RENT',
        description: 'High-visibility corner showroom at Sahakari Jin junction ideal for automobile or ceramic gallery.',
        areaSqFt: 1650,
        bedrooms: 0,
        bathrooms: 2,
        floorNumber: 'Ground + First Floor Glass Facade',
        furnishingStatus: 'Semi-Furnished',
        parkingAvailable: true,
        priceInLakhs: 0.65,
        securityDepositLakhs: 3.9,
        maintenanceInr: 2500,
        isNegotiable: true,
        state: 'Gujarat',
        city: 'Himmatnagar',
        locality: 'Sahakari Jin',
        fullAddress: 'Main Sahakari Jin Char Rasta, NH-48 Link Road, Himmatnagar',
        pinCode: '383001',
        latitude: 23.6085,
        longitude: 72.9718,
        reraNumber: 'PR/GJ/SABARKANTHA/HIMMATNAGAR/CAA02918',
        isVaastuCompliant: true,
        photoAnglesCsv: 'Front Glass Facade,Ground Showroom Bay,Mezzanine Floor,Customer Parking',
        amenitiesCsv: '35 Ft Toughened Glass Frontage,Customer Parking Plaza,3-Phase GEB Power,CCTV Surveillance',
        moderationStatus: 'ACTIVE',
        isVerified: true,
        isFeatured: true
      }
    ]
  });
}

module.exports = { app, ACTIVE_LAUNCH_CITY, COMING_SOON_GUJARAT_CITIES };
