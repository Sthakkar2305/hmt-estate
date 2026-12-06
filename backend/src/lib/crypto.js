/**
 * HMT Estate — Phase 2 Cryptographic Utilities
 * - Argon2id password hashing
 * - AES-256-GCM field-level phone encryption (random 12-byte IV per write)
 * - SHA-256 deterministic hashing for stored refresh tokens & OTP codes
 * - Separate Access (15m) & Refresh (30d) JWT signing/verification
 */
const crypto = require('crypto');
const argon2 = require('argon2');
const jwt = require('jsonwebtoken');
const { env } = require('../config/env');

const JWT_ISSUER = 'hmt-estate-api';
const JWT_AUDIENCE = 'hmt-estate-client';

function deriveAes256Key(rawKeyHexOrString) {
  if (/^[0-9a-fA-F]{64}$/.test(rawKeyHexOrString)) {
    return Buffer.from(rawKeyHexOrString, 'hex');
  }
  return crypto.createHash('sha256').update(String(rawKeyHexOrString)).digest();
}

async function hashPassword(plainPassword) {
  return argon2.hash(plainPassword, {
    type: argon2.argon2id,
    memoryCost: 65536,
    timeCost: 3,
    parallelism: 1
  });
}

async function verifyPassword(storedHash, plainPassword) {
  if (!storedHash || !plainPassword || !storedHash.startsWith('$argon2')) {
    return false;
  }
  try {
    return await argon2.verify(storedHash, plainPassword);
  } catch (_) {
    return false;
  }
}

function encryptField(plainText, keyOverride) {
  const key = deriveAes256Key(keyOverride || env.security.phoneAes256Key);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const encrypted = Buffer.concat([cipher.update(String(plainText), 'utf8'), cipher.final()]);
  const authTag = cipher.getAuthTag();
  return `${iv.toString('base64')}:${authTag.toString('base64')}:${encrypted.toString('base64')}`;
}

function decryptField(cipherPayload, keyOverride) {
  if (!cipherPayload || typeof cipherPayload !== 'string') return '';
  const parts = cipherPayload.split(':');
  if (parts.length !== 3) return '';
  const key = deriveAes256Key(keyOverride || env.security.phoneAes256Key);
  const iv = Buffer.from(parts[0], 'base64');
  const authTag = Buffer.from(parts[1], 'base64');
  const ciphertext = Buffer.from(parts[2], 'base64');
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, iv);
  decipher.setAuthTag(authTag);
  const decrypted = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  return decrypted.toString('utf8');
}

function sha256Hex(value) {
  return crypto.createHash('sha256').update(String(value)).digest('hex');
}

function generateOtpCode() {
  return String(crypto.randomInt(100000, 1000000));
}

function signAccessToken({ userId, role, roles, email }) {
  return jwt.sign(
    {
      sub: userId,
      role,
      roles: Array.isArray(roles) ? roles : [role],
      email,
      typ: 'access'
    },
    env.security.jwtAccessSecret,
    {
      algorithm: 'HS256',
      issuer: JWT_ISSUER,
      audience: JWT_AUDIENCE,
      expiresIn: env.security.jwtAccessExpiresIn
    }
  );
}

function verifyAccessToken(token) {
  const payload = jwt.verify(token, env.security.jwtAccessSecret, {
    algorithms: ['HS256'],
    issuer: JWT_ISSUER,
    audience: JWT_AUDIENCE
  });
  if (payload.typ !== 'access' || !payload.sub) {
    throw new Error('Invalid access token type');
  }
  return payload;
}

function signRefreshToken({ userId, familyId, jti }) {
  return jwt.sign(
    {
      sub: userId,
      fid: familyId,
      jti,
      typ: 'refresh'
    },
    env.security.jwtRefreshSecret,
    {
      algorithm: 'HS256',
      issuer: JWT_ISSUER,
      audience: JWT_AUDIENCE,
      expiresIn: env.security.jwtRefreshExpiresIn
    }
  );
}

function verifyRefreshToken(token) {
  const payload = jwt.verify(token, env.security.jwtRefreshSecret, {
    algorithms: ['HS256'],
    issuer: JWT_ISSUER,
    audience: JWT_AUDIENCE
  });
  if (payload.typ !== 'refresh' || !payload.sub || !payload.fid) {
    throw new Error('Invalid refresh token type');
  }
  return payload;
}

module.exports = {
  hashPassword,
  verifyPassword,
  encryptField,
  decryptField,
  sha256Hex,
  generateOtpCode,
  signAccessToken,
  verifyAccessToken,
  signRefreshToken,
  verifyRefreshToken
};
