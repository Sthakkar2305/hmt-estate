/**
 * HMT Estate — Phase 4 Live Admin Moderation, User Suspension, Revenue & Audit Log Routes (/api/v1/admin/*)
 * Every endpoint is strictly gated behind `requireAuth` + `requireRole('ADMIN')`.
 * Every administrative mutation writes an immutable record to `audit_logs`.
 * Routes:
 * - GET   /api/v1/admin/overview                  (Live PostgreSQL KPIs, revenue breakdown, moderation & booking counts)
 * - GET   /api/v1/admin/properties                (Filterable live property moderation queue across all statuses)
 * - PATCH /api/v1/admin/properties/:id/moderate   (Approve / Reject / Deactivate / Toggle Featured + notify owner + audit log)
 * - GET   /api/v1/admin/users                     (Live user directory with masked phone, roles, status & listing counts)
 * - PATCH /api/v1/admin/users/:id/status          (Suspend or Reactivate user; suspending revokes all refresh tokens & deactivates active listings)
 * - GET   /api/v1/admin/payments                  (Live payment ledger with invoice numbers & refund status)
 * - GET   /api/v1/admin/audit-logs                (Paginated immutable security & moderation audit trail)
 * - GET   /api/v1/admin/settings                  (Live platform fee & GST configuration from admin_settings)
 * - PUT   /api/v1/admin/settings                  (Update allowlisted platform fee settings + write audit log)
 */
const express = require('express');
const { z } = require('zod');
const { decryptField } = require('../lib/crypto');
const { DEFAULT_FEE_SETTINGS } = require('../lib/razorpay');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');
const { validate } = require('../middleware/validate');
const { toPropertyDto } = require('./properties.routes');

const ALLOWED_SETTING_KEYS = [
  'OWNER_LISTING_FEE_INR',
  'OWNER_FEATURED_FEE_INR',
  'BUYER_CONTACT_UNLOCK_FEE_INR',
  'GST_PERCENT',
  'PLATFORM_GSTIN'
];

const listPropertiesQuerySchema = z.object({
  moderationStatus: z
    .enum(['ALL', 'PENDING_APPROVAL', 'ACTIVE', 'REJECTED', 'DEACTIVATED'])
    .optional()
    .default('ALL'),
  limit: z.preprocess(
    (v) => (v === undefined || v === '' ? undefined : Number(v)),
    z.number().int().min(1).max(100).optional().default(50)
  )
});

const moderatePropertyBodySchema = z
  .object({
    moderationStatus: z.enum(['ACTIVE', 'REJECTED', 'DEACTIVATED', 'PENDING_APPROVAL']).optional(),
    rejectionReason: z.string().trim().max(300).optional().nullable(),
    isFeatured: z.boolean().optional(),
    isVerified: z.boolean().optional()
  })
  .superRefine((data, ctx) => {
    if (
      data.moderationStatus === undefined &&
      data.isFeatured === undefined &&
      data.isVerified === undefined
    ) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        message: 'Provide at least one moderation field (moderationStatus, isFeatured, or isVerified).'
      });
    }
    if (
      data.moderationStatus === 'REJECTED' &&
      (!data.rejectionReason || data.rejectionReason.trim().length < 5)
    ) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['rejectionReason'],
        message: 'Rejection reason (minimum 5 characters) is required when rejecting a property.'
      });
    }
  });

const listUsersQuerySchema = z.object({
  status: z.enum(['ALL', 'ACTIVE', 'SUSPENDED', 'DEACTIVATED']).optional().default('ALL'),
  query: z.string().trim().max(120).optional(),
  limit: z.preprocess(
    (v) => (v === undefined || v === '' ? undefined : Number(v)),
    z.number().int().min(1).max(100).optional().default(50)
  )
});

const updateUserStatusBodySchema = z.object({
  accountStatus: z.enum(['ACTIVE', 'SUSPENDED']),
  reason: z.string().trim().min(5, 'Reason must be at least 5 characters.').max(300)
});

