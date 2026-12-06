/**
 * HMT Estate — Phase 2 Authentication & Account Security Routes (/api/v1/auth/*)
 * Covers:
 * - Server-side Registration & Login (Argon2id + AES-256-GCM phone encryption)
 * - 6-digit OTP Email Verification & Password Reset
 * - Short-lived Access JWT + Rotating Refresh Tokens with Family Reuse Theft Detection
 * - Strict USER / OWNER / ADMIN RBAC & Portal Separation
 * - One-Time Server-Side Admin Bootstrap (guarded by ADMIN_BOOTSTRAP_SECRET)
 */
const express = require('express');
const crypto = require('crypto');
const { z } = require('zod');
const { env, safeTimingEqual, assertProductionSecrets } = require('../config/env');
const {
  hashPassword,
  verifyPassword,
  encryptField,
  sha256Hex,
  generateOtpCode,
  signAccessToken,
  signRefreshToken,
  verifyRefreshToken
} = require('../lib/crypto');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');
const { validate } = require('../middleware/validate');

const OTP_TTL_MS = 10 * 60 * 1000;
const OTP_MAX_ATTEMPTS = 5;
const LOGIN_MAX_FAILURES = 5;
const LOGIN_LOCKOUT_MS = 15 * 60 * 1000;
const REFRESH_TTL_MS = 30 * 24 * 60 * 60 * 1000;

const passwordSchema = z
  .string()
  .min(8, 'Password must be at least 8 characters long.')
  .max(128, 'Password is too long.')
  .refine((v) => /[A-Za-z]/.test(v) && /[0-9]/.test(v), {
    message: 'Password must contain at least one letter and one number.'
  });

const emailSchema = z
  .string()
  .trim()
  .toLowerCase()
  .email('Please provide a valid email address.')
  .max(160);

const phoneSchema = z
  .string()
  .trim()
  .regex(/^\+?[0-9\s-]{10,16}$/, 'Please provide a valid 10-digit mobile number.');

const registerBodySchema = z.object({
  fullName: z.string().trim().min(2, 'Full name is required.').max(100),
  email: emailSchema,
  phone: phoneSchema,
  password: passwordSchema,
  role: z.enum(['USER', 'OWNER'], {
    errorMap: () => ({ message: 'Role must be USER (Buyer) or OWNER (Seller).' })
  }),
  city: z.string().trim().min(2).max(64).optional().default('Himmatnagar')
});

const verifyOtpBodySchema = z.object({
  email: emailSchema,
  code: z.string().trim().regex(/^\d{6}$/, 'Verification code must be 6 digits.'),
  purpose: z.enum(['VERIFY_EMAIL']).optional().default('VERIFY_EMAIL')
});

const resendOtpBodySchema = z.object({
  email: emailSchema
});

const loginBodySchema = z.object({
  email: emailSchema,
  password: z.string().min(1, 'Password is required.').max(128),
  expectedRole: z.enum(['USER', 'OWNER', 'ADMIN']).optional()
});

const refreshBodySchema = z.object({
  refreshToken: z.string().min(20, 'Refresh token is required.')
});

const logoutBodySchema = z.object({
  refreshToken: z.string().min(20).optional(),
  allDevices: z.boolean().optional().default(false)
});

const forgotPasswordBodySchema = z.object({
  email: emailSchema
});

const resetPasswordBodySchema = z.object({
  email: emailSchema,
  code: z.string().trim().regex(/^\d{6}$/, 'Reset code must be 6 digits.'),
  newPassword: passwordSchema
});

const bootstrapAdminBodySchema = z.object({
  bootstrapSecret: z.string().min(16),
  fullName: z.string().trim().min(2).max(100),
  email: emailSchema,
  phone: phoneSchema,
  password: passwordSchema
});

function getClientIp(req) {
  const xff = req.header('x-forwarded-for');
  if (xff) return xff.split(',')[0].trim().slice(0, 64);
  return String(req.ip || req.socket?.remoteAddress || 'unknown').slice(0, 64);
}

