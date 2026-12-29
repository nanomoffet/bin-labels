import os from 'node:os';
import path from 'node:path';

// All deployment-specific settings come from the environment, so moving from
// "my laptop" to "a box on the LAN" to "the cloud" is a config change only.

function lanIp() {
  for (const addrs of Object.values(os.networkInterfaces())) {
    for (const a of addrs ?? []) {
      if (a.family === 'IPv4' && !a.internal) return a.address;
    }
  }
  return 'localhost';
}

export const PORT = Number(process.env.PORT || 3000);
export const HOST = process.env.HOST || '0.0.0.0';

// The address printed into every QR code. Set this to a stable hostname you
// control (e.g. http://bins.home.arpa or https://bins.example.com) before
// printing labels you intend to keep. Default: this machine's LAN IP, so a
// phone on the same Wi-Fi can scan during development.
export const BASE_URL = (process.env.BASE_URL || `http://${lanIp()}:${PORT}`).replace(/\/+$/, '');

// Database and uploaded photos live here. Back up / mount this one folder.
export const DATA_DIR = path.resolve(process.env.DATA_DIR || 'data');
export const UPLOAD_DIR = path.join(DATA_DIR, 'photos');

// Optional HTTP basic auth. Leave unset on a trusted LAN; set both before
// exposing the app to the internet.
export const APP_USER = process.env.APP_USER || '';
export const APP_PASSWORD = process.env.APP_PASSWORD || '';
