/**
 * HMT Estate — Phase 2 Security Headers (Helmet) & Tiered Rate Limiters
 */
const helmet = require('helmet');
const rateLimit = require('express-rate-limit');

function createSecurityHeaders() {
  return helmet({
    contentSecurityPolicy: {
      useDefaults: false,
      directives: {
        defaultSrc: ["'none'"],
        frameAncestors: ["'none'"]
      }
    },
    frameguard: { action: 'deny' },
    hsts: {
      maxAge: 63072000,
      includeSubDomains: true,
      preload: true
    },
    referrerPolicy: { policy: 'no-referrer' }
  });
}

function makeLimiter({ windowMs, max, code, message, store }) {
  const options = {
    windowMs,
    max,
    standardHeaders: true,
    legacyHeaders: false,
    handler: (req, res) => {
      return res.status(429).json({
        success: false,
        code,
        message,
        requestId: req.requestId
      });
    }
  };
  if (store) {
    options.store = store;
  }
  return rateLimit(options);
}

function createRateLimiters({ store, overrides = {} } = {}) {
  return {
    authLimiter: makeLimiter({
      windowMs: overrides.authWindowMs ?? 15 * 60 * 1000,
      max: overrides.authMax ?? 10,
      code: 'AUTH_RATE_LIMITED',
      message: 'Too many authentication attempts. Please try again later.',
      store
    }),
    otpLimiter: makeLimiter({
      windowMs: overrides.otpWindowMs ?? 10 * 60 * 1000,
      max: overrides.otpMax ?? 5,
      code: 'OTP_RATE_LIMITED',
      message: 'Too many verification code requests. Please wait before retrying.',
      store
    }),
    refreshLimiter: makeLimiter({
      windowMs: overrides.refreshWindowMs ?? 15 * 60 * 1000,
      max: overrides.refreshMax ?? 30,
      code: 'REFRESH_RATE_LIMITED',
      message: 'Too many session refresh requests.',
      store
    }),
    apiLimiter: makeLimiter({
      windowMs: overrides.apiWindowMs ?? 60 * 1000,
      max: overrides.apiMax ?? 180,
      code: 'API_RATE_LIMITED',
      message: 'Request limit reached. Please slow down.',
      store
    })
  };
}

module.exports = {
  createSecurityHeaders,
  createRateLimiters
};