function resolvePrimaryRole(roles) {
  if (roles.includes('ADMIN')) return 'ADMIN';
  if (roles.includes('OWNER')) return 'OWNER';
  return 'USER';
}

function toSafeUserDto(user, roles) {
  return {
    id: user.id,
    fullName: user.fullName,
    email: user.email,
    role: resolvePrimaryRole(roles),
    roles,
    isEmailVerified: Boolean(user.isEmailVerified),
    accountStatus: user.accountStatus,
    cityPreference: user.cityPreference || 'Himmatnagar',
    createdAt: user.createdAt
  };
}

function defaultOtpDispatcher({ purpose, userId }) {
  // Never log raw OTP codes or raw email addresses in structured logs
  logger.info('OTP dispatched via configured notification channel', { purpose, userId });
}

function createAuthRouter({ prisma, authMiddleware, limiters, otpDispatcher = defaultOtpDispatcher }) {
  const router = express.Router();

  async function ensureRoleRecord(roleName) {
    return prisma.role.upsert({
      where: { name: roleName },
      update: {},
      create: { name: roleName }
    });
  }

  async function writeAudit({ actorId = null, action, entityId, ipAddress, metadata = null }) {
    try {
      await prisma.auditLog.create({
        data: {
          actorId,
          action,
          entityType: 'USER',
          entityId: String(entityId),
          ipAddress,
          metadata: metadata ? JSON.stringify(metadata) : null
        }
      });
    } catch (err) {
      logger.warn('Non-fatal auth audit log write failed', { action, code: err.code || 'AUDIT_ERR' });
    }
  }

  async function issueSessionTokens({ user, roles, familyId = crypto.randomUUID() }) {
    const primaryRole = resolvePrimaryRole(roles);
    const jti = crypto.randomUUID();
    const accessToken = signAccessToken({
      userId: user.id,
      role: primaryRole,
      roles,
      email: user.email
    });
    const refreshToken = signRefreshToken({
      userId: user.id,
      familyId,
      jti
    });
    await prisma.refreshToken.create({
      data: {
        userId: user.id,
        tokenHash: sha256Hex(refreshToken),
        familyId,
        isRevoked: false,
        expiresAt: new Date(Date.now() + REFRESH_TTL_MS)
      }
    });
    return { accessToken, refreshToken, primaryRole };
  }

  async function issueOtp(user, purpose) {
    const code = generateOtpCode();
    const now = new Date();
    // Invalidate any prior unconsumed OTPs for the same user + purpose
    await prisma.otpCode.updateMany({
      where: { userId: user.id, purpose, consumedAt: null },
      data: { consumedAt: now }
    });
    await prisma.otpCode.create({
      data: {
        userId: user.id,
        purpose,
        codeHash: sha256Hex(`${user.id}:${purpose}:${code}`),
        attempts: 0,
        expiresAt: new Date(Date.now() + OTP_TTL_MS)
      }
    });
    await otpDispatcher({ userId: user.id, email: user.email, purpose, code });
  }

  async function verifyAndConsumeOtp(user, purpose, providedCode) {
    const activeOtp = await prisma.otpCode.findFirst({
      where: { userId: user.id, purpose, consumedAt: null },
      orderBy: { createdAt: 'desc' }
    });

    if (!activeOtp) {
      throw new AppError(400, 'OTP_INVALID', 'Invalid or expired verification code.');
    }
    if (activeOtp.expiresAt.getTime() < Date.now()) {
      await prisma.otpCode.update({ where: { id: activeOtp.id }, data: { consumedAt: new Date() } });
      throw new AppError(400, 'OTP_EXPIRED', 'Verification code has expired. Please request a new one.');
    }
    if (activeOtp.attempts >= OTP_MAX_ATTEMPTS) {
      await prisma.otpCode.update({ where: { id: activeOtp.id }, data: { consumedAt: new Date() } });
      throw new AppError(429, 'OTP_ATTEMPTS_EXCEEDED', 'Too many failed code attempts. Please request a new code.');
    }

    const expectedHash = sha256Hex(`${user.id}:${purpose}:${providedCode}`);
    if (!safeTimingEqual(activeOtp.codeHash, expectedHash)) {
      await prisma.otpCode.update({
        where: { id: activeOtp.id },
        data: { attempts: { increment: 1 } }
      });
      throw new AppError(400, 'OTP_INVALID', 'Invalid verification code.');
    }

    await prisma.otpCode.update({
      where: { id: activeOtp.id },
      data: { consumedAt: new Date() }
    });
  }

  // Ensure mandatory production secrets exist before serving auth routes
  router.use((req, res, next) => {
    try {
      assertProductionSecrets();
      return next();
    } catch (err) {
      return next(new AppError(503, 'AUTH_MISCONFIGURED', 'Authentication service configuration incomplete.'));
    }
  });

  // 1. REGISTER (USER / OWNER only — blocks ADMIN self-registration)
  router.post(
    '/register',
    limiters.authLimiter,
    validate({ body: registerBodySchema }),
    async (req, res, next) => {
      try {
        const { fullName, email, phone, password, role, city } = req.body;
        const existing = await prisma.user.findUnique({ where: { email } });
        if (existing) {
          return next(new AppError(409, 'EMAIL_ALREADY_EXISTS', 'An account with this email already exists.'));
        }

        const [passwordHash, roleRow] = await Promise.all([
          hashPassword(password),
          ensureRoleRecord(role)
        ]);
        const phoneEncrypted = encryptField(phone);

        const createdUser = await prisma.user.create({
          data: {
            fullName,
            email,
            phoneEncrypted,
            passwordHash,
            isEmailVerified: false,
            accountStatus: 'ACTIVE',
            cityPreference: city
          }
        });

        await prisma.userRole.create({
          data: { userId: createdUser.id, roleId: roleRow.id }
        });

        await issueOtp(createdUser, 'VERIFY_EMAIL');
        await writeAudit({
          actorId: createdUser.id,
          action: 'USER_REGISTERED',
          entityId: createdUser.id,
          ipAddress: getClientIp(req),
          metadata: { role }
        });

        return res.status(201).json({
          success: true,
          verificationRequired: true,
          user: toSafeUserDto(createdUser, [role])
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 2. VERIFY EMAIL OTP -> Activates account & issues Access + Rotating Refresh Tokens
  router.post(
    '/verify-otp',
    limiters.otpLimiter,
    validate({ body: verifyOtpBodySchema }),
    async (req, res, next) => {
      try {
        const { email, code, purpose } = req.body;
        const user = await prisma.user.findUnique({
          where: { email },
          include: { userRoles: { include: { role: true } } }
        });
        if (!user || user.deletedAt || user.accountStatus !== 'ACTIVE') {
          return next(new AppError(400, 'OTP_INVALID', 'Invalid or expired verification code.'));
        }

        await verifyAndConsumeOtp(user, purpose, code);

        const updatedUser = await prisma.user.update({
          where: { id: user.id },
          data: { isEmailVerified: true, lastLoginAt: new Date() }
        });

        const roles = user.userRoles.map((ur) => ur.role?.name).filter(Boolean);
        const effectiveRoles = roles.length > 0 ? roles : ['USER'];
        const { accessToken, refreshToken, primaryRole } = await issueSessionTokens({
          user: updatedUser,
          roles: effectiveRoles
        });

        await writeAudit({
          actorId: updatedUser.id,
          action: 'EMAIL_VERIFIED',
          entityId: updatedUser.id,
          ipAddress: getClientIp(req)
        });

        return res.status(200).json({
          success: true,
          accessToken,
          refreshToken,
          role: primaryRole,
          user: toSafeUserDto(updatedUser, effectiveRoles)
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 3. RESEND VERIFICATION OTP (Anti-enumeration generic 200)
  router.post(
    '/resend-otp',
    limiters.otpLimiter,
    validate({ body: resendOtpBodySchema }),
    async (req, res, next) => {
      try {
        const { email } = req.body;
        const user = await prisma.user.findUnique({ where: { email } });
        if (user && !user.deletedAt && user.accountStatus === 'ACTIVE' && !user.isEmailVerified) {
          await issueOtp(user, 'VERIFY_EMAIL');
        }
        return res.status(200).json({
          success: true,
          message: 'If the account exists and is pending verification, a new code has been sent.'
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 4. LOGIN (Argon2id verification, server-side lockout, strict Buyer/Seller/Admin portal check)
  router.post(
    '/login',
    limiters.authLimiter,
    validate({ body: loginBodySchema }),
    async (req, res, next) => {
      try {
        const { email, password, expectedRole } = req.body;
        const ipAddress = getClientIp(req);

        const user = await prisma.user.findUnique({
          where: { email },
          include: { userRoles: { include: { role: true } } }
        });

        if (!user || user.deletedAt) {
          return next(new AppError(401, 'INVALID_CREDENTIALS', 'Invalid email or password.'));
        }
        if (user.accountStatus !== 'ACTIVE') {
          return next(new AppError(403, 'ACCOUNT_SUSPENDED', 'This account has been suspended.'));
        }
        if (user.lockedUntil && user.lockedUntil.getTime() > Date.now()) {
          const retryAfterSeconds = Math.ceil((user.lockedUntil.getTime() - Date.now()) / 1000);
          return next(
            new AppError(423, 'ACCOUNT_LOCKED', 'Account temporarily locked due to failed login attempts.', {
              retryAfterSeconds
            })
          );
        }

        const isValidPassword = await verifyPassword(user.passwordHash, password);
        if (!isValidPassword) {
          const nextFailures = (user.failedLoginAttempts || 0) + 1;
          const shouldLock = nextFailures >= LOGIN_MAX_FAILURES;
          await prisma.user.update({
            where: { id: user.id },
            data: {
              failedLoginAttempts: shouldLock ? 0 : nextFailures,
              lockedUntil: shouldLock ? new Date(Date.now() + LOGIN_LOCKOUT_MS) : null
            }
          });
          await writeAudit({
            actorId: user.id,
            action: shouldLock ? 'ACCOUNT_LOCKED' : 'LOGIN_FAILED',
            entityId: user.id,
            ipAddress
          });
          return next(new AppError(401, 'INVALID_CREDENTIALS', 'Invalid email or password.'));
        }

        if (!user.isEmailVerified) {
          return next(
            new AppError(403, 'EMAIL_NOT_VERIFIED', 'Please verify your email OTP before signing in.')
          );
        }

        const roles = user.userRoles.map((ur) => ur.role?.name).filter(Boolean);
        const effectiveRoles = roles.length > 0 ? roles : ['USER'];
        const primaryRole = resolvePrimaryRole(effectiveRoles);

        if (expectedRole && !effectiveRoles.includes(expectedRole)) {
          await writeAudit({
            actorId: user.id,
            action: 'PORTAL_ROLE_MISMATCH',
            entityId: user.id,
            ipAddress,
            metadata: { expectedRole, actualRole: primaryRole }
          });
          return next(
            new AppError(
              403,
              'PORTAL_ROLE_MISMATCH',
              `This account is registered under ${primaryRole === 'OWNER' ? 'Seller Hub' : primaryRole === 'ADMIN' ? 'Admin' : 'Buyer Portal'}. Please switch portal to sign in.`,
              { actualRole: primaryRole }
            )
          );
        }

        const updatedUser = await prisma.user.update({
          where: { id: user.id },
          data: {
            failedLoginAttempts: 0,
            lockedUntil: null,
            lastLoginAt: new Date()
          }
        });

        const { accessToken, refreshToken } = await issueSessionTokens({
          user: updatedUser,
          roles: effectiveRoles
        });

        await writeAudit({
          actorId: updatedUser.id,
          action: 'LOGIN_SUCCESS',
          entityId: updatedUser.id,
          ipAddress,
          metadata: { role: primaryRole }
        });

        return res.status(200).json({
          success: true,
          accessToken,
          refreshToken,
          role: primaryRole,
          user: toSafeUserDto(updatedUser, effectiveRoles)
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 5. REFRESH TOKEN ROTATION + REUSE THEFT DETECTION
  router.post(
    '/refresh',
    limiters.refreshLimiter,
    validate({ body: refreshBodySchema }),
    async (req, res, next) => {
      try {
        const { refreshToken } = req.body;
        let payload;
        try {
          payload = verifyRefreshToken(refreshToken);
        } catch (_) {
          return next(new AppError(401, 'INVALID_REFRESH_TOKEN', 'Refresh token is invalid or expired.'));
        }

        const tokenHash = sha256Hex(refreshToken);
        const stored = await prisma.refreshToken.findUnique({ where: { tokenHash } });

        // Token reuse detection: revoke ENTIRE token family immediately!
        if (!stored || stored.isRevoked) {
          await prisma.refreshToken.updateMany({
            where: { familyId: payload.fid },
            data: { isRevoked: true }
          });
          await writeAudit({
            actorId: payload.sub,
            action: 'REFRESH_TOKEN_REUSE_DETECTED',
            entityId: payload.sub,
            ipAddress: getClientIp(req),
            metadata: { familyId: payload.fid }
          });
          return next(
            new AppError(401, 'TOKEN_REUSE_DETECTED', 'Session invalidated due to token reuse. Please sign in again.')
          );
        }

        if (stored.expiresAt.getTime() < Date.now()) {
          await prisma.refreshToken.update({ where: { id: stored.id }, data: { isRevoked: true } });
          return next(new AppError(401, 'REFRESH_TOKEN_EXPIRED', 'Session expired. Please sign in again.'));
        }

        const user = await prisma.user.findUnique({
          where: { id: stored.userId },
          include: { userRoles: { include: { role: true } } }
        });
        if (!user || user.deletedAt || user.accountStatus !== 'ACTIVE') {
          await prisma.refreshToken.updateMany({
            where: { userId: stored.userId },
            data: { isRevoked: true }
          });
          return next(new AppError(403, 'ACCOUNT_INACTIVE', 'Account is no longer active.'));
        }

        // Rotate: revoke current token and issue replacement in the same family
        await prisma.refreshToken.update({
          where: { id: stored.id },
          data: { isRevoked: true }
        });

        const roles = user.userRoles.map((ur) => ur.role?.name).filter(Boolean);
        const effectiveRoles = roles.length > 0 ? roles : ['USER'];
        const rotated = await issueSessionTokens({
          user,
          roles: effectiveRoles,
          familyId: stored.familyId
        });

        return res.status(200).json({
          success: true,
          accessToken: rotated.accessToken,
          refreshToken: rotated.refreshToken,
          role: rotated.primaryRole
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 6. LOGOUT (Revokes current refresh token or all devices)
  router.post(
    '/logout',
    authMiddleware.requireAuth,
    validate({ body: logoutBodySchema }),
    async (req, res, next) => {
      try {
        const { refreshToken, allDevices } = req.body;
        if (allDevices || !refreshToken) {
          await prisma.refreshToken.updateMany({
            where: { userId: req.auth.userId, isRevoked: false },
            data: { isRevoked: true }
          });
        } else {
          const tokenHash = sha256Hex(refreshToken);
          await prisma.refreshToken.updateMany({
            where: { userId: req.auth.userId, tokenHash },
            data: { isRevoked: true }
          });
        }
        await writeAudit({
          actorId: req.auth.userId,
          action: 'LOGOUT',
          entityId: req.auth.userId,
          ipAddress: getClientIp(req),
          metadata: { allDevices: Boolean(allDevices) }
        });
        return res.status(200).json({ success: true });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 7. FORGOT PASSWORD (Anti-enumeration generic 200)
  router.post(
    '/forgot-password',
    limiters.otpLimiter,
    validate({ body: forgotPasswordBodySchema }),
    async (req, res, next) => {
      try {
        const { email } = req.body;
        const user = await prisma.user.findUnique({ where: { email } });
        if (user && !user.deletedAt && user.accountStatus === 'ACTIVE') {
          await issueOtp(user, 'PASSWORD_RESET');
          await writeAudit({
            actorId: user.id,
            action: 'PASSWORD_RESET_REQUESTED',
            entityId: user.id,
            ipAddress: getClientIp(req)
          });
        }
        return res.status(200).json({
          success: true,
          message: 'If an account with that email exists, a password reset code has been sent.'
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 8. RESET PASSWORD (Verifies OTP, updates Argon2id hash, revokes ALL active sessions)
  router.post(
    '/reset-password',
    limiters.otpLimiter,
    validate({ body: resetPasswordBodySchema }),
    async (req, res, next) => {
      try {
        const { email, code, newPassword } = req.body;
        const user = await prisma.user.findUnique({ where: { email } });
        if (!user || user.deletedAt || user.accountStatus !== 'ACTIVE') {
          return next(new AppError(400, 'OTP_INVALID', 'Invalid or expired reset code.'));
        }

        await verifyAndConsumeOtp(user, 'PASSWORD_RESET', code);

        const nextHash = await hashPassword(newPassword);
        await prisma.user.update({
          where: { id: user.id },
          data: {
            passwordHash: nextHash,
            failedLoginAttempts: 0,
            lockedUntil: null
          }
        });

        // Revoke every existing session across all devices on password reset
        await prisma.refreshToken.updateMany({
          where: { userId: user.id, isRevoked: false },
          data: { isRevoked: true }
        });

        await writeAudit({
          actorId: user.id,
          action: 'PASSWORD_RESET_SUCCESS',
          entityId: user.id,
          ipAddress: getClientIp(req)
        });

        return res.status(200).json({
          success: true,
          message: 'Password updated successfully. Please sign in with your new password.'
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  // 9. CURRENT AUTHENTICATED USER PROFILE
  router.get('/me', authMiddleware.requireAuth, (req, res) => {
    return res.status(200).json({
      success: true,
      user: {
        id: req.auth.userId,
        fullName: req.auth.fullName,
        email: req.auth.email,
        role: req.auth.role,
        roles: req.auth.roles,
        isEmailVerified: req.auth.isEmailVerified,
        accountStatus: req.auth.accountStatus,
        cityPreference: req.auth.cityPreference
      }
    });
  });

  // 10. ONE-TIME SERVER-SIDE ADMIN BOOTSTRAP (Requires ADMIN_BOOTSTRAP_SECRET & 0 existing admins)
  router.post(
    '/bootstrap-admin',
    limiters.authLimiter,
    validate({ body: bootstrapAdminBodySchema }),
    async (req, res, next) => {
      try {
        if (!env.security.adminBootstrapSecret) {
          return next(new AppError(403, 'BOOTSTRAP_DISABLED', 'Admin bootstrap is disabled.'));
        }
        if (!safeTimingEqual(env.security.adminBootstrapSecret, req.body.bootstrapSecret)) {
          return next(new AppError(403, 'INVALID_BOOTSTRAP_SECRET', 'Invalid bootstrap secret.'));
        }

        const adminRole = await ensureRoleRecord('ADMIN');
        const existingAdminCount = await prisma.userRole.count({ where: { roleId: adminRole.id } });
        if (existingAdminCount > 0) {
          return next(new AppError(409, 'ADMIN_ALREADY_INITIALIZED', 'An admin account already exists.'));
        }

        const passwordHash = await hashPassword(req.body.password);
        const phoneEncrypted = encryptField(req.body.phone);
        const adminUser = await prisma.user.create({
          data: {
            fullName: req.body.fullName,
            email: req.body.email,
            phoneEncrypted,
            passwordHash,
            isEmailVerified: true,
            accountStatus: 'ACTIVE',
            cityPreference: env.server.activeCity
          }
        });
        await prisma.userRole.create({
          data: { userId: adminUser.id, roleId: adminRole.id }
        });
        await writeAudit({
          actorId: adminUser.id,
          action: 'ADMIN_BOOTSTRAPPED',
          entityId: adminUser.id,
          ipAddress: getClientIp(req)
        });

        return res.status(201).json({
          success: true,
          user: toSafeUserDto(adminUser, ['ADMIN'])
        });
      } catch (err) {
        return next(err);
      }
    }
  );

  return router;
}

module.exports = { createAuthRouter };
