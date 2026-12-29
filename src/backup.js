import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { BACKUP_DIR, BACKUP_KEEP, BACKUP_INTERVAL_HOURS, UPLOAD_DIR } from './config.js';
import * as db from './db.js';

// Layout of BACKUP_DIR:
//   bins-2026-12-29_0300.db   one consistent database snapshot per run
//   photos/                   every photo any kept snapshot refers to
// Photos never change once uploaded, so each run only copies new ones, and
// photos no kept snapshot needs any more are removed when old snapshots go.
// To restore: stop the app, copy a snapshot to DATA_DIR/bins.db (delete any
// bins.db-wal / bins.db-shm next to it) and copy photos/ to DATA_DIR/photos.

const PHOTO_DIR = path.join(BACKUP_DIR, 'photos');
const SNAP_RE = /^bins-\d{4}-\d{2}-\d{2}_\d{4}\.db$/;

export function listBackups() {
  if (!fs.existsSync(BACKUP_DIR)) return [];
  return fs.readdirSync(BACKUP_DIR).filter((f) => SNAP_RE.test(f)).sort().reverse().map((name) => {
    const st = fs.statSync(path.join(BACKUP_DIR, name));
    return { name, at: st.mtime, size: st.size };
  });
}

const photoFiles = (snapshot) => {
  const s = new DatabaseSync(snapshot, { readOnly: true });
  try { return s.prepare('SELECT filename FROM photos').all().map((r) => r.filename); } finally { s.close(); }
};

export function runBackup() {
  fs.mkdirSync(PHOTO_DIR, { recursive: true });
  const stamp = new Date().toISOString().slice(0, 16).replace('T', '_').replace(':', '');
  const name = `bins-${stamp}.db`;
  const file = path.join(BACKUP_DIR, name);
  const tmp = file + '.tmp';
  fs.rmSync(tmp, { force: true });
  db.backupTo(tmp);
  fs.renameSync(tmp, file); // a snapshot only appears once it's complete

  let copied = 0;
  for (const f of photoFiles(file)) {
    const dest = path.join(PHOTO_DIR, f);
    if (fs.existsSync(dest)) continue;
    try { fs.copyFileSync(path.join(UPLOAD_DIR, f), dest); copied++; } catch (e) { if (e.code !== 'ENOENT') throw e; }
  }

  // Keep the newest BACKUP_KEEP snapshots, then drop photos none of them use.
  const snaps = listBackups();
  for (const old of snaps.slice(BACKUP_KEEP)) fs.rmSync(path.join(BACKUP_DIR, old.name), { force: true });
  const needed = new Set(snaps.slice(0, BACKUP_KEEP).flatMap((s) => photoFiles(path.join(BACKUP_DIR, s.name))));
  for (const f of fs.readdirSync(PHOTO_DIR)) if (!needed.has(f)) fs.rmSync(path.join(PHOTO_DIR, f), { force: true });

  return { name, copied };
}

/** Backs up now if the newest backup is older than the interval, then checks hourly. */
export function scheduleBackups() {
  if (!(BACKUP_INTERVAL_HOURS > 0)) return;
  const check = () => {
    const last = listBackups()[0];
    if (last && Date.now() - last.at.getTime() < BACKUP_INTERVAL_HOURS * 3600e3) return;
    try {
      const { name, copied } = runBackup();
      console.log(`Backup ${name} written to ${BACKUP_DIR} (${copied} new photo${copied === 1 ? '' : 's'})`);
    } catch (e) {
      console.error('Backup failed:', e);
    }
  };
  setTimeout(check, 10e3).unref();
  setInterval(check, 3600e3).unref();
}
