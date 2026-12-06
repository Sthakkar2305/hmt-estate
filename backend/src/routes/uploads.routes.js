/**
 * HMT Estate — Phase 3 Media Upload Pre-Signing Routes (/api/v1/uploads/*)
 */
const express = require('express');
const { z } = require('zod');
const { ALLOWED_IMAGE_MIME_TYPES, MAX_UPLOAD_BYTES } = require('../lib/storage');
const { validate } = require('../middleware/validate');

const presignBodySchema = z.object({
  mimeType: z.enum(Object.keys(ALLOWED_IMAGE_MIME_TYPES), {
    errorMap: () => ({ message: 'Only JPEG, PNG, and WebP property photos are supported.' })
  }),
  sizeBytes: z
    .number()
    .int()
    .min(1024, 'Image file is too small.')
    .max(MAX_UPLOAD_BYTES, 'Image file must be 5 MB or smaller.'),
  angleLabel: z.string().trim().min(1).max(64).optional().default('Camera Photo')
});

function createUploadsRouter({ authMiddleware, storageService, limiters }) {
  const router = express.Router();

  // Only authenticated Owners or Admins can request property media upload URLs
  router.post(
    '/presign',
    limiters.apiLimiter,
    authMiddleware.requireAuth,
    authMiddleware.requireRole('OWNER', 'ADMIN'),
    validate({ body: presignBodySchema }),
    async (req, res, next) => {
      try {
        const result = await storageService.createPresignedUpload({
          ownerId: req.auth.userId,
          mimeType: req.body.mimeType,
          sizeBytes: req.body.sizeBytes,
          angleLabel: req.body.angleLabel
        });
        return res.status(200).json({
          success: true,
          data: result
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = { createUploadsRouter };
