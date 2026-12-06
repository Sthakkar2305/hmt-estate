/**
 * HMT Estate — Phase 3 Real Marketplace Properties, Search/Filter, Cursor Pagination & Contact Unlock Routes
 * Routes:
 * - GET    /api/v1/properties               (public/buyer multi-facet search + cursor pagination, zero owner PII)
 * - GET    /api/v1/properties/mine          (authenticated seller's own listings across all moderation statuses)
 * - GET    /api/v1/properties/:id           (property detail with CDN images, saved/unlock flags, zero owner PII unless unlocked)
 * - GET    /api/v1/properties/:id/contact   (returns decrypted owner phone ONLY to owner, admin, or verified unlocked buyer)
 * - POST   /api/v1/properties               (seller creates property mapped to real owner UUID + property_images)
 * - PATCH  /api/v1/properties/:id           (owner updates allowlisted fields or toggles ACTIVE/DEACTIVATED; IDOR-guarded)
 * - DELETE /api/v1/properties/:id           (soft delete deletedAt; IDOR-guarded)
 */
const express = require('express');
const { z } = require('zod');
const { env } = require('../config/env');
const { decryptField } = require('../lib/crypto');
const { buildCdnUrl, ALLOWED_IMAGE_MIME_TYPES, MAX_UPLOAD_BYTES } = require('../lib/storage');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');
const { validate } = require('../middleware/validate');

const PROPERTY_CATEGORIES = [
  'Residential homes',
  'Apartments and flats',
  'Shops',
  'Commercial spaces',
  'Offices',
  'Showrooms',
  'Industrial properties',
  'Plots and land',
  'Other properties'
];

const SORT_OPTIONS = [
  'MOST_RELEVANT',
  'NEWEST_FIRST',
  'PRICE_LOW_HIGH',
  'PRICE_HIGH_LOW',
  'LARGEST_AREA'
];

function requiredMinPhotos(category) {
  return String(category).toLowerCase() === 'shops' ? 2 : 3;
}

function getClientIp(req) {
  const xff = req.header('x-forwarded-for');
  if (xff) return xff.split(',')[0].trim().slice(0, 64);
  return String(req.ip || req.socket?.remoteAddress || 'unknown').slice(0, 64);
}

function parseBoolParam(val) {
  if (val === undefined || val === null || val === '') return undefined;
  return String(val).toLowerCase() === 'true' || val === '1';
}

function parseIntParam(val) {
  if (val === undefined || val === null || val === '') return undefined;
  const n = Number(val);
  return Number.isFinite(n) ? Math.trunc(n) : undefined;
}

const listQuerySchema = z.object({
  city: z.string().trim().max(64).optional().default(env.server.activeCity),
  locality: z.string().trim().max(80).optional(),
  listingType: z.enum(['ALL', 'BUY', 'RENT']).optional().default('ALL'),
  category: z.string().trim().max(64).optional(),
  query: z.string().trim().max(160).optional(),
  minBudgetInr: z.preprocess(parseIntParam, z.number().int().min(0).optional()),
  maxBudgetInr: z.preprocess(parseIntParam, z.number().int().min(0).optional()),
  minAreaSqFt: z.preprocess(parseIntParam, z.number().int().min(0).optional()),
  bedrooms: z.preprocess(parseIntParam, z.number().int().min(0).max(20).optional()),
  bathrooms: z.preprocess(parseIntParam, z.number().int().min(0).max(20).optional()),
  furnishingStatus: z.string().trim().max(40).optional(),
  verifiedOnly: z.preprocess(parseBoolParam, z.boolean().optional().default(false)),
  featuredOnly: z.preprocess(parseBoolParam, z.boolean().optional().default(false)),
  vaastuOnly: z.preprocess(parseBoolParam, z.boolean().optional().default(false)),
  sort: z.enum(SORT_OPTIONS).optional().default('MOST_RELEVANT'),
  cursor: z.string().uuid().optional(),
  limit: z.preprocess(parseIntParam, z.number().int().min(1).max(50).optional().default(20))
});

