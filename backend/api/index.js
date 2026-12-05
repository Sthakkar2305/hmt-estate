/**
 * Vercel Serverless Function Entrypoint for Vastum Estate (Himmatnagar Edition)
 * Works automatically when deployed via GitHub -> Vercel.
 */
const { app } = require('../src/server');

module.exports = (req, res) => {
  return app(req, res);
};
