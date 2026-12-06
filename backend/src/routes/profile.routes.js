/**
 * HMT Estate — Phase 3 User Profile Persistence & Unlocked Contacts Routes
 * Routes:
 * - GET    /api/v1/profile  (Live DB profile, decrypted own phone, roles, live counts)
 * - PATCH  /api/v1/profile  (Allowlisted fullName, phone [AES-256-GCM], cityPreference; blocks mass assignment)
 * - DELETE /api/v1/profile  (Password-verified soft delete + revokes all refresh tokens)
 * - GET    /api/v1/unlocks  (Authenticated buyer's persisted unlocked property contacts across devices)
 */
const express = require('express');
const { z } = require('zod');
const { encryptField, decryptField, verifyPassword } = require('../lib/crypto');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');
const { validate } = require('../middleware/validate');

const PRIVILEGED_PROFILE_FIELDS = [
  'role',
  'roles',
  'accountStatus',
  'isEmailVerified',
  'passwordHash',
  'failedLoginAttempts',
  'lockedUntil',
  'deletedAt'
];

const updateProfileBodySchema = z
  .object({
    fullName: z
      .string()
      .trim()
      .min(2, 'Full name must be at least 2 characters.')
      .max(100)
      .regex(/^[^<>]+$/, 'HTML or script tags are not permitted.')
      .optional(),
    phone: z
      .string()
      .trim()
      .regex(/^\+?[0-9\s-]{10,16}$/, 'Enter a valid 10-digit Indian phone number.')
      .optional(),
    cityPreference: z
      .string()
      .trim()
      .min(2)
      .max(64)
      .regex(/^[^<>]+$/, 'HTML or script tags are not permitted.')
      .optional()
  })
  .refine((obj) => Object.keys(obj).length > 0, {
    message: 'Provide at least one profile field to update.'
  });

const deleteProfileBodySchema = z.object({
  currentPassword: z.string().min(1, 'Current password is required to delete your account.').max(128)
});

function getClientIp(req) {
  const xff = req.header('x-forwarded-for');
  if (xff) return xff.split(',')[0].trim().slice(0, 64);
  return String(req.ip || req.socket?.remoteAddress || 'unknown').slice(0, 64);
}

function maskPhone(phone) {
  const digits = String(phone || '').replace(/\s+/g, '');
  if (digits.length < 4) return '****';
  return `${digits.slice(0, 3)}****${digits.slice(-3)}`;
}

function createProfileRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  // 1. GET OWN LIVE PROFILE + STATS
  router.get(
    '/',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    async (req, res, next) => {
      try {
        const user = await prisma.user.findUnique({
          where: { id: req.auth.userId },
          include: { userRoles: { include: { role: true } } }
        });
        if (!user || user.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'User profile not found.'));
        }

        const [listingsCount, favoritesCount, bookingsCount, unlocksCount, unreadNotificationsCount] =
          await Promise.all([
            prisma.property.count({ where: { ownerId: user.id, deletedAt: null } }),
            prisma.favorite.count({ where: { userId: user.id } }),
            prisma.booking.count({ where: { customerId: user.id } }),
            prisma.propertyUnlock.count({ where: { buyerId: user.id } }),
            prisma.notification.count({ where: { userId: user.id, isRead: false } })
          ]);

        const decryptedPhone = user.phoneEncrypted ? decryptField(user.phoneEncrypted) : '';
        const roles = (user.userRoles || []).map((ur) => ur.role?.name).filter(Boolean);

        return res.status(200).json({
          success: true,
          data: {
            id: user.id,
            fullName: user.fullName,
            email: user.email,
            phone: decryptedPhone,
            phoneMasked: maskPhone(decryptedPhone),
            cityPreference: user.cityPreference,
            isEmailVerified: user.isEmailVerified,
            accountStatus: user.accountStatus,
            roles,
            lastLoginAt: user.lastLoginAt,
            createdAt: user.createdAt,
            stats: {
              listingsCount,
              favoritesCount,
              bookingsCount,
              unlocksCount,
              unreadNotificationsCount
            }
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 2. UPDATE OWN PROFILE (Strict allowlist + explicit block on privileged fields)
  router.patch(
    '/',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    (req, res, next) => {
      const attemptedPrivileged = PRIVILEGED_PROFILE_FIELDS.filter(
        (key) => req.body && Object.prototype.hasOwnProperty.call(req.body, key)
      );
      if (attemptedPrivileged.length > 0) {
        return next(
          new AppError(
            403,
            'FORBIDDEN_FIELD_MODIFICATION',
            'Restricted account fields cannot be modified via profile update.'
          )
        );
      }
      return next();
    },
    validate({ body: updateProfileBodySchema }),
    async (req, res, next) => {
      try {
        const updateData = {};
        if (req.body.fullName !== undefined) updateData.fullName = req.body.fullName;
        if (req.body.cityPreference !== undefined) updateData.cityPreference = req.body.cityPreference;
        if (req.body.phone !== undefined) {
          updateData.phoneEncrypted = encryptField(req.body.phone);
        }

        const updated = await prisma.user.update({
          where: { id: req.auth.userId },
          data: updateData,
          include: { userRoles: { include: { role: true } } }
        });

        try {
          await prisma.auditLog.create({
            data: {
              actorId: req.auth.userId,
              action: 'PROFILE_UPDATED',
              entityType: 'USER',
              entityId: req.auth.userId,
              ipAddress: getClientIp(req),
              metadata: JSON.stringify({ fields: Object.keys(updateData) })
            }
          });
        } catch (err) {
          logger.warn('Non-fatal profile audit error', { code: err.code || 'AUDIT_ERR' });
        }

        const decryptedPhone = updated.phoneEncrypted ? decryptField(updated.phoneEncrypted) : '';
        const roles = (updated.userRoles || []).map((ur) => ur.role?.name).filter(Boolean);

        return res.status(200).json({
          success: true,
          data: {
            id: updated.id,
            fullName: updated.fullName,
            email: updated.email,
            phone: decryptedPhone,
            phoneMasked: maskPhone(decryptedPhone),
            cityPreference: updated.cityPreference,
            isEmailVerified: updated.isEmailVerified,
            accountStatus: updated.accountStatus,
            roles,
            updatedAt: updated.updatedAt
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. SOFT DELETE OWN ACCOUNT (Requires current password re-verification + revokes all tokens)
  router.delete(
    '/',
    limiters.authLimiter,
    authMiddleware.requireAuth,
    validate({ body: deleteProfileBodySchema }),
    async (req, res, next) => {
      try {
        const user = await prisma.user.findUnique({ where: { id: req.auth.userId } });
        if (!user || user.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'Account not found.'));
        }

        const validPassword = await verifyPassword(user.passwordHash, req.body.currentPassword);
        if (!validPassword) {
          return next(new AppError(401, 'INVALID_PASSWORD', 'Current password is incorrect.'));
        }

        await prisma.user.update({
          where: { id: user.id },
          data: {
            deletedAt: new Date(),
            accountStatus: 'DEACTIVATED'
          }
        });

        await prisma.refreshToken.updateMany({
          where: { userId: user.id, isRevoked: false },
          data: { isRevoked: true }
        });

        try {
          await prisma.auditLog.create({
            data: {
              actorId: user.id,
              action: 'PROFILE_SOFT_DELETED',
              entityType: 'USER',
              entityId: user.id,
              ipAddress: getClientIp(req)
            }
          });
        } catch (err) {
          logger.warn('Non-fatal profile delete audit error', { code: err.code || 'AUDIT_ERR' });
        }

        return res.status(200).json({
          success: true,
          deleted: true
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

function createUnlocksRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  // LIST AUTHENTICATED BUYER'S UNLOCKED PROPERTY CONTACTS (Persisted across devices)
  router.get(
    '/',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    async (req, res, next) => {
      try {
        const unlocks = await prisma.propertyUnlock.findMany({
          where: { buyerId: req.auth.userId },
          orderBy: { createdAt: 'desc' }
        });

        const propertyIds = unlocks.map((u) => u.propertyId).filter(Boolean);
        let propertyMap = new Map();
        if (propertyIds.length > 0) {
          const props = await prisma.property.findMany({
            where: { id: { in: propertyIds } },
            include: { owner: true }
          });
          propertyMap = new Map(props.map((p) => [p.id, p]));
        }

        const data = unlocks.map((u) => {
          const prop = u.propertyId ? propertyMap.get(u.propertyId) : null;
          const decryptedPhone = prop?.owner?.phoneEncrypted
            ? decryptField(prop.owner.phoneEncrypted)
            : u.ownerPhone;
          return {
            id: u.id,
            propertyId: u.propertyId,
            propertyTitle: prop?.title || u.propertyTitle,
            locality: prop?.locality || u.locality,
            city: prop?.city || 'Himmatnagar',
            fullAddress: prop?.fullAddress || `${u.locality}, Himmatnagar`,
            ownerName: prop?.owner?.fullName || u.ownerName,
            ownerPhone: decryptedPhone,
            ownerEmail: prop?.owner?.email || '',
            amountPaidInr: u.amountPaidInr,
            unlockedAt: u.createdAt
          };
        });

        return res.status(200).json({
          success: true,
          count: data.length,
          data
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = {
  createProfileRouter,
  createUnlocksRouter
};
