/**
 * HMT Estate — Phase 4 Server-Side Payments, Webhooks, Refunds & GST Invoices Routes
 * Routes:
 * - POST /api/v1/payments/orders             (Server-side Razorpay order creation; client amounts ignored)
 * - POST /api/v1/payments/verify             (HMAC-SHA256 signature verification + idempotent unlock/subscription + GST invoice)
 * - POST /api/v1/payments/webhook            (Raw-body X-Razorpay-Signature verification + webhookEventId idempotency)
 * - POST /api/v1/payments/:id/refund         (Admin-only full/partial refund + revokes unlock or deactivates subscription)
 * - GET  /api/v1/payments/mine               (Authenticated user's own payment & invoice history)
 * - GET  /api/v1/invoices/:paymentId         (IDOR-guarded GST tax invoice retrieval)
 */
const express = require('express');
const { z } = require('zod');
const { env } = require('../config/env');
const {
  PLAN_Catalog,
  resolveServerPlanPricing,
  generateInvoiceNumber
} = require('../lib/razorpay');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');
const { validate } = require('../middleware/validate');

const createOrderBodySchema = z.object({
  propertyId: z.string().uuid('Valid property ID is required.'),
  planType: z.enum(Object.keys(PLAN_Catalog), {
    errorMap: () => ({
      message:
        'planType must be OWNER_STANDARD_LISTING, OWNER_FEATURED_LISTING, or BUYER_CONTACT_UNLOCK.'
    })
  })
});

const verifyPaymentBodySchema = z.object({
  razorpayOrderId: z.string().trim().min(8).max(120),
  razorpayPaymentId: z.string().trim().min(8).max(120),
  razorpaySignature: z.string().trim().min(16).max(256)
});

const refundBodySchema = z.object({
  reason: z.string().trim().min(5, 'Refund reason must be at least 5 characters.').max(300),
  amountInr: z.number().int().min(1).optional()
});

const idParamSchema = z.object({
  id: z.string().uuid('Invalid payment ID.')
});

const paymentIdParamSchema = z.object({
  paymentId: z.string().uuid('Invalid payment ID.')
});

function getClientIp(req) {
  const xff = req.header('x-forwarded-for');
  if (xff) return xff.split(',')[0].trim().slice(0, 64);
  return String(req.ip || req.socket?.remoteAddress || 'unknown').slice(0, 64);
}

/**
 * Shared idempotent fulfillment engine used by both `/verify` and `/webhook` (`payment.captured`).
 * Ensures that even if both `/verify` and `/webhook` arrive for the same order,
 * the payment is captured once, invoice is generated once, and unlock/subscription is granted once.
 */
