import os from 'node:os';
import path from 'node:path';
import net from 'node:net';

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

/** Why BASE_URL is a poor thing to print on permanent labels, or null if it's fine. */
export const BASE_URL_WARNING = (() => {
  let host;
  try { host = new URL(BASE_URL).hostname.replace(/^\[|\]$/g, ''); } catch { return 'BASE_URL is not a valid URL.'; }
  if (host === 'localhost' || host.endsWith('.localhost')) return `Labels point to ${host}, which only works on this computer.`;
  if (net.isIP(host)) return `Labels point to the IP address ${host}. If it changes (a router restart can do that) or the app moves to another machine, printed labels stop working. Use a hostname instead; see “Choosing the label address” in the README.`;
  return null;
})();

// Database and uploaded photos live here. Back up / mount this one folder.
export const DATA_DIR = path.resolve(process.env.DATA_DIR || 'data');
export const UPLOAD_DIR = path.join(DATA_DIR, 'photos');

// Automatic backups: a consistent copy of the database plus every photo it
// refers to, taken every BACKUP_INTERVAL_HOURS, newest BACKUP_KEEP kept.
// Point BACKUP_DIR at a different disk or a synced folder to keep it off-site.
export const BACKUP_DIR = path.resolve(process.env.BACKUP_DIR || path.join(DATA_DIR, 'backups'));
export const BACKUP_KEEP = Math.max(1, Number(process.env.BACKUP_KEEP || 14));
export const BACKUP_INTERVAL_HOURS = Number(process.env.BACKUP_INTERVAL_HOURS ?? 24); // 0 = off

// Logins. APP_USERS="alice:secret1,bob:secret2" gives each person their own
// name in the change history. APP_USER + APP_PASSWORD is the single-login form.
// Leave all unset on a trusted LAN; set before exposing the app to the internet.
export const USERS = (() => {
  const users = new Map();
  for (const pair of (process.env.APP_USERS || '').split(',')) {
    const i = pair.indexOf(':');
    if (i > 0) users.set(pair.slice(0, i).trim(), pair.slice(i + 1));
  }
  if (process.env.APP_USER && process.env.APP_PASSWORD) users.set(process.env.APP_USER, process.env.APP_PASSWORD);
  return users;
})();

// "List items in this photo" uses Claude. Needs ANTHROPIC_API_KEY (or another
// credential the Anthropic SDK picks up); the button is hidden without one.
export const AI_ENABLED = Boolean(process.env.ANTHROPIC_API_KEY || process.env.ANTHROPIC_AUTH_TOKEN);
export const AI_MODEL = process.env.AI_MODEL || 'claude-opus-5-5';

// SHA-256 fingerprint(s) of the Android app's signing certificate, comma
// separated. Served at /.well-known/assetlinks.json so that, on an https
// domain, label links open the Android app with no setup on the phone.
export const ANDROID_PACKAGE = 'io.github.nanomoffet.bins';
export const ANDROID_CERT_SHA256 = (process.env.ANDROID_CERT_SHA256 || '')
  .split(',').map((s) => s.trim().toUpperCase()).filter(Boolean);
