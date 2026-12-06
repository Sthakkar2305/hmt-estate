/**
 * HMT Estate — Phase 3 Real Site Visit Bookings Routes (/api/v1/bookings/*)
 * Routes:
 * - POST  /api/v1/bookings             (Buyer schedules visit linked to real propertyId & customerId)
 * - GET   /api/v1/bookings             (Scoped: Buyer sees own visits; Owner sees visits on own properties; Admin sees all)
 * - PATCH /api/v1/bookings/:id/status  (IDOR-guarded state transitions + rescheduling + real-time notifications)
 */
const express = require('express');
const { z } = require('zod');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');
const { validate } = require('../middleware/validate');

const VISIT_MODES = ['In-Person Guided Visit', 'Video Tour', 'Self-Guided Visit'];
const BOOKING_STATUSES = ['Pending', 'Confirmed', 'Rescheduled', 'Completed', 'Rejected', 'Cancelled'];
const TERMINAL_STATUSES = new Set(['Completed', 'Rejected', 'Cancelled']);

const createBookingBodySchema = z.object({
  propertyId: z.string().uuid('Valid property ID is required.'),
  visitDate: z
    .string()
    .trim()
    .regex(/^\d{4}-\d{2}-\d{2}$/, 'Visit date must be in YYYY-MM-DD format.'),
  timeSlot: z.string().trim().min(3, 'Time slot is required.').max(48),
  visitMode: z.enum(VISIT_MODES).optional().default('In-Person Guided Visit'),
  visitorAlias: z.string().trim().min(2).max(80).optional(),
  customerMessage: z.string().trim().max(500).optional().default('')
});

const listBookingsQuerySchema = z.object({
  scope: z.enum(['buyer', 'owner', 'all']).optional(),
  status: z.enum(BOOKING_STATUSES).optional(),
  limit: z.preprocess(
    (v) => (v === undefined || v === '' ? undefined : Number(v)),
    z.number().int().min(1).max(100).optional().default(50)
  )
});

const idParamSchema = z.object({
  id: z.string().uuid('Invalid booking ID.')
});

const updateBookingStatusBodySchema = z
  .object({
    status: z.enum(['Confirmed', 'Rescheduled', 'Completed', 'Rejected', 'Cancelled']),
    ownerNote: z.string().trim().max(500).optional(),
    visitDate: z
      .string()
      .trim()
      .regex(/^\d{4}-\d{2}-\d{2}$/, 'Visit date must be in YYYY-MM-DD format.')
      .optional(),
    timeSlot: z.string().trim().min(3).max(48).optional()
  })
  .superRefine((data, ctx) => {
    if (data.status === 'Rescheduled' && (!data.visitDate || !data.timeSlot)) {
      ctx.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['visitDate'],
        message: 'Rescheduling requires both a new visitDate and timeSlot.'
      });
    }
  });

function getClientIp(req) {
  const xff = req.header('x-forwarded-for');
  if (xff) return xff.split(',')[0].trim().slice(0, 64);
  return String(req.ip || req.socket?.remoteAddress || 'unknown').slice(0, 64);
}

function toBookingDto(booking) {
  return {
    id: booking.id,
    propertyId: booking.propertyId,
    customerId: booking.customerId,
    propertyTitle: booking.propertyTitle || booking.property?.title || '',
    localityAndCity:
      booking.localityAndCity ||
      (booking.property ? `${booking.property.locality}, ${booking.property.city}` : 'Himmatnagar'),
    visitorAlias: booking.visitorAlias,
    visitDate: booking.visitDate,
    timeSlot: booking.timeSlot,
    visitMode: booking.visitMode,
    customerMessage: booking.customerMessage || '',
    ownerNote: booking.ownerNote || '',
    status: booking.status,
    createdAt: booking.createdAt,
    updatedAt: booking.updatedAt
  };
}

function createBookingsRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  async function notifyUser({ userId, title, body, eventType }) {
    try {
      await prisma.notification.create({
        data: { userId, title, body, eventType }
      });
    } catch (err) {
      logger.warn('Non-fatal booking notification error', { eventType, code: err.code || 'NOTIFY_ERR' });
    }
  }

  async function writeAudit({ actorId, action, entityId, ipAddress, metadata }) {
    try {
      await prisma.auditLog.create({
        data: {
          actorId,
          action,
          entityType: 'BOOKING',
          entityId,
          ipAddress,
          metadata: metadata ? JSON.stringify(metadata) : null
        }
      });
    } catch (err) {
      logger.warn('Non-fatal booking audit error', { action, code: err.code || 'AUDIT_ERR' });
    }
  }

  // 1. SCHEDULE SITE VISIT BOOKING
  router.post(
    '/',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ body: createBookingBodySchema }),
    async (req, res, next) => {
      try {
        const body = req.body;
        const prop = await prisma.property.findUnique({ where: { id: body.propertyId } });
        if (!prop || prop.deletedAt || prop.moderationStatus !== 'ACTIVE') {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found or unavailable for visits.'));
        }

        if (prop.ownerId === req.auth.userId) {
          return next(
            new AppError(400, 'SELF_BOOKING_NOT_ALLOWED', 'You cannot schedule a site visit on your own property.')
          );
        }

        const duplicate = await prisma.booking.findFirst({
          where: {
            propertyId: prop.id,
            customerId: req.auth.userId,
            visitDate: body.visitDate,
            timeSlot: body.timeSlot
          }
        });
        if (duplicate) {
          return next(
            new AppError(
              409,
              'DUPLICATE_BOOKING',
              'You already have a visit scheduled for this property and time slot.'
            )
          );
        }

        const customer = await prisma.user.findUnique({ where: { id: req.auth.userId } });
        const visitorAlias = body.visitorAlias || customer?.fullName || 'Verified Buyer';

        const created = await prisma.booking.create({
          data: {
            propertyId: prop.id,
            customerId: req.auth.userId,
            propertyTitle: prop.title,
            localityAndCity: `${prop.locality}, ${prop.city}`,
            visitorAlias,
            visitDate: body.visitDate,
            timeSlot: body.timeSlot,
            visitMode: body.visitMode,
            customerMessage: body.customerMessage || null,
            status: 'Pending'
          }
        });

        await notifyUser({
          userId: prop.ownerId,
          title: 'New Site Visit Request',
          body: `${visitorAlias} requested a ${body.visitMode} for "${prop.title}" on ${body.visitDate} (${body.timeSlot}).`,
          eventType: 'BOOKING_CREATED'
        });

        await writeAudit({
          actorId: req.auth.userId,
          action: 'BOOKING_CREATED',
          entityId: created.id,
          ipAddress: getClientIp(req),
          metadata: { propertyId: prop.id, visitDate: body.visitDate, timeSlot: body.timeSlot }
        });

        return res.status(201).json({
          success: true,
          data: toBookingDto(created)
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 2. LIST BOOKINGS (Strictly scoped to Buyer / Property Owner / Admin)
  router.get(
    '/',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ query: listBookingsQuerySchema }),
    async (req, res, next) => {
      try {
        const roles = req.auth.roles || [];
        const isAdmin = roles.includes('ADMIN');
        const isOwner = roles.includes('OWNER');
        const requestedScope = req.query.scope || (isOwner && !roles.includes('USER') ? 'owner' : 'buyer');

        if (requestedScope === 'all' && !isAdmin) {
          return next(new AppError(403, 'FORBIDDEN', 'Admin role required to list all platform bookings.'));
        }
        if (requestedScope === 'owner' && !isOwner && !isAdmin) {
          return next(new AppError(403, 'FORBIDDEN', 'Owner role required to view property visit requests.'));
        }

        const where = {};
        if (req.query.status) {
          where.status = req.query.status;
        }

        if (requestedScope === 'buyer') {
          where.customerId = req.auth.userId;
        } else if (requestedScope === 'owner') {
          const ownedProps = await prisma.property.findMany({
            where: { ownerId: req.auth.userId, deletedAt: null }
          });
          const ownedIds = ownedProps.map((p) => p.id);
          if (ownedIds.length === 0) {
            return res.status(200).json({ success: true, scope: 'owner', count: 0, data: [] });
          }
          where.propertyId = { in: ownedIds };
        }

        const rows = await prisma.booking.findMany({
          where,
          orderBy: { createdAt: 'desc' },
          take: req.query.limit
        });

        return res.status(200).json({
          success: true,
          scope: requestedScope,
          count: rows.length,
          data: rows.map(toBookingDto)
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. UPDATE BOOKING STATUS (IDOR-guarded + Role-specific State Machine)
  router.patch(
    '/:id/status',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ params: idParamSchema, body: updateBookingStatusBodySchema }),
    async (req, res, next) => {
      try {
        const booking = await prisma.booking.findUnique({ where: { id: req.params.id } });
        if (!booking) {
          return next(new AppError(404, 'NOT_FOUND', 'Booking not found.'));
        }

        const prop = await prisma.property.findUnique({ where: { id: booking.propertyId } });
        if (!prop) {
          return next(new AppError(404, 'NOT_FOUND', 'Associated property not found.'));
        }

        const isAdmin = req.auth.roles.includes('ADMIN');
        const isBuyer = booking.customerId === req.auth.userId;
        const isPropertyOwner = prop.ownerId === req.auth.userId;

        if (!isBuyer && !isPropertyOwner && !isAdmin) {
          return next(new AppError(403, 'FORBIDDEN', 'You do not have permission to update this booking.'));
        }

        if (TERMINAL_STATUSES.has(booking.status) && !isAdmin) {
          return next(
            new AppError(
              409,
              'INVALID_STATE_TRANSITION',
              `Booking is already ${booking.status} and cannot be modified.`
            )
          );
        }

        const nextStatus = req.body.status;
        const buyerAllowed = new Set(['Cancelled', 'Rescheduled']);
        const ownerAllowed = new Set(['Confirmed', 'Rejected', 'Completed', 'Cancelled']);

        if (isBuyer && !isPropertyOwner && !isAdmin && !buyerAllowed.has(nextStatus)) {
          return next(
            new AppError(
              403,
              'FORBIDDEN_STATUS_CHANGE',
              'Buyers may only cancel or reschedule their own site visits.'
            )
          );
        }

        if (isPropertyOwner && !isBuyer && !isAdmin && !ownerAllowed.has(nextStatus)) {
          return next(
            new AppError(
              403,
              'FORBIDDEN_STATUS_CHANGE',
              'Property owners may confirm, reject, complete, or cancel visit requests.'
            )
          );
        }

        if (nextStatus === 'Completed' && booking.status !== 'Confirmed' && !isAdmin) {
          return next(
            new AppError(
              409,
              'INVALID_STATE_TRANSITION',
              'Only confirmed bookings can be marked as completed.'
            )
          );
        }

        const updateData = { status: nextStatus };
        if (req.body.ownerNote !== undefined && (isPropertyOwner || isAdmin)) {
          updateData.ownerNote = req.body.ownerNote;
        }
        if (nextStatus === 'Rescheduled') {
          updateData.visitDate = req.body.visitDate;
          updateData.timeSlot = req.body.timeSlot;
        }

        const updated = await prisma.booking.update({
          where: { id: booking.id },
          data: updateData
        });

        // Notify the counterpart in real time
        if (isPropertyOwner || (isAdmin && !isBuyer)) {
          await notifyUser({
            userId: booking.customerId,
            title: `Site Visit ${nextStatus}`,
            body: `Your visit for "${booking.propertyTitle}" on ${updated.visitDate} is now ${nextStatus}.`,
            eventType: `BOOKING_${nextStatus.toUpperCase()}`
          });
        } else if (isBuyer) {
          await notifyUser({
            userId: prop.ownerId,
            title: `Buyer ${nextStatus} Site Visit`,
            body: `${booking.visitorAlias} marked the visit for "${booking.propertyTitle}" as ${nextStatus}.`,
            eventType: `BOOKING_${nextStatus.toUpperCase()}`
          });
        }

        await writeAudit({
          actorId: req.auth.userId,
          action: 'BOOKING_STATUS_UPDATED',
          entityId: updated.id,
          ipAddress: getClientIp(req),
          metadata: { from: booking.status, to: nextStatus }
        });

        return res.status(200).json({
          success: true,
          data: toBookingDto(updated)
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = { createBookingsRouter };