async function fulfillCapturedPayment({
  prisma,
  paymentRecord,
  razorpayPaymentId,
  razorpaySignature,
  webhookEventId,
  ipAddress
}) {
  // If already captured, return existing fulfillment idempotently
  if (paymentRecord.status === 'CAPTURED') {
    const existingInvoice = await prisma.invoice.findUnique({
      where: { paymentId: paymentRecord.id }
    });
    return {
      payment: paymentRecord,
      invoice: existingInvoice,
      alreadyCaptured: true
    };
  }

  // Guard against reusing a razorpayPaymentId that belongs to a different order
  if (razorpayPaymentId) {
    const conflict = await prisma.payment.findUnique({
      where: { razorpayPaymentId }
    });
    if (conflict && conflict.id !== paymentRecord.id) {
      throw new AppError(
        409,
        'DUPLICATE_PAYMENT_ID',
        'This Razorpay payment ID is already linked to another order.'
      );
    }
  }

  const updatedPayment = await prisma.payment.update({
    where: { id: paymentRecord.id },
    data: {
      razorpayPaymentId: razorpayPaymentId || paymentRecord.razorpayPaymentId,
      razorpaySignature: razorpaySignature || paymentRecord.razorpaySignature,
      ...(webhookEventId ? { webhookEventId } : {}),
      status: 'CAPTURED'
    }
  });

  const prop = await prisma.property.findUnique({
    where: { id: updatedPayment.propertyId },
    include: { owner: true }
  });
  const payer = await prisma.user.findUnique({
    where: { id: updatedPayment.userId }
  });

  // 1. Fulfill BUYER_CONTACT_UNLOCK -> upsert property_unlocks record
  if (updatedPayment.planType === 'BUYER_CONTACT_UNLOCK' && prop && payer) {
    const existingUnlock = await prisma.propertyUnlock.findUnique({
      where: {
        propertyId_buyerId: {
          propertyId: prop.id,
          buyerId: payer.id
        }
      }
    });
    if (!existingUnlock) {
      await prisma.propertyUnlock.create({
        data: {
          propertyId: prop.id,
          buyerId: payer.id,
          paymentId: updatedPayment.id,
          propertyTitle: prop.title,
          locality: prop.locality,
          ownerName: prop.owner?.fullName || prop.ownerName || 'Property Owner',
          ownerPhone: '',
          buyerName: payer.fullName,
          buyerEmail: payer.email,
          buyerPhone: '',
          amountPaidInr: updatedPayment.totalAmountInr,
          paymentMode: 'RAZORPAY',
          transactionId: updatedPayment.razorpayPaymentId || updatedPayment.razorpayOrderId
        }
      });
    }
  }

  // 2. Fulfill OWNER_STANDARD_LISTING or OWNER_FEATURED_LISTING -> activate property & create subscription
  if (
    (updatedPayment.planType === 'OWNER_STANDARD_LISTING' ||
      updatedPayment.planType === 'OWNER_FEATURED_LISTING') &&
    prop
  ) {
    const planMeta = PLAN_Catalog[updatedPayment.planType];
    const startsAt = new Date();
    const expiresAt = new Date(startsAt.getTime() + planMeta.validityDays * 24 * 60 * 60 * 1000);

    await prisma.property.update({
      where: { id: prop.id },
      data: {
        isFeatured: planMeta.isFeatured || prop.isFeatured,
        expiresAt
      }
    });

    const planRow = await prisma.listingPlan.upsert({
      where: { code: planMeta.code },
      update: {},
      create: {
        code: planMeta.code,
        name: planMeta.label,
        feeInr: updatedPayment.amountInr,
        validityDays: planMeta.validityDays,
        isFeatured: planMeta.isFeatured,
        isActive: true
      }
    });

    const existingSub = await prisma.listingSubscription.findUnique({
      where: { paymentId: updatedPayment.id }
    });
    if (!existingSub) {
      await prisma.listingSubscription.create({
        data: {
          propertyId: prop.id,
          planId: planRow.id,
          paymentId: updatedPayment.id,
          startsAt,
          expiresAt,
          status: 'ACTIVE'
        }
      });
    }
  }

  // 3. Create GST Tax Invoice idempotently
  let invoice = await prisma.invoice.findUnique({
    where: { paymentId: updatedPayment.id }
  });
  if (!invoice) {
    const invoiceNumber = generateInvoiceNumber(updatedPayment.id);
    invoice = await prisma.invoice.create({
      data: {
        invoiceNumber,
        paymentId: updatedPayment.id,
        gstinNumber: '24AABCV4910Q1Z4',
        pdfStorageKey: `invoices/${updatedPayment.userId}/${invoiceNumber}.pdf`
      }
    });
  }

  // 4. Send Notification & Audit Log
  try {
    await prisma.notification.create({
      data: {
        userId: updatedPayment.userId,
        title: 'Payment Confirmed & Invoice Issued',
        body: `Your payment of ₹${updatedPayment.totalAmountInr} (${updatedPayment.planType}) is confirmed. Invoice: ${invoice.invoiceNumber}.`,
        eventType: 'PAYMENT_CAPTURED'
      }
    });
    await prisma.auditLog.create({
      data: {
        actorId: updatedPayment.userId,
        action: 'PAYMENT_CAPTURED',
        entityType: 'PAYMENT',
        entityId: updatedPayment.id,
        ipAddress: ipAddress || 'system',
        metadata: JSON.stringify({
          planType: updatedPayment.planType,
          totalAmountInr: updatedPayment.totalAmountInr,
          razorpayOrderId: updatedPayment.razorpayOrderId,
          razorpayPaymentId: updatedPayment.razorpayPaymentId,
          invoiceNumber: invoice.invoiceNumber
        })
      }
    });
  } catch (err) {
    logger.warn('Non-fatal payment fulfillment notification/audit error', {
      code: err.code || 'AUDIT_ERR'
    });
  }

  return {
    payment: updatedPayment,
    invoice,
    alreadyCaptured: false
  };
}

