/**
 * HMT Estate — Phase 2 Authentication, RBAC & Resource Ownership Middleware
 * Enforces server-side JWT verification, live DB account status check,
 * strict USER / OWNER / ADMIN role checks, and IDOR ownership guards.
 */
const { verifyAccessToken } = require('../lib/crypto');
const { AppError } = require('../lib/errors');
const { logger } = require('../lib/logger');

function extractBearerToken(req) {
  const header = req.header('authorization') || '';
  if (!header.toLowerCase().startsWith('bearer ')) return null;
  const token = header.slice(7).trim();
  return token || null;
}

function createAuthMiddleware(prisma) {
  async function requireAuth(req, res, next) {
    try {
      const token = extractBearerToken(req);
      if (!token) {
        return next(new AppError(401, 'UNAUTHORIZED', 'Authentication token is required.'));
      }

      let payload;
      try {
        payload = verifyAccessToken(token);
      } catch (_) {
        return next(new AppError(401, 'INVALID_TOKEN', 'Access token is invalid or expired.'));
      }

      const user = await prisma.user.findUnique({
        where: { id: payload.sub },
        include: {
          userRoles: {
            include: { role: true }
          }
        }
      });

      if (!user || user.deletedAt) {
        return next(new AppError(401, 'ACCOUNT_NOT_FOUND', 'User session is no longer valid.'));
      }
      if (user.accountStatus !== 'ACTIVE') {
        return next(new AppError(403, 'ACCOUNT_SUSPENDED', 'This account is currently suspended.'));
      }

      const dbRoles = user.userRoles.map((ur) => ur.role?.name).filter(Boolean);
      const primaryRole = dbRoles.includes('ADMIN')
        ? 'ADMIN'
        : dbRoles.includes('OWNER')
          ? 'OWNER'
          : 'USER';

      req.auth = {
        userId: user.id,
        fullName: user.fullName,
        email: user.email,
        isEmailVerified: user.isEmailVerified,
        accountStatus: user.accountStatus,
        cityPreference: user.cityPreference || 'Himmatnagar',
        role: primaryRole,
        roles: dbRoles.length > 0 ? dbRoles : ['USER']
      };

      return next();
    } catch (err) {
      return next(err);
    }
  }

  function requireRole(...allowedRoles) {
    const allowedSet = new Set(allowedRoles.map((r) => String(r).toUpperCase()));
    return (req, res, next) => {
      if (!req.auth) {
        return next(new AppError(401, 'UNAUTHORIZED', 'Authentication is required.'));
      }
      const hasRole = req.auth.roles.some((r) => allowedSet.has(r));
      if (!hasRole) {
        logger.warn('RBAC authorization denied', {
          requestId: req.requestId,
          userId: req.auth.userId,
          requiredRoles: Array.from(allowedSet),
          actualRoles: req.auth.roles
        });
        return next(new AppError(403, 'FORBIDDEN', 'You do not have permission to perform this action.'));
      }
      return next();
    };
  }

  /**
   * Guards single-resource mutations/reads against cross-user IDOR.
   * `resolveOwnerId(req)` returns the resource's owner userId (or null if resource not found).
   */
  function requireOwnership(resolveOwnerId, { allowAdmin = true, entityType = 'RESOURCE' } = {}) {
    return async (req, res, next) => {
      try {
        if (!req.auth) {
          return next(new AppError(401, 'UNAUTHORIZED', 'Authentication is required.'));
        }
        if (allowAdmin && req.auth.roles.includes('ADMIN')) {
          return next();
        }
        const ownerId = await resolveOwnerId(req);
        if (!ownerId) {
          return next(new AppError(404, 'NOT_FOUND', 'Requested resource was not found.'));
        }
        if (ownerId !== req.auth.userId) {
          logger.warn('IDOR ownership check blocked', {
            requestId: req.requestId,
            userId: req.auth.userId,
            entityType
          });
          return next(new AppError(403, 'FORBIDDEN_OWNERSHIP', 'You can only access or modify your own resources.'));
        }
        return next();
      } catch (err) {
        return next(err);
      }
    };
  }

  async function optionalAuth(req, res, next) {
    const token = extractBearerToken(req);
    if (!token) {
      req.auth = null;
      return next();
    }
    return requireAuth(req, res, (err) => {
      if (err) {
        // Ignore expired/invalid optional tokens on public browse endpoints so guests aren't blocked
        req.auth = null;
      }
      return next();
    });
  }

  return {
    requireAuth,
    optionalAuth,
    requireRole,
    requireOwnership
  };
}

module.exports = {
  extractBearerToken,
  createAuthMiddleware
};