const imageInputSchema = z.object({
  objectKey: z
    .string()
    .trim()
    .min(10)
    .max(255)
    .refine((k) => !k.includes('..') && k.startsWith('properties/'), {
      message: 'Invalid image storage key.'
    }),
  angleLabel: z.string().trim().min(1).max(64).default('Camera Photo'),
  mimeType: z.enum(Object.keys(ALLOWED_IMAGE_MIME_TYPES)).default('image/jpeg'),
  sizeBytes: z.number().int().min(1024).max(MAX_UPLOAD_BYTES).default(250000)
});

const createPropertyBodySchema = z
  .object({
    title: z.string().trim().min(3, 'Property title must be at least 3 characters.').max(160),
    projectTitle: z.string().trim().max(120).optional().default('Himmatnagar Property'),
    propertyCategory: z.enum(PROPERTY_CATEGORIES),
    listingType: z.enum(['BUY', 'RENT']),
    description: z.string().trim().max(2500).optional().default(''),
    areaSqFt: z.number().int().min(50).max(1000000),
    bedrooms: z.number().int().min(0).max(20).default(0),
    bathrooms: z.number().int().min(0).max(20).default(0),
    floorNumber: z.string().trim().max(40).optional().default('Ground Floor'),
    furnishingStatus: z
      .enum(['Unfurnished', 'Semi-Furnished', 'Fully Furnished'])
      .default('Unfurnished'),
    parkingAvailable: z.boolean().optional().default(false),
    priceInr: z.number().int().min(1000, 'Price must be at least ₹1,000.').max(10000000000),
    securityDepositInr: z.number().int().min(0).max(1000000000).optional().default(0),
    maintenanceInr: z.number().int().min(0).max(500000).optional().default(0),
    isNegotiable: z.boolean().optional().default(true),
    city: z.string().trim().max(64).optional().default(env.server.activeCity),
    locality: z.string().trim().min(2).max(80),
    fullAddress: z.string().trim().min(5).max(300),
    pinCode: z.string().trim().regex(/^\d{6}$/, 'PIN code must be 6 digits.').default('383001'),
    latitude: z.number().min(-90).max(90).optional().default(23.5969),
    longitude: z.number().min(-180).max(180).optional().default(72.9698),
    reraNumber: z.string().trim().max(80).optional().nullable(),
    isVaastuCompliant: z.boolean().optional().default(false),
    amenitiesCsv: z.string().trim().max(500).optional().default(''),
    images: z.array(imageInputSchema).min(2, 'Minimum 2 camera photos required.').max(12)
  })
  .superRefine((data, ctx) => {
    if (data.city.toLowerCase() !== env.server.activeCity.toLowerCase()) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['city'],
        message: `Listings are currently open exclusively in ${env.server.activeCity}.`
      });
    }
    const minReq = requiredMinPhotos(data.propertyCategory);
    if (data.images.length < minReq) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['images'],
        message: `${data.propertyCategory} requires at least ${minReq} camera photos.`
      });
    }
  });

const updatePropertyBodySchema = z.object({
  title: z.string().trim().min(3).max(160).optional(),
  projectTitle: z.string().trim().max(120).optional(),
  description: z.string().trim().max(2500).optional(),
  areaSqFt: z.number().int().min(50).max(1000000).optional(),
  bedrooms: z.number().int().min(0).max(20).optional(),
  bathrooms: z.number().int().min(0).max(20).optional(),
  floorNumber: z.string().trim().max(40).optional(),
  furnishingStatus: z.enum(['Unfurnished', 'Semi-Furnished', 'Fully Furnished']).optional(),
  parkingAvailable: z.boolean().optional(),
  priceInr: z.number().int().min(1000).max(10000000000).optional(),
  securityDepositInr: z.number().int().min(0).max(1000000000).optional(),
  maintenanceInr: z.number().int().min(0).max(500000).optional(),
  isNegotiable: z.boolean().optional(),
  locality: z.string().trim().min(2).max(80).optional(),
  fullAddress: z.string().trim().min(5).max(300).optional(),
  isVaastuCompliant: z.boolean().optional(),
  amenitiesCsv: z.string().trim().max(500).optional(),
  statusToggle: z.enum(['ACTIVE', 'DEACTIVATED']).optional()
});

