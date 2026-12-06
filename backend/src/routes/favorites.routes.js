/**
 * HMT Estate — Phase 3 Persistent Favorites Routes (/api/v1/favorites/*)
 * Routes:
 * - GET    /api/v1/favorites              (list user's saved active properties across devices)
 * - POST   /api/v1/favorites/:propertyId  (idempotently save property to user's favorites)
 * - DELETE /api/v1/favorites/:propertyId  (idempotently remove property from user's favorites)
 */
const express = require('express');
const { z } = require('zod');
const { AppError } = require('../lib/errors');
const { validate } = require('../middleware/validate');
const { toPropertyDto } = require('./properties.routes');

const propertyIdParamSchema = z.object({
  propertyId: z.string().uuid('Invalid property ID.')
});

function createFavoritesRouter({ prisma, authMiddleware, limiters }) {
  const router = express.Router();

  // 1. LIST SAVED PROPERTIES (Persisted in PostgreSQL across reinstalls & devices)
  router.get(
    '/',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    async (req, res, next) => {
      try {
        const favorites = await prisma.favorite.findMany({
          where: { userId: req.auth.userId },
          include: {
            property: {
              include: { images: true }
            }
          },
          orderBy: { createdAt: 'desc' }
        });

        const activeProps = favorites
          .map((fav) => fav.property)
          .filter((p) => p && !p.deletedAt && p.moderationStatus === 'ACTIVE');

        let unlockedSet = new Set();
        if (activeProps.length > 0) {
          const unlocks = await prisma.propertyUnlock.findMany({
            where: {
              buyerId: req.auth.userId,
              propertyId: { in: activeProps.map((p) => p.id) }
            }
          });
          unlockedSet = new Set(unlocks.map((u) => u.propertyId));
        }

        const data = activeProps.map((prop) =>
          toPropertyDto(prop, {
            isSaved: true,
            isUnlocked: unlockedSet.has(prop.id),
            includeOwnerContact: false
          })
        );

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

  // 2. SAVE FAVORITE (Idempotent)
  router.post(
    '/:propertyId',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ params: propertyIdParamSchema }),
    async (req, res, next) => {
      try {
        const { propertyId } = req.params;
        const prop = await prisma.property.findUnique({ where: { id: propertyId } });
        if (!prop || prop.deletedAt || prop.moderationStatus !== 'ACTIVE') {
          return next(new AppError(404, 'NOT_FOUND', 'Property not found or unavailable.'));
        }

        const existing = await prisma.favorite.findUnique({
          where: { userId_propertyId: { userId: req.auth.userId, propertyId } }
        });

        if (existing) {
          return res.status(200).json({
            success: true,
            data: {
              propertyId,
              saved: true,
              createdAt: existing.createdAt
            }
          });
        }

        const created = await prisma.favorite.create({
          data: {
            userId: req.auth.userId,
            propertyId
          }
        });

        return res.status(201).json({
          success: true,
          data: {
            propertyId,
            saved: true,
            createdAt: created.createdAt
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. REMOVE FAVORITE (Idempotent)
  router.delete(
    '/:propertyId',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    validate({ params: propertyIdParamSchema }),
    async (req, res, next) => {
      try {
        const { propertyId } = req.params;
        await prisma.favorite.deleteMany({
          where: {
            userId: req.auth.userId,
            propertyId
          }
        });

        return res.status(200).json({
          success: true,
          data: {
            propertyId,
            saved: false
          }
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = { createFavoritesRouter };