function createPaymentsRouter({ prisma, authMiddleware, razorpayService, limiters }) {
  const router = express.Router();

  // 1. CREATE SERVER-SIDE RAZORPAY ORDER (Never trusts client-supplied amounts)
  router.post(
    '/orders',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ body: createOrderBodySchema }),
    async (req, res, next) => {
      try {
        const { propertyId, planType } = req.body;
        const planMeta = PLAN_Catalog[planType];

        const hasAllowedRole = req.auth.roles.some((r) => planMeta.allowedRoles.includes(r));
        if (!hasAllowedRole) {
          return next(
            new AppError(403, 'FORBIDDEN', `Your account role cannot purchase ${planType}.`)
          );
        }

        const prop = await prisma.property.findUnique({ where: { id: propertyId } });
        if (!prop || prop.deletedAt) {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found.'));
        }

        // Owner listing plans can only be purchased by the property's owner (or ADMIN)
        if (
          (planType === 'OWNER_STANDARD_LISTING' || planType === 'OWNER_FEATURED_LISTING') &&
          prop.ownerId !== req.auth.userId &&
          !req.auth.roles.includes('ADMIN')
        ) {
          return next(
            new AppError(
              403,
              'FORBIDDEN',
              'You can only purchase listing plans for properties you own.'
            )
          );
        }

        // Prevent duplicate contact unlock purchase if buyer already unlocked this property
        if (planType === 'BUYER_CONTACT_UNLOCK') {
          if (prop.ownerId === req.auth.userId) {
            return next(
              new AppError(400, 'SELF_UNLOCK_NOT_NEEDED', 'You already own this property.')
            );
          }
          const existingUnlock = await prisma.propertyUnlock.findUnique({
            where: {
              propertyId_buyerId: {
                propertyId: prop.id,
                buyerId: req.auth.userId
              }
            }
          });
          if (existingUnlock) {
            return next(
              new AppError(
                409,
                'ALREADY_UNLOCKED',
                'You have already unlocked the owner contact for this property.'
              )
            );
          }
        }

        const pricing = await resolveServerPlanPricing(prisma, planType);
        const receipt = `hmt_${planType.slice(0, 10).toLowerCase()}_${Date.now()}`;
        const rzpOrder = await razorpayService.createOrder({
          totalAmountPaise: pricing.totalAmountPaise,
          receipt,
          notes: {
            userId: req.auth.userId,
            propertyId: prop.id,
            planType: pricing.planCode
          }
        });

        const payment = await prisma.payment.create({
          data: {
            userId: req.auth.userId,
            propertyId: prop.id,
            razorpayOrderId: rzpOrder.id,
            planType: pricing.planCode,
            amountInr: pricing.amountInr,
            gstInr: pricing.gstInr,
            totalAmountInr: pricing.totalAmountInr,
            status: 'CREATED'
          }
        });

        await prisma.auditLog.create({
          data: {
            actorId: req.auth.userId,
            action: 'PAYMENT_ORDER_CREATED',
            entityType: 'PAYMENT',
            entityId: payment.id,
            ipAddress: getClientIp(req),
            metadata: JSON.stringify({
              razorpayOrderId: rzpOrder.id,
              planType: pricing.planCode,
              totalAmountInr: pricing.totalAmountInr
            })
          }
        });

        return res.status(201).json({
          success: true,
          data: {
            paymentId: payment.id,
            razorpayOrderId: rzpOrder.id,
            razorpayKeyId: env.razorpay.keyId || 'rzp_test_staging',
            currency: 'INR',
            planType: pricing.planCode,
            planLabel: pricing.planLabel,
            amountInr: pricing.amountInr,
            gstInr: pricing.gstInr,
            totalAmountInr: pricing.totalAmountInr,
            totalAmountPaise: pricing.totalAmountPaise,
            propertyId: prop.id,
            propertyTitle: prop.title
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 2. VERIFY RAZORPAY PAYMENT SIGNATURE & FULFILL ORDER IDEMPOTENTLY
  router.post(
    '/verify',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ body: verifyPaymentBodySchema }),
    async (req, res, next) => {
      try {
        const { razorpayOrderId, razorpayPaymentId, razorpaySignature } = req.body;
        const paymentRecord = await prisma.payment.findUnique({
          where: { razorpayOrderId }
        });
        if (!paymentRecord) {
          return next(new AppError(404, 'ORDER_NOT_FOUND', 'Payment order not found.'));
        }

        if (
          paymentRecord.userId !== req.auth.userId &&
          !req.auth.roles.includes('ADMIN')
        ) {
          return next(
            new AppError(403, 'FORBIDDEN', 'You do not have permission to verify this order.')
          );
        }

        if (paymentRecord.status === 'REFUNDED') {
          return next(
            new AppError(409, 'ORDER_REFUNDED', 'This order has already been refunded.')
          );
        }

        const isValidSig = razorpayService.verifyPaymentSignature(
          razorpayOrderId,
          razorpayPaymentId,
          razorpaySignature
        );
        if (!isValidSig) {
          logger.warn('Rejected invalid Razorpay payment signature', {
            requestId: req.requestId,
            userId: req.auth.userId,
            razorpayOrderId
          });
          return next(
            new AppError(
              400,
              'INVALID_PAYMENT_SIGNATURE',
              'Payment signature verification failed.'
            )
          );
        }

        const result = await fulfillCapturedPayment({
          prisma,
          paymentRecord,
          razorpayPaymentId,
          razorpaySignature,
          ipAddress: getClientIp(req)
        });

        return res.status(200).json({
          success: true,
          alreadyCaptured: result.alreadyCaptured,
          data: {
            paymentId: result.payment.id,
            razorpayOrderId: result.payment.razorpayOrderId,
            razorpayPaymentId: result.payment.razorpayPaymentId,
            planType: result.payment.planType,
            status: result.payment.status,
            amountInr: result.payment.amountInr,
            gstInr: result.payment.gstInr,
            totalAmountInr: result.payment.totalAmountInr,
            invoice: result.invoice
              ? {
                  id: result.invoice.id,
                  invoiceNumber: result.invoice.invoiceNumber,
                  gstinNumber: result.invoice.gstinNumber,
                  issuedAt: result.invoice.issuedAt
                }
              : null
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. RAZORPAY WEBHOOK HANDLER (Verifies X-Razorpay-Signature against rawBody + webhookEventId idempotency)
  router.post('/webhook', async (req, res, next) => {
    try {
      const signature = req.header('x-razorpay-signature') || '';
      const eventId =
        req.header('x-razorpay-event-id') || req.body?.event_id || req.body?.id || '';
      const rawBody = req.rawBody || JSON.stringify(req.body || {});

      if (!razorpayService.verifyWebhookSignature(rawBody, signature)) {
        logger.warn('Rejected invalid Razorpay webhook signature', {
          requestId: req.requestId
        });
        return next(
          new AppError(400, 'INVALID_WEBHOOK_SIGNATURE', 'Webhook signature verification failed.')
        );
      }

      if (!eventId || typeof eventId !== 'string') {
        return next(new AppError(400, 'MISSING_EVENT_ID', 'Webhook event ID is required.'));
      }

      // Check idempotency: has this exact webhookEventId already been processed?
      const alreadyProcessed = await prisma.payment.findUnique({
        where: { webhookEventId: eventId }
      });
      if (alreadyProcessed) {
        return res.status(200).json({
          success: true,
          idempotentReplay: true,
          paymentId: alreadyProcessed.id,
          status: alreadyProcessed.status
        });
      }

      const eventType = req.body?.event || '';
      const paymentEntity = req.body?.payload?.payment?.entity || {};
      const razorpayOrderId = paymentEntity.order_id;
      const razorpayPaymentId = paymentEntity.id;

      if (!razorpayOrderId) {
        return res.status(200).json({ success: true, ignored: true });
      }

      const paymentRecord = await prisma.payment.findUnique({
        where: { razorpayOrderId }
      });
      if (!paymentRecord) {
        return res.status(200).json({ success: true, ignored: true });
      }

      if (eventType === 'payment.captured' || eventType === 'order.paid') {
        // Verify amount in paise matches server order amount
        if (
          paymentEntity.amount !== undefined &&
          Number(paymentEntity.amount) !== paymentRecord.totalAmountInr * 100
        ) {
          logger.error('Webhook amount mismatch detected', {
            requestId: req.requestId,
            razorpayOrderId,
            expectedPaise: paymentRecord.totalAmountInr * 100,
            receivedPaise: paymentEntity.amount
          });
          return next(
            new AppError(400, 'WEBHOOK_AMOUNT_MISMATCH', 'Captured amount does not match order.')
          );
        }

        const result = await fulfillCapturedPayment({
          prisma,
          paymentRecord,
          razorpayPaymentId,
          webhookEventId: eventId,
          ipAddress: getClientIp(req)
        });

        return res.status(200).json({
          success: true,
          idempotentReplay: result.alreadyCaptured,
          paymentId: result.payment.id,
          status: result.payment.status
        });
      }

      if (eventType === 'payment.failed') {
        if (paymentRecord.status === 'CREATED') {
          await prisma.payment.update({
            where: { id: paymentRecord.id },
            data: {
              status: 'FAILED',
              webhookEventId: eventId
            }
          });
        }
        return res.status(200).json({
          success: true,
          paymentId: paymentRecord.id,
          status: 'FAILED'
        });
      }

      return res.status(200).json({ success: true, ignored: true });
    } catch (err) {
      return next(err);
    }
  });

  // 4. LIST CURRENT USER'S PAYMENTS & INVOICES
  router.get(
    '/mine',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    async (req, res, next) => {
      try {
        const payments = await prisma.payment.findMany({
          where: { userId: req.auth.userId },
          include: { invoice: true, property: true },
          orderBy: { createdAt: 'desc' }
        });

        return res.status(200).json({
          success: true,
          count: payments.length,
          data: payments.map((p) => ({
            id: p.id,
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
            invoice: p.invoice
              ? {
                  id: p.invoice.id,
                  invoiceNumber: p.invoice.invoiceNumber,
                  gstinNumber: p.invoice.gstinNumber,
                  issuedAt: p.invoice.issuedAt
                }
              : null,
            createdAt: p.createdAt
          }))
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 5. ADMIN REFUND ENDPOINT (Full or Partial Refund + Revokes Entitlement + Writes Audit Log)
  router.post(
    '/:id/refund',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    authMiddleware.requireRole('ADMIN'),
    validate({ params: idParamSchema, body: refundBodySchema }),
    async (req, res, next) => {
      try {
        const payment = await prisma.payment.findUnique({
          where: { id: req.params.id }
        });
        if (!payment) {
          return next(new AppError(404, 'NOT_FOUND', 'Payment record not found.'));
        }
        if (payment.status !== 'CAPTURED') {
          return next(
            new AppError(
              409,
              'INVALID_PAYMENT_STATE',
              `Only CAPTURED payments can be refunded (current status: ${payment.status}).`
            )
          );
        }

        const refundAmountInr =
          req.body.amountInr !== undefined ? req.body.amountInr : payment.totalAmountInr;
        if (refundAmountInr > payment.totalAmountInr) {
          return next(
            new AppError(
              400,
              'REFUND_EXCEEDS_PAYMENT',
              'Refund amount cannot exceed total captured amount.'
            )
          );
        }

        const rzpRefund = await razorpayService.issueRefund({
          razorpayPaymentId: payment.razorpayPaymentId || payment.razorpayOrderId,
          refundAmountPaise: refundAmountInr * 100,
          notes: {
            paymentId: payment.id,
            reason: req.body.reason,
            adminId: req.auth.userId
          }
        });

        const updated = await prisma.payment.update({
          where: { id: payment.id },
          data: {
            status: 'REFUNDED',
            refundId: rzpRefund.id,
            refundAmountInr,
            refundReason: req.body.reason,
            refundedAt: new Date()
          }
        });

        // Revoke unlock or subscription associated with the refunded payment
        if (payment.planType === 'BUYER_CONTACT_UNLOCK') {
          await prisma.propertyUnlock.deleteMany({
            where: {
              propertyId: payment.propertyId,
              buyerId: payment.userId
            }
          });
        } else {
          const sub = await prisma.listingSubscription.findUnique({
            where: { paymentId: payment.id }
          });
          if (sub) {
            await prisma.listingSubscription.update({
              where: { id: sub.id },
              data: { status: 'REFUNDED' }
            });
          }
          if (payment.planType === 'OWNER_FEATURED_LISTING') {
            await prisma.property.update({
              where: { id: payment.propertyId },
              data: { isFeatured: false }
            });
          }
        }

        await prisma.notification.create({
          data: {
            userId: payment.userId,
            title: 'Payment Refund Processed',
            body: `A refund of ₹${refundAmountInr} has been processed for order ${payment.razorpayOrderId}.`,
            eventType: 'PAYMENT_REFUNDED'
          }
        });

        await prisma.auditLog.create({
          data: {
            actorId: req.auth.userId,
            action: 'PAYMENT_REFUNDED',
            entityType: 'PAYMENT',
            entityId: payment.id,
            ipAddress: getClientIp(req),
            metadata: JSON.stringify({
              refundId: rzpRefund.id,
              refundAmountInr,
              reason: req.body.reason
            })
          }
        });

        return res.status(200).json({
          success: true,
          data: {
            paymentId: updated.id,
            status: updated.status,
            refundId: updated.refundId,
            refundAmountInr: updated.refundAmountInr,
            refundReason: updated.refundReason,
            refundedAt: updated.refundedAt
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

function createInvoicesRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  // GET GST TAX INVOICE FOR A CAPTURED PAYMENT (IDOR-guarded: Payer or ADMIN only)
  router.get(
    '/:paymentId',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ params: paymentIdParamSchema }),
    async (req, res, next) => {
      try {
        const payment = await prisma.payment.findUnique({
          where: { id: req.params.paymentId },
          include: { invoice: true, user: true, property: true }
        });
        if (!payment || !payment.invoice) {
          return next(new AppError(404, 'INVOICE_NOT_FOUND', 'GST invoice not found.'));
        }

        const isOwnerOrAdmin =
          payment.userId === req.auth.userId || req.auth.roles.includes('ADMIN');
        if (!isOwnerOrAdmin) {
          return next(
            new AppError(403, 'FORBIDDEN', 'You do not have permission to view this invoice.')
          );
        }

        return res.status(200).json({
          success: true,
          data: {
            invoiceId: payment.invoice.id,
            invoiceNumber: payment.invoice.invoiceNumber,
            issuedAt: payment.invoice.issuedAt,
            supplier: {
              legalName: 'HMT Estate Marketplace (Himmatnagar, Sabarkantha)',
              gstinNumber: payment.invoice.gstinNumber,
              state: 'Gujarat (24)',
              city: 'Himmatnagar'
            },
            customer: {
              userId: payment.userId,
              fullName: payment.user?.fullName || 'Verified User',
              email: payment.user?.email || ''
            },
            lineItem: {
              propertyId: payment.propertyId,
              propertyTitle: payment.property?.title || 'Himmatnagar Property',
              planType: payment.planType,
              sacCode: '997222',
              baseAmountInr: payment.amountInr,
              gstInr: payment.gstInr,
              totalAmountInr: payment.totalAmountInr
            },
            paymentStatus: payment.status,
            razorpayOrderId: payment.razorpayOrderId,
            razorpayPaymentId: payment.razorpayPaymentId,
            pdfStorageKey: payment.invoice.pdfStorageKey
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = {
  createPaymentsRouter,
  createInvoicesRouter,
  fulfillCapturedPayment
};