const idParamSchema = z.object({
  id: z.string().uuid('Invalid property ID.')
});

function toPropertyDto(prop, { isSaved = false, isUnlocked = false, includeOwnerContact = false } = {}) {
  const computedPriceInr =
    prop.priceInr !== null && prop.priceInr !== undefined
      ? Number(prop.priceInr)
      : Math.round(Number(prop.priceInLakhs || 0) * 100000);
  const computedDepositInr =
    prop.securityDepositInr !== null && prop.securityDepositInr !== undefined
      ? Number(prop.securityDepositInr)
      : Math.round(Number(prop.securityDepositLakhs || 0) * 100000);

  const images = Array.isArray(prop.images)
    ? prop.images
        .slice()
        .sort((a, b) => (a.displayOrder ?? 0) - (b.displayOrder ?? 0))
        .map((img) => ({
          id: img.id,
          objectKey: img.objectKey,
          cdnUrl: buildCdnUrl(img.objectKey),
          angleLabel: img.angleLabel,
          displayOrder: img.displayOrder,
          mimeType: img.mimeType,
          sizeBytes: img.sizeBytes
        }))
    : [];

  return {
    id: prop.id,
    ownerId: prop.ownerId,
    ownerName: prop.ownerName || prop.owner?.fullName || 'Property Owner',
    ...(includeOwnerContact
      ? {
          ownerPhone: prop.owner?.phoneEncrypted
            ? decryptField(prop.owner.phoneEncrypted)
            : prop.ownerPhone || '',
          ownerEmail: prop.owner?.email || prop.ownerEmail || ''
        }
      : {}),
    title: prop.title,
    projectTitle: prop.projectTitle,
    propertyCategory: prop.propertyCategory,
    listingType: prop.listingType,
    description: prop.description,
    areaSqFt: prop.areaSqFt,
    bedrooms: prop.bedrooms,
    bathrooms: prop.bathrooms,
    floorNumber: prop.floorNumber,
    furnishingStatus: prop.furnishingStatus,
    parkingAvailable: prop.parkingAvailable,
    priceInr: computedPriceInr,
    priceInLakhs: Number((computedPriceInr / 100000).toFixed(4)),
    securityDepositInr: computedDepositInr,
    maintenanceInr: prop.maintenanceInr,
    isNegotiable: prop.isNegotiable,
    state: prop.state,
    city: prop.city,
    locality: prop.locality,
    // Hide exact street address until unlocked unless caller is owner/admin
    fullAddress: includeOwnerContact || isUnlocked ? prop.fullAddress : `${prop.locality}, ${prop.city}`,
    pinCode: prop.pinCode,
    latitude: prop.latitude,
    longitude: prop.longitude,
    reraNumber: prop.reraNumber,
    isVaastuCompliant: prop.isVaastuCompliant,
    amenitiesCsv: prop.amenitiesCsv,
    images,
    moderationStatus: prop.moderationStatus,
    rejectionReason: prop.rejectionReason,
    isVerified: prop.isVerified,
    isFeatured: prop.isFeatured,
    isSaved,
    isUnlocked,
    createdAt: prop.createdAt,
    updatedAt: prop.updatedAt
  };
}

function buildOrderBy(sort) {
  switch (sort) {
    case 'NEWEST_FIRST':
      return [{ createdAt: 'desc' }, { id: 'desc' }];
    case 'PRICE_LOW_HIGH':
      return [{ priceInLakhs: 'asc' }, { id: 'desc' }];
    case 'PRICE_HIGH_LOW':
      return [{ priceInLakhs: 'desc' }, { id: 'desc' }];
    case 'LARGEST_AREA':
      return [{ areaSqFt: 'desc' }, { id: 'desc' }];
    case 'MOST_RELEVANT':
    default:
      return [{ isFeatured: 'desc' }, { createdAt: 'desc' }, { id: 'desc' }];
  }
}

function createPropertiesRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  async function writeAudit({ actorId, action, entityId, ipAddress, metadata }) {
    try {
      await prisma.auditLog.create({
        data: {
          actorId,
          action,
          entityType: 'PROPERTY',
          entityId,
          ipAddress,
          metadata: metadata ? JSON.stringify(metadata) : null
        }
      });
    } catch (err) {
      logger.warn('Non-fatal property audit log error', { action, code: err.code || 'AUDIT_ERR' });
    }
  }

  // 1. MULTI-FACET SEARCH, FILTER & CURSOR PAGINATION (Public / Authenticated Buyer)
  router.get(
    '/',
    limiters.apiLimiter,
    authMiddleware.optionalAuth,
    validate({ query: listQuerySchema }),
    async (req, res, next) => {
      try {
        const f = req.query;
        const where = {
          deletedAt: null,
          moderationStatus: 'ACTIVE',
          city: { equals: f.city, mode: 'insensitive' }
        };

        if (f.locality && f.locality !== 'All Himmatnagar Areas') {
          where.locality = { contains: f.locality, mode: 'insensitive' };
        }
        if (f.listingType && f.listingType !== 'ALL') {
          where.listingType = f.listingType;
        }
        if (f.category && f.category !== 'All Categories') {
          where.propertyCategory = { equals: f.category, mode: 'insensitive' };
        }
        if (f.furnishingStatus && f.furnishingStatus !== 'Any') {
          where.furnishingStatus = { equals: f.furnishingStatus, mode: 'insensitive' };
        }
        if (f.minBudgetInr !== undefined || f.maxBudgetInr !== undefined) {
          where.priceInLakhs = {};
          if (f.minBudgetInr !== undefined) where.priceInLakhs.gte = f.minBudgetInr / 100000;
          if (f.maxBudgetInr !== undefined) where.priceInLakhs.lte = f.maxBudgetInr / 100000;
        }
        if (f.minAreaSqFt !== undefined && f.minAreaSqFt > 0) {
          where.areaSqFt = { gte: f.minAreaSqFt };
        }
        if (f.bedrooms !== undefined) {
          where.bedrooms = f.bedrooms >= 4 ? { gte: 4 } : f.bedrooms;
        }
        if (f.bathrooms !== undefined) {
          where.bathrooms = f.bathrooms >= 3 ? { gte: 3 } : f.bathrooms;
        }
        if (f.verifiedOnly) where.isVerified = true;
        if (f.featuredOnly) where.isFeatured = true;
        if (f.vaastuOnly) where.isVaastuCompliant = true;

        if (f.query && f.query.length > 0) {
          where.OR = [
            { title: { contains: f.query, mode: 'insensitive' } },
            { projectTitle: { contains: f.query, mode: 'insensitive' } },
            { locality: { contains: f.query, mode: 'insensitive' } },
            { fullAddress: { contains: f.query, mode: 'insensitive' } },
            { description: { contains: f.query, mode: 'insensitive' } },
            { propertyCategory: { contains: f.query, mode: 'insensitive' } }
          ];
        }

        const takePlusOne = f.limit + 1;
        const [rows, totalCount] = await Promise.all([
          prisma.property.findMany({
            where,
            include: { images: true },
            orderBy: buildOrderBy(f.sort),
            take: takePlusOne,
            ...(f.cursor ? { cursor: { id: f.cursor }, skip: 1 } : {})
          }),
          prisma.property.count({ where })
        ]);

        const hasMore = rows.length > f.limit;
        const pageItems = hasMore ? rows.slice(0, f.limit) : rows;
        const nextCursor = hasMore ? pageItems[pageItems.length - 1].id : null;

        let savedSet = new Set();
        let unlockedSet = new Set();
        if (req.auth && pageItems.length > 0) {
          const propIds = pageItems.map((p) => p.id);
          const [favs, unlocks] = await Promise.all([
            prisma.favorite.findMany({
              where: { userId: req.auth.userId, propertyId: { in: propIds } }
            }),
            prisma.propertyUnlock.findMany({
              where: { buyerId: req.auth.userId, propertyId: { in: propIds } }
            })
          ]);
          savedSet = new Set(favs.map((fav) => fav.propertyId));
          unlockedSet = new Set(unlocks.map((u) => u.propertyId));
        }

        const data = pageItems.map((prop) =>
          toPropertyDto(prop, {
            isSaved: savedSet.has(prop.id),
            isUnlocked: unlockedSet.has(prop.id),
            includeOwnerContact: false
          })
        );

        return res.status(200).json({
          success: true,
          data,
          pagination: {
            limit: f.limit,
            totalCount,
            hasMore,
            nextCursor
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 2. SELLER'S OWN LISTINGS (Includes PENDING_APPROVAL, ACTIVE, DEACTIVATED, REJECTED)
  router.get(
    '/mine',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    async (req, res, next) => {
      try {
        const rows = await prisma.property.findMany({
          where: { ownerId: req.auth.userId, deletedAt: null },
          include: { images: true },
          orderBy: [{ updatedAt: 'desc' }]
        });
        return res.status(200).json({
          success: true,
          data: rows.map((p) => toPropertyDto(p, { includeOwnerContact: true, isUnlocked: true }))
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. SINGLE PROPERTY DETAIL (Strips owner contact unless caller is owner, admin, or unlocked buyer)
  router.get(
    '/:id',
    authMiddleware.optionalAuth,
    validate({ params: idParamSchema }),
    async (req, res, next) => {
      try {
        const prop = await prisma.property.findUnique({
          where: { id: req.params.id },
          include: { images: true, owner: true }
        });
        if (!prop || prop.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found.'));
        }

        const isOwnerOrAdmin =
          Boolean(req.auth) &&
          (prop.ownerId === req.auth.userId || req.auth.roles.includes('ADMIN'));

        if (prop.moderationStatus !== 'ACTIVE' && !isOwnerOrAdmin) {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found.'));
        }

        let isSaved = false;
        let isUnlocked = isOwnerOrAdmin;
        if (req.auth) {
          const [fav, unlock] = await Promise.all([
            prisma.favorite.findUnique({
              where: { userId_propertyId: { userId: req.auth.userId, propertyId: prop.id } }
            }),
            isOwnerOrAdmin
              ? Promise.resolve(true)
              : prisma.propertyUnlock.findUnique({
                  where: { propertyId_buyerId: { propertyId: prop.id, buyerId: req.auth.userId } }
                })
          ]);
          isSaved = Boolean(fav);
          isUnlocked = Boolean(unlock);
        }

        return res.status(200).json({
          success: true,
          data: toPropertyDto(prop, {
            isSaved,
            isUnlocked,
            includeOwnerContact: isOwnerOrAdmin || isUnlocked
          })
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 4. VERIFIED OWNER CONTACT & FULL ADDRESS UNLOCK GATE (402 if not unlocked)
  router.get(
    '/:id/contact',
    authMiddleware.requireAuth,
    validate({ params: idParamSchema }),
    async (req, res, next) => {
      try {
        const prop = await prisma.property.findUnique({
          where: { id: req.params.id },
          include: { owner: true }
        });
        if (!prop || prop.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found.'));
        }

        const isOwnerOrAdmin =
          prop.ownerId === req.auth.userId || req.auth.roles.includes('ADMIN');

        let unlockRow = null;
        if (!isOwnerOrAdmin) {
          unlockRow = await prisma.propertyUnlock.findUnique({
            where: { propertyId_buyerId: { propertyId: prop.id, buyerId: req.auth.userId } }
          });
          if (!unlockRow) {
            return next(
              new AppError(
                402,
                'CONTACT_UNLOCK_REQUIRED',
                'Unlock this property to view the owner phone number and exact address.'
              )
            );
          }
        }

        const decryptedOwnerPhone = prop.owner?.phoneEncrypted
          ? decryptField(prop.owner.phoneEncrypted)
          : prop.ownerPhone || '';

        return res.status(200).json({
          success: true,
          data: {
            propertyId: prop.id,
            ownerName: prop.owner?.fullName || prop.ownerName,
            ownerPhone: decryptedOwnerPhone,
            ownerEmail: prop.owner?.email || prop.ownerEmail,
            fullAddress: prop.fullAddress,
            locality: prop.locality,
            city: prop.city,
            pinCode: prop.pinCode,
            unlockedAt: unlockRow?.createdAt || null
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 5. CREATE PROPERTY (Mapped strictly to authenticated Owner UUID + real property_images)
  router.post(
    '/',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    validate({ body: createPropertyBodySchema }),
    async (req, res, next) => {
      try {
        const body = req.body;
        const ownerPrefix = `properties/${req.auth.userId}/`;
        if (!req.auth.roles.includes('ADMIN')) {
          const invalidKey = body.images.find((img) => !img.objectKey.startsWith(ownerPrefix));
          if (invalidKey) {
            return next(
              new AppError(403, 'FORBIDDEN_MEDIA_KEY', 'Uploaded photo keys must belong to your account.')
            );
          }
        }

        const ownerRecord = await prisma.user.findUnique({ where: { id: req.auth.userId } });
        if (!ownerRecord) {
          return next(new AppError(401, 'UNAUTHORIZED', 'Owner account not found.'));
        }

        const created = await prisma.property.create({
          data: {
            ownerId: req.auth.userId,
            ownerName: ownerRecord.fullName,
            ownerPhone: '',
            ownerEmail: ownerRecord.email,
            title: body.title,
            projectTitle: body.projectTitle,
            propertyCategory: body.propertyCategory,
            listingType: body.listingType,
            description: body.description,
            areaSqFt: body.areaSqFt,
            bedrooms: body.bedrooms,
            bathrooms: body.bathrooms,
            floorNumber: body.floorNumber,
            furnishingStatus: body.furnishingStatus,
            parkingAvailable: body.parkingAvailable,
            priceInr: BigInt(body.priceInr),
            priceInLakhs: Number((body.priceInr / 100000).toFixed(4)),
            securityDepositInr: BigInt(body.securityDepositInr),
            securityDepositLakhs: Number((body.securityDepositInr / 100000).toFixed(4)),
            maintenanceInr: body.maintenanceInr,
            isNegotiable: body.isNegotiable,
            state: env.server.activeState,
            city: env.server.activeCity,
            locality: body.locality,
            fullAddress: body.fullAddress,
            pinCode: body.pinCode,
            latitude: body.latitude,
            longitude: body.longitude,
            reraNumber: body.reraNumber || null,
            isVaastuCompliant: body.isVaastuCompliant,
            photoAnglesCsv: body.images.map((i) => i.angleLabel).join(','),
            amenitiesCsv: body.amenitiesCsv,
            moderationStatus: 'ACTIVE',
            isVerified: true,
            isFeatured: false,
            images: {
              create: body.images.map((img, index) => ({
                objectKey: img.objectKey,
                angleLabel: img.angleLabel,
                displayOrder: index,
                mimeType: img.mimeType,
                sizeBytes: img.sizeBytes
              }))
            }
          },
          include: { images: true }
        });

        await writeAudit({
          actorId: req.auth.userId,
          action: 'PROPERTY_CREATED',
          entityId: created.id,
          ipAddress: getClientIp(req),
          metadata: { category: created.propertyCategory, listingType: created.listingType }
        });

        return res.status(201).json({
          success: true,
          data: toPropertyDto(created, { includeOwnerContact: true, isUnlocked: true })
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 6. UPDATE PROPERTY (IDOR-guarded via requireOwnership; blocks mass-assignment of admin flags)
  router.patch(
    '/:id',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    validate({ params: idParamSchema, body: updatePropertyBodySchema }),
    authMiddleware.requireOwnership(
      async (req) => {
        const p = await prisma.property.findUnique({ where: { id: req.params.id } });
        return p && !p.deletedAt ? p.ownerId : null;
      },
      { allowAdmin: true, entityType: 'PROPERTY' }
    ),
    async (req, res, next) => {
      try {
        const existing = await prisma.property.findUnique({ where: { id: req.params.id } });
        if (!existing || existing.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found.'));
        }

        const b = req.body;
        const updateData = {};
        if (b.title !== undefined) updateData.title = b.title;
        if (b.projectTitle !== undefined) updateData.projectTitle = b.projectTitle;
        if (b.description !== undefined) updateData.description = b.description;
        if (b.areaSqFt !== undefined) updateData.areaSqFt = b.areaSqFt;
        if (b.bedrooms !== undefined) updateData.bedrooms = b.bedrooms;
        if (b.bathrooms !== undefined) updateData.bathrooms = b.bathrooms;
        if (b.floorNumber !== undefined) updateData.floorNumber = b.floorNumber;
        if (b.furnishingStatus !== undefined) updateData.furnishingStatus = b.furnishingStatus;
        if (b.parkingAvailable !== undefined) updateData.parkingAvailable = b.parkingAvailable;
        if (b.priceInr !== undefined) {
          updateData.priceInr = BigInt(b.priceInr);
          updateData.priceInLakhs = Number((b.priceInr / 100000).toFixed(4));
        }
        if (b.securityDepositInr !== undefined) {
          updateData.securityDepositInr = BigInt(b.securityDepositInr);
          updateData.securityDepositLakhs = Number((b.securityDepositInr / 100000).toFixed(4));
        }
        if (b.maintenanceInr !== undefined) updateData.maintenanceInr = b.maintenanceInr;
        if (b.isNegotiable !== undefined) updateData.isNegotiable = b.isNegotiable;
        if (b.locality !== undefined) updateData.locality = b.locality;
        if (b.fullAddress !== undefined) updateData.fullAddress = b.fullAddress;
        if (b.isVaastuCompliant !== undefined) updateData.isVaastuCompliant = b.isVaastuCompliant;
        if (b.amenitiesCsv !== undefined) updateData.amenitiesCsv = b.amenitiesCsv;

        if (b.statusToggle !== undefined) {
          if (existing.moderationStatus === 'REJECTED' && !req.auth.roles.includes('ADMIN')) {
            return next(
              new AppError(403, 'REJECTED_LISTING', 'Rejected listings require admin review to reactivate.')
            );
          }
          updateData.moderationStatus = b.statusToggle;
        }

        const updated = await prisma.property.update({
          where: { id: existing.id },
          data: updateData,
          include: { images: true }
        });

        await writeAudit({
          actorId: req.auth.userId,
          action: 'PROPERTY_UPDATED',
          entityId: updated.id,
          ipAddress: getClientIp(req),
          metadata: { fields: Object.keys(updateData) }
        });

        return res.status(200).json({
          success: true,
          data: toPropertyDto(updated, { includeOwnerContact: true, isUnlocked: true })
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 7. SOFT DELETE PROPERTY (IDOR-guarded via requireOwnership)
  router.delete(
    '/:id',
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    validate({ params: idParamSchema }),
    authMiddleware.requireOwnership(
      async (req) => {
        const p = await prisma.property.findUnique({ where: { id: req.params.id } });
        return p && !p.deletedAt ? p.ownerId : null;
      },
      { allowAdmin: true, entityType: 'PROPERTY' }
    ),
    async (req, res, next) => {
      try {
        await prisma.property.update({
          where: { id: req.params.id },
          data: { deletedAt: new Date(), moderationStatus: 'DEACTIVATED' }
        });
        await writeAudit({
          actorId: req.auth.userId,
          action: 'PROPERTY_SOFT_DELETED',
          entityId: req.params.id,
          ipAddress: getClientIp(req)
        });
        return res.status(200).json({ success: true, deleted: true });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = {
  createPropertiesRouter,
  toPropertyDto,
  PROPERTY_CATEGORIES
};
