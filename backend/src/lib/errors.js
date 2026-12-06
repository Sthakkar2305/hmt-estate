/**
 * HMT Estate — Phase 2 Centralized PII-Free Error Classes & Express Error Middleware
 */
const { ZodError } = require('zod');
const { logger } = require('./logger');

class AppError extends Error {
  constructor(statusCode, code, message, details = undefined) {
    super(message);
    this.name = 'AppError';
    this.statusCode = statusCode;
    this.code = code;
    this.details = details;
  }
}

// eslint-disable-next-line no-unused-vars
function errorHandler(err, req, res, next) {
  const requestId = req.requestId || 'unknown';

  // 1. Malformed JSON body parser error
  if (err && err.type === 'entity.parse.failed') {
    return res.status(400).json({
      success: false,
      code: 'INVALID_JSON',
      message: 'Request body must be valid JSON.',
      requestId
    });
  }

  // 2. Zod schema validation error
  if (err instanceof ZodError) {
    const fieldErrors = err.issues.map((issue) => ({
      path: issue.path.join('.'),
      message: issue.message
    }));
    return res.status(400).json({
      success: false,
      code: 'VALIDATION_ERROR',
      message: 'One or more input fields are invalid.',
      details: fieldErrors,
      requestId
    });
  }

  // 3. Controlled application error
  if (err instanceof AppError) {
    if (err.statusCode >= 500) {
      logger.error('Application server error', { requestId, code: err.code, statusCode: err.statusCode });
    }
    return res.status(err.statusCode).json({
      success: false,
      code: err.code,
      message: err.message,
      ...(err.details ? { details: err.details } : {}),
      requestId
    });
  }

  // 4. Known Prisma constraint errors (never expose table/column/SQL text)
  if (err && err.code === 'P2002') {
    return res.status(409).json({
      success: false,
      code: 'CONFLICT',
      message: 'A record with these unique details already exists.',
      requestId
    });
  }
  if (err && err.code === 'P2025') {
    return res.status(404).json({
      success: false,
      code: 'NOT_FOUND',
      message: 'Requested record was not found.',
      requestId
    });
  }

  // 5. Fallback 500 — log sanitized code only, never return err.message or stack trace
  logger.error('Unhandled request error', {
    requestId,
    code: err?.code || 'INTERNAL_ERROR',
    method: req.method,
    path: req.path
  });

  return res.status(500).json({
    success: false,
    code: 'INTERNAL_SERVER_ERROR',
    message: 'Something went wrong while processing your request.',
    requestId
  });
}

module.exports = {
  AppError,
  errorHandler
};