const listAuditQuerySchema = z.object({
  entityType: z.string().trim().max(40).optional(),
  action: z.string().trim().max(64).optional(),
  limit: z.preprocess(
    (v) => (v === undefined || v === '' ? undefined : Number(v)),
    z.number().int().min(1).max(200).optional().default(50)
  )
});

const updateSettingsBodySchema = z.object({
  OWNER_LISTING_FEE_INR: z.number().int().min(100).max(100000).optional(),
  OWNER_FEATURED_FEE_INR: z.number().int().min(100).max(200000).optional(),
  BUYER_CONTACT_UNLOCK_FEE_INR: z.number().int().min(10).max(10000).optional(),
  GST_PERCENT: z.number().int().min(0).max(28).optional(),
  PLATFORM_GSTIN: z.string().trim().min(10).max(20).optional()
});

const idParamSchema = z.object({
  id: z.string().uuid('Invalid resource ID.')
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

function createAdminRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  // Enforce ADMIN authentication on every /api/v1/admin/* route
  router.use(limiters.apiLimiter, authMiddleware.requireAuth, authMiddleware.requireRole('ADMIN'));

  async function writeAdminAudit({ actorId, action, entityType, entityId, ipAddress, metadata }) {
    try {
      await prisma.auditLog.create({
        data: {
          actorId,
          action,
          entityType,
          entityId,
          ipAddress,
          metadata: metadata ? JSON.stringify(metadata) : null
        }
      });
    } catch (err) {
      logger.warn('Non-fatal admin audit log write error', {
        action,
        code: err.code || 'AUDIT_ERR'
      });
    }
  }

  // 1. LIVE ADMIN DASHBOARD OVERVIEW & REVENUE METRICS
  router.get('/overview', async (req, res, next) => {
    try {
      const [allUsers, allProperties, allBookings, allPayments, allUnlocks, recentAudits] =
        await Promise.all([
          prisma.user.findMany({ where: { deletedAt: null } }),
          prisma.property.findMany({ where: { deletedAt: null } }),
          prisma.booking.findMany(),
          prisma.payment.findMany(),
          prisma.propertyUnlock.findMany(),
          prisma.auditLog.findMany({ orderBy: { createdAt: 'desc' }, take: 10 })
        ]);

      const activeUsersCount = allUsers.filter((u) => u.accountStatus === 'ACTIVE').length;
      const suspendedUsersCount = allUsers.filter((u) => u.accountStatus === 'SUSPENDED').length;

      const activePropertiesCount = allProperties.filter(
        (p) => p.moderationStatus === 'ACTIVE'
      ).length;
      const pendingPropertiesCount = allProperties.filter(
        (p) => p.moderationStatus === 'PENDING_APPROVAL'
      ).length;
      const rejectedPropertiesCount = allProperties.filter(
        (p) => p.moderationStatus === 'REJECTED'
      ).length;
      const featuredPropertiesCount = allProperties.filter(
        (p) => p.moderationStatus === 'ACTIVE' && p.isFeatured
      ).length;

      const capturedPayments = allPayments.filter((p) => p.status === 'CAPTURED');
      const refundedPayments = allPayments.filter((p) => p.status === 'REFUNDED');

      const ownerListingRevenueInr = capturedPayments
        .filter((p) => p.planType !== 'BUYER_CONTACT_UNLOCK')
        .reduce((sum, p) => sum + Number(p.totalAmountInr || 0), 0);

      const buyerUnlockRevenueInr = capturedPayments
        .filter((p) => p.planType === 'BUYER_CONTACT_UNLOCK')
        .reduce((sum, p) => sum + Number(p.totalAmountInr || 0), 0);

      const totalGstCollectedInr = capturedPayments.reduce(
        (sum, p) => sum + Number(p.gstInr || 0),
        0
      );

      const totalRefundedInr = refundedPayments.reduce(
        (sum, p) => sum + Number(p.refundAmountInr || p.totalAmountInr || 0),
        0
      );

      return res.status(200).json({
        success: true,
        data: {
          users: {
            total: allUsers.length,
            active: activeUsersCount,
            suspended: suspendedUsersCount
          },
          properties: {
            total: allProperties.length,
            active: activePropertiesCount,
            pendingModeration: pendingPropertiesCount,
            rejected: rejectedPropertiesCount,
            featured: featuredPropertiesCount
          },
          bookings: {
            total: allBookings.length,
            pending: allBookings.filter((b) => b.status === 'Pending').length,
            confirmed: allBookings.filter((b) => b.status === 'Confirmed').length,
            completed: allBookings.filter((b) => b.status === 'Completed').length
          },
          revenue: {
            capturedOrdersCount: capturedPayments.length,
            refundedOrdersCount: refundedPayments.length,
            unlocksCount: allUnlocks.length,
            ownerListingRevenueInr,
            buyerUnlockRevenueInr,
            totalGrossRevenueInr: ownerListingRevenueInr + buyerUnlockRevenueInr,
            totalGstCollectedInr,
            totalRefundedInr
          },
          recentAudits
        }
      });
    } catch (err) {
      return next(err);
    }
  });

  // 2. LIST PROPERTIES FOR MODERATION
  router.get(
    '/properties',
    validate({ query: listPropertiesQuerySchema }),
    async (req, res, next) => {
      try {
        const where = { deletedAt: null };
        if (req.query.moderationStatus && req.query.moderationStatus !== 'ALL') {
          where.moderationStatus = req.query.moderationStatus;
        }

        const rows = await prisma.property.findMany({
          where,
          include: { images: true, owner: true },
          orderBy: { updatedAt: 'desc' },
          take: req.query.limit
        });

        return res.status(200).json({
          success: true,
          count: rows.length,
          data: rows.map((p) => toPropertyDto(p, { includeOwnerContact: true, isUnlocked: true }))
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. MODERATE PROPERTY (Approve / Reject / Deactivate / Feature + Notify Owner + Audit Log)
  router.patch(
    '/properties/:id/moderate',
    validate({ params: idParamSchema, body: moderatePropertyBodySchema }),
    async (req, res, next) => {
      try {
        const existing = await prisma.property.findUnique({
          where: { id: req.params.id },
          include: { images: true, owner: true }
        });
        if (!existing || existing.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found.'));
        }

        const updateData = {};
        if (req.body.moderationStatus !== undefined) {
          updateData.moderationStatus = req.body.moderationStatus;
          if (req.body.moderationStatus === 'ACTIVE') {
            updateData.isVerified = true;
            updateData.rejectionReason = null;
          } else if (req.body.moderationStatus === 'REJECTED') {
            updateData.isVerified = false;
            updateData.rejectionReason = req.body.rejectionReason.trim();
          }
        }
        if (req.body.isFeatured !== undefined) {
          updateData.isFeatured = req.body.isFeatured;
        }
        if (req.body.isVerified !== undefined) {
          updateData.isVerified = req.body.isVerified;
        }

        const updated = await prisma.property.update({
          where: { id: existing.id },
          data: updateData,
          include: { images: true, owner: true }
        });

        // Notify property owner of moderation decision
        if (req.body.moderationStatus) {
          const statusMsg =
            req.body.moderationStatus === 'ACTIVE'
              ? `Your listing "${updated.title}" has been approved and is now live in Himmatnagar.`
              : req.body.moderationStatus === 'REJECTED'
                ? `Your listing "${updated.title}" was rejected: ${updated.rejectionReason}`
                : `Your listing "${updated.title}" status was updated to ${updated.moderationStatus}.`;

          try {
            await prisma.notification.create({
              data: {
                userId: updated.ownerId,
                title: `Property Moderation: ${updated.moderationStatus}`,
                body: statusMsg,
                eventType: `PROPERTY_MODERATED_${updated.moderationStatus}`
              }
            });
          } catch (_) {
            // Non-fatal
          }
        }

        await writeAdminAudit({
          actorId: req.auth.userId,
          action: 'ADMIN_PROPERTY_MODERATED',
          entityType: 'PROPERTY',
          entityId: updated.id,
          ipAddress: getClientIp(req),
          metadata: {
            previousStatus: existing.moderationStatus,
            newStatus: updated.moderationStatus,
            isFeatured: updated.isFeatured,
            rejectionReason: updated.rejectionReason || null
          }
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

  // 4. LIST USERS FOR ADMIN MANAGEMENT
  router.get('/users', validate({ query: listUsersQuerySchema }), async (req, res, next) => {
    try {
      const allUsers = await prisma.user.findMany({
        where: { deletedAt: null },
        include: { userRoles: { include: { role: true } } },
        orderBy: { createdAt: 'desc' }
      });

      const filtered = allUsers
        .filter((u) => {
          if (req.query.status !== 'ALL' && u.accountStatus !== req.query.status) return false;
          if (req.query.query) {
            const q = req.query.query.toLowerCase();
            return (
              String(u.fullName || '').toLowerCase().includes(q) ||
              String(u.email || '').toLowerCase().includes(q)
            );
          }
          return true;
        })
        .slice(0, req.query.limit);

      const data = filtered.map((u) => {
        const plainPhone = u.phoneEncrypted ? decryptField(u.phoneEncrypted) : '';
        const roles = (u.userRoles || []).map((ur) => ur.role?.name).filter(Boolean);
        return {
          id: u.id,
          fullName: u.fullName,
          email: u.email,
          phoneMasked: maskPhone(plainPhone),
          roles,
          isEmailVerified: u.isEmailVerified,
          accountStatus: u.accountStatus,
          cityPreference: u.cityPreference,
          lastLoginAt: u.lastLoginAt,
          createdAt: u.createdAt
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
  });

  // 5. SUSPEND OR REACTIVATE USER ACCOUNT (Revokes refresh tokens + deactivates active listings on suspension)
  router.patch(
    '/users/:id/status',
    validate({ params: idParamSchema, body: updateUserStatusBodySchema }),
    async (req, res, next) => {
      try {
        if (req.params.id === req.auth.userId) {
          return next(
            new AppError(400, 'SELF_SUSPENSION_BLOCKED', 'Admins cannot suspend their own account.')
          );
        }

        const targetUser = await prisma.user.findUnique({
          where: { id: req.params.id },
          include: { userRoles: { include: { role: true } } }
        });
        if (!targetUser || targetUser.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'User not found.'));
        }

        const targetRoles = (targetUser.userRoles || []).map((ur) => ur.role?.name);
        if (targetRoles.includes('ADMIN') && req.body.accountStatus === 'SUSPENDED') {
          return next(
            new AppError(403, 'ADMIN_PROTECTION', 'Other administrator accounts cannot be suspended via this endpoint.')
          );
        }

        const updatedUser = await prisma.user.update({
          where: { id: targetUser.id },
          data: {
            accountStatus: req.body.accountStatus
          }
        });

        let revokedTokensCount = 0;
        let deactivatedListingsCount = 0;

        if (req.body.accountStatus === 'SUSPENDED') {
          // Immediately revoke all active refresh tokens so user sessions terminate
          const revokeRes = await prisma.refreshToken.updateMany({
            where: { userId: targetUser.id, isRevoked: false },
            data: { isRevoked: true }
          });
          revokedTokensCount = revokeRes?.count || 0;

          // Deactivate any active listings owned by the suspended user
          const ownedActive = await prisma.property.findMany({
            where: { ownerId: targetUser.id, deletedAt: null, moderationStatus: 'ACTIVE' }
          });
          for (const prop of ownedActive) {
            await prisma.property.update({
              where: { id: prop.id },
              data: { moderationStatus: 'DEACTIVATED' }
            });
            deactivatedListingsCount++;
          }
        }

        await writeAdminAudit({
          actorId: req.auth.userId,
          action:
            req.body.accountStatus === 'SUSPENDED'
              ? 'ADMIN_USER_SUSPENDED'
              : 'ADMIN_USER_REACTIVATED',
          entityType: 'USER',
          entityId: targetUser.id,
          ipAddress: getClientIp(req),
          metadata: {
            previousStatus: targetUser.accountStatus,
            newStatus: updatedUser.accountStatus,
            reason: req.body.reason,
            revokedTokensCount,
            deactivatedListingsCount
          }
        });

        return res.status(200).json({
          success: true,
          data: {
            id: updatedUser.id,
            email: updatedUser.email,
            accountStatus: updatedUser.accountStatus,
            revokedTokensCount,
            deactivatedListingsCount
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 6. LIST PLATFORM PAYMENTS & INVOICES
  router.get('/payments', async (req, res, next) => {
    try {
      const payments = await prisma.payment.findMany({
        include: { invoice: true, user: true, property: true },
        orderBy: { createdAt: 'desc' },
        take: 100
      });

      return res.status(200).json({
        success: true,
        count: payments.length,
        data: payments.map((p) => ({
          id: p.id,
          userId: p.userId,
          userEmail: p.user?.email || '',
          userName: p.user?.fullName || '',
          propertyId: p.propertyId,
          propertyTitle: p.property?.title || 'Himmatnagar Property',
          razorpayOrderId: p.razorpayOrderId,
          razorpayPaymentId: p.razorpayPaymentId,
          planType: p.planType,
          amountInr: p.amountInr,
          gstInr: p.gstInr,
          totalAmountInr: p.totalAmountInr,
          status: p.status,
          refundId: p.refundId,
          refundAmountInr: p.refundAmountInr,
          refundReason: p.refundReason,
          refundedAt: p.refundedAt,
          invoiceNumber: p.invoice?.invoiceNumber || null,
          createdAt: p.createdAt
        }))
      });
    } catch (err) {
      return next(err);
    }
  });

  // 7. LIST IMMUTABLE SECURITY & MODERATION AUDIT LOGS
  router.get('/audit-logs', validate({ query: listAuditQuerySchema }), async (req, res, next) => {
    try {
      const allLogs = await prisma.auditLog.findMany({
        orderBy: { createdAt: 'desc' },
        take: req.query.limit
      });

      const filtered = allLogs.filter((log) => {
        if (req.query.entityType && log.entityType !== req.query.entityType) return false;
        if (req.query.action && log.action !== req.query.action) return false;
        return true;
      });

      return res.status(200).json({
        success: true,
        count: filtered.length,
        data: filtered
      });
    } catch (err) {
      return next(err);
    }
  });

  // 8. GET & UPDATE PLATFORM FEE SETTINGS (admin_settings table)
  router.get('/settings', async (req, res, next) => {
    try {
      const rows = await prisma.adminSetting.findMany();
      const map = { ...DEFAULT_FEE_SETTINGS };
      for (const r of rows) {
        if (ALLOWED_SETTING_KEYS.includes(r.key)) {
          map[r.key] = r.key === 'PLATFORM_GSTIN' ? r.value : Number(r.value);
        }
      }
      return res.status(200).json({
        success: true,
        data: map
      });
    } catch (err) {
      return next(err);
    }
  });

  router.put(
    '/settings',
    validate({ body: updateSettingsBodySchema }),
    async (req, res, next) => {
      try {
        const updatedKeys = [];
        for (const key of ALLOWED_SETTING_KEYS) {
          if (req.body[key] !== undefined) {
            await prisma.adminSetting.upsert({
              where: { key },
              update: { value: String(req.body[key]) },
              create: {
                key,
                value: String(req.body[key]),
                description: `Configured ${key}`
              }
            });
            updatedKeys.push(key);
          }
        }

        await writeAdminAudit({
          actorId: req.auth.userId,
          action: 'ADMIN_SETTINGS_UPDATED',
          entityType: 'ADMIN_SETTINGS',
          entityId: 'GLOBAL',
          ipAddress: getClientIp(req),
          metadata: { updatedKeys, values: req.body }
        });

        const rows = await prisma.adminSetting.findMany();
        const map = { ...DEFAULT_FEE_SETTINGS };
        for (const r of rows) {
          if (ALLOWED_SETTING_KEYS.includes(r.key)) {
            map[r.key] = r.key === 'PLATFORM_GSTIN' ? r.value : Number(r.value);
          }
        }

        return res.status(200).json({
          success: true,
          data: map
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = { createAdminRouter };
