/**
 * HMT Estate — Centralized Structured JSON Logger (Zero PII)
 * Automatically redacts credentials, tokens, phone numbers, and emails before writing logs.
 */
const REDACTED_KEYS = new Set([
  'password',
  'passwordhash',
  'passwordplain',
  'authorization',
  'cookie',
  'token',
  'accesstoken',
  'refreshtoken',
  'otp',
  'pin',
  'phone',
  'ownerphone',
  'buyerphone',
  'phoneencrypted',
  'email',
  'owneremail',
  'buyeremail',
  'razorpaysignature',
  'keysecret',
  'database_url',
  'direct_url',
  'x-hmt-admin-key'
]);

function redactObject(value, depth = 0) {
  if (depth > 5 || value === null || value === undefined) return value;
  if (typeof value === 'string') {
    // Mask embedded postgres credentials if accidentally passed in error strings
    return value.replace(/(postgres(?:ql)?:\/\/)([^:@\s]+):([^@\s]+)@/gi, '$1***:***@');
  }
  if (Array.isArray(value)) {
    return value.slice(0, 50).map((item) => redactObject(item, depth + 1));
  }
  if (typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value)) {
      if (REDACTED_KEYS.has(k.toLowerCase())) {
        out[k] = '[REDACTED]';
      } else {
        out[k] = redactObject(v, depth + 1);
      }
    }
    return out;
  }
  return value;
}

function writeLog(level, message, meta = {}) {
  const entry = {
    timestamp: new Date().toISOString(),
    level,
    message: redactObject(message),
    ...redactObject(meta)
  };
  const line = JSON.stringify(entry);
  if (level === 'error') {
    console.error(line);
  } else if (level === 'warn') {
    console.warn(line);
  } else {
    console.log(line);
  }
}

module.exports = {
  redactObject,
  logger: {
    info: (message, meta) => writeLog('info', message, meta),
    warn: (message, meta) => writeLog('warn', message, meta),
    error: (message, meta) => writeLog('error', message, meta)
  }
};
