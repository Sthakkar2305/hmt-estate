/**
 * Standalone Node HTTP server entrypoint for Docker / Private VPC deployment (Option A).
 * Handles graceful shutdown so PgBouncer/PostgreSQL connections close cleanly.
 */
const { app, prisma } = require('./server');
const { env } = require('./config/env');
const { logger } = require('./lib/logger');

const server = app.listen(env.server.port, '0.0.0.0', () => {
  logger.info('HMT Estate API listening', {
    port: env.server.port,
    environment: env.server.appEnv,
    databaseConfigured: env.database.isConfigured,
    databasePooled: env.database.isPooled
  });
});

async function shutdown(signal) {
  logger.info('Graceful shutdown initiated', { signal });
  server.close(async () => {
    try {
      await prisma.$disconnect();
    } catch (err) {
      logger.error('Error disconnecting Prisma client', { code: err.code || 'DISCONNECT_ERR' });
    }
    process.exit(0);
  });
}

process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('SIGINT', () => shutdown('SIGINT'));
