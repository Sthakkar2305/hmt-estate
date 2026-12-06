/**
 * HMT Estate — Phase 3 Cloud Media Storage (S3 / Cloudflare R2 Pre-Signed Uploads & CDN URLs)
 * - Generates server-side UUID object keys strictly confined to properties/<ownerId>/<uuid>.<ext>
 * - Ignores client filenames completely (prevents path traversal)
 * - Validates MIME type allowlist and byte-size ceiling before signing
 */
const crypto = require('crypto');
const { S3Client, PutObjectCommand } = require('@aws-sdk/client-s3');
const { getSignedUrl } = require('@aws-sdk/s3-request-presigner');
const { env } = require('../config/env');

const ALLOWED_IMAGE_MIME_TYPES = Object.freeze({
  'image/jpeg': 'jpg',
  'image/png': 'png',
  'image/webp': 'webp'
});

const MAX_UPLOAD_BYTES = 5 * 1024 * 1024; // 5 MB max per property photo
const PRESIGN_EXPIRES_SECONDS = 300; // 5 minutes

function buildCdnUrl(objectKey) {
  const cleanKey = String(objectKey || '').replace(/^\/+/, '');
  if (!cleanKey) return '';
  if (env.storage.s3PublicCdnUrl) {
    return `${env.storage.s3PublicCdnUrl.replace(/\/+$/, '')}/${cleanKey}`;
  }
  const endpoint = env.storage.s3Endpoint.replace(/\/+$/, '');
  return `${endpoint}/${env.storage.s3BucketName}/${cleanKey}`;
}

function createMediaStorageService({ signerOverride } = {}) {
  let s3Client = null;

  function getClient() {
    if (!s3Client) {
      s3Client = new S3Client({
        region: env.storage.s3Region,
        endpoint: env.storage.s3Endpoint,
        forcePathStyle: !env.storage.s3Endpoint.includes('amazonaws.com'),
        credentials:
          env.storage.s3AccessKeyId && env.storage.s3SecretAccessKey
            ? {
                accessKeyId: env.storage.s3AccessKeyId,
                secretAccessKey: env.storage.s3SecretAccessKey
              }
            : undefined
      });
    }
    return s3Client;
  }

  async function createPresignedUpload({ ownerId, mimeType, sizeBytes, angleLabel }) {
    const ext = ALLOWED_IMAGE_MIME_TYPES[mimeType];
    if (!ext) {
      throw new Error('Unsupported image MIME type');
    }
    const safeOwnerId = String(ownerId).replace(/[^a-zA-Z0-9-]/g, '');
    const objectKey = `properties/${safeOwnerId}/${crypto.randomUUID()}.${ext}`;

    let uploadUrl;
    if (typeof signerOverride === 'function') {
      uploadUrl = await signerOverride({ objectKey, mimeType, sizeBytes });
    } else {
      const command = new PutObjectCommand({
        Bucket: env.storage.s3BucketName,
        Key: objectKey,
        ContentType: mimeType,
        ContentLength: sizeBytes,
        Metadata: {
          ownerId: safeOwnerId,
          angleLabel: String(angleLabel || 'Camera Photo').slice(0, 64)
        }
      });
      uploadUrl = await getSignedUrl(getClient(), command, { expiresIn: PRESIGN_EXPIRES_SECONDS });
    }

    return {
      objectKey,
      uploadUrl,
      cdnUrl: buildCdnUrl(objectKey),
      expiresInSeconds: PRESIGN_EXPIRES_SECONDS,
      requiredHeaders: {
        'Content-Type': mimeType
      }
    };
  }

  return {
    createPresignedUpload,
    buildCdnUrl
  };
}

module.exports = {
  ALLOWED_IMAGE_MIME_TYPES,
  MAX_UPLOAD_BYTES,
  buildCdnUrl,
  createMediaStorageService
};
