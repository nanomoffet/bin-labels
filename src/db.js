import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { DATA_DIR, UPLOAD_DIR } from './config.js';

fs.mkdirSync(UPLOAD_DIR, { recursive: true });

const db = new DatabaseSync(path.join(DATA_DIR, 'bins.db'));
db.exec(`
  PRAGMA journal_mode = WAL;
  PRAGMA foreign_keys = ON;

  CREATE TABLE IF NOT EXISTS bins (
    id         INTEGER PRIMARY KEY,
    code       TEXT NOT NULL UNIQUE,          -- short id printed in the QR URL
    name       TEXT NOT NULL,
    location   TEXT NOT NULL DEFAULT '',
    notes      TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    updated_at TEXT NOT NULL DEFAULT (datetime('now'))
  );

  CREATE TABLE IF NOT EXISTS items (
    id     INTEGER PRIMARY KEY,
    bin_id INTEGER NOT NULL REFERENCES bins(id) ON DELETE CASCADE,
    name   TEXT NOT NULL,
    qty    INTEGER NOT NULL DEFAULT 1
  );
  CREATE INDEX IF NOT EXISTS items_bin ON items(bin_id);

  CREATE TABLE IF NOT EXISTS photos (
    id         INTEGER PRIMARY KEY,
    bin_id     INTEGER NOT NULL REFERENCES bins(id) ON DELETE CASCADE,
    filename   TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT (datetime('now'))
  );
  CREATE INDEX IF NOT EXISTS photos_bin ON photos(bin_id);

  -- Ids of sync operations already applied, so a client retrying after a
  -- dropped connection never applies the same change twice.
  CREATE TABLE IF NOT EXISTS applied_ops (
    id         TEXT PRIMARY KEY,
    applied_at TEXT NOT NULL DEFAULT (datetime('now'))
  );
`);

// Migration: items and photos get a globally unique uid so the Android app can
// create them offline and refer to them before the server has seen them.
for (const table of ['items', 'photos']) {
  const cols = db.prepare(`PRAGMA table_info(${table})`).all().map((c) => c.name);
  if (!cols.includes('uid')) db.exec(`ALTER TABLE ${table} ADD COLUMN uid TEXT`);
  db.exec(`
    UPDATE ${table} SET uid = lower(hex(randomblob(16))) WHERE uid IS NULL;
    CREATE UNIQUE INDEX IF NOT EXISTS ${table}_uid ON ${table}(uid);
  `);
}

// Unambiguous characters only (no 0/o, 1/l/i) so codes can be read off a label.
const ALPHABET = 'abcdefghjkmnpqrstuvwxyz23456789';
function newCode(len = 6) {
  const bytes = crypto.randomBytes(len);
  return Array.from(bytes, (b) => ALPHABET[b % ALPHABET.length]).join('');
}

const touch = db.prepare(`UPDATE bins SET updated_at = datetime('now') WHERE id = ?`);

export function createBin({ name, location = '', notes = '' }) {
  const insert = db.prepare(`INSERT INTO bins (code, name, location, notes) VALUES (?, ?, ?, ?)`);
  for (;;) {
    const code = newCode();
    try {
      insert.run(code, name, location, notes);
      return code;
    } catch (e) {
      if (!String(e.message).includes('UNIQUE')) throw e;
    }
  }
}

export function getBin(code) {
  return db.prepare(`SELECT * FROM bins WHERE code = ?`).get(String(code).toLowerCase());
}

export function updateBin(id, { name, location, notes }) {
  db.prepare(`UPDATE bins SET name = ?, location = ?, notes = ?, updated_at = datetime('now') WHERE id = ?`)
    .run(name, location, notes, id);
}

export function deleteBin(id) {
  const files = listPhotos(id).map((p) => p.filename);
  db.prepare(`DELETE FROM bins WHERE id = ?`).run(id);
  for (const f of files) fs.rm(path.join(UPLOAD_DIR, f), { force: true }, () => {});
}

export function listBins() {
  return db.prepare(`
    SELECT b.*,
           (SELECT COUNT(*) FROM items i WHERE i.bin_id = b.id) AS item_count,
           (SELECT group_concat(name, ', ') FROM (SELECT name FROM items i WHERE i.bin_id = b.id ORDER BY i.id LIMIT 6)) AS preview
    FROM bins b ORDER BY b.id
  `).all();
}

export function getBinsByCodes(codes) {
  const stmt = db.prepare(`SELECT * FROM bins WHERE code = ?`);
  return codes.map((c) => stmt.get(String(c).toLowerCase())).filter(Boolean);
}

/** Bins whose name/location/notes or any item matches q, with the matching items. */
export function searchBins(q) {
  const like = `%${q.replace(/[\\%_]/g, (c) => '\\' + c)}%`;
  const bins = db.prepare(`
    SELECT DISTINCT b.* FROM bins b LEFT JOIN items i ON i.bin_id = b.id
    WHERE b.name LIKE ?1 ESCAPE '\\' OR b.location LIKE ?1 ESCAPE '\\'
       OR b.notes LIKE ?1 ESCAPE '\\' OR i.name LIKE ?1 ESCAPE '\\'
    ORDER BY b.id
  `).all(like);
  const itemStmt = db.prepare(`SELECT * FROM items WHERE bin_id = ? AND name LIKE ? ESCAPE '\\' ORDER BY id`);
  return bins.map((b) => ({ ...b, matches: itemStmt.all(b.id, like) }));
}

export function listItems(binId) {
  return db.prepare(`SELECT * FROM items WHERE bin_id = ? ORDER BY id`).all(binId);
}

export function addItem(binId, name, qty = 1, uid = crypto.randomUUID()) {
  db.prepare(`INSERT INTO items (bin_id, name, qty, uid) VALUES (?, ?, ?, ?)`).run(binId, name, qty, uid);
  touch.run(binId);
}

export function changeQty(binId, itemId, delta) {
  db.prepare(`UPDATE items SET qty = MAX(1, qty + ?) WHERE id = ? AND bin_id = ?`).run(delta, itemId, binId);
  touch.run(binId);
}

export function deleteItem(binId, itemId) {
  db.prepare(`DELETE FROM items WHERE id = ? AND bin_id = ?`).run(itemId, binId);
  touch.run(binId);
}

export function listPhotos(binId) {
  return db.prepare(`SELECT * FROM photos WHERE bin_id = ? ORDER BY id`).all(binId);
}

export function addPhoto(binId, filename, uid = crypto.randomUUID()) {
  db.prepare(`INSERT INTO photos (bin_id, filename, uid) VALUES (?, ?, ?)`).run(binId, filename, uid);
  touch.run(binId);
}

export function deletePhoto(binId, photoId) {
  const p = db.prepare(`SELECT * FROM photos WHERE id = ? AND bin_id = ?`).get(photoId, binId);
  if (!p) return;
  db.prepare(`DELETE FROM photos WHERE id = ?`).run(photoId);
  fs.rm(path.join(UPLOAD_DIR, p.filename), { force: true }, () => {});
  touch.run(binId);
}

// ---------------------------------------------------------------------------
// Sync API for the Android app.
//
// The app keeps a full local copy. It pulls snapshot() and pushes a queue of
// operations. Operations describe intent ("qty +1", not "qty = 4") so edits
// from several people merge, and each carries a unique id so retries are safe.
// ---------------------------------------------------------------------------

export const CODE_RE = /^[a-z0-9]{4,16}$/;

export function snapshot() {
  const items = db.prepare(`SELECT bin_id, uid, name, qty FROM items ORDER BY id`).all();
  const photos = db.prepare(`SELECT bin_id, uid, filename FROM photos ORDER BY id`).all();
  const byBin = (rows) => rows.reduce((m, r) => ((m[r.bin_id] ??= []).push(r), m), {});
  const itemsBy = byBin(items), photosBy = byBin(photos);
  return db.prepare(`SELECT * FROM bins ORDER BY id`).all().map((b) => ({
    code: b.code, number: b.id, name: b.name, location: b.location, notes: b.notes,
    updatedAt: b.updated_at,
    items: (itemsBy[b.id] ?? []).map(({ uid, name, qty }) => ({ uid, name, qty })),
    photos: (photosBy[b.id] ?? []).map(({ uid, filename }) => ({ uid, path: `/photos/${filename}` })),
  }));
}

const str = (v, max) => String(v ?? '').trim().slice(0, max);
const binByCode = (code) => getBin(String(code ?? ''));
const itemByUid = (uid) => db.prepare(`SELECT * FROM items WHERE uid = ?`).get(String(uid ?? ''));

class Rejected extends Error {}
const need = (cond, msg) => { if (!cond) throw new Rejected(msg); };

const handlers = {
  'bin.create'(op) {
    const code = String(op.code ?? '').toLowerCase();
    need(CODE_RE.test(code), 'invalid code');
    need(!getBin(code), 'code already in use');
    const name = str(op.name, 100);
    need(name, 'name required');
    db.prepare(`INSERT INTO bins (code, name, location, notes) VALUES (?, ?, ?, ?)`)
      .run(code, name, str(op.location, 100), str(op.notes, 2000));
  },
  'bin.update'(op) {
    const bin = binByCode(op.code);
    need(bin, 'bin not found');
    updateBin(bin.id, {
      name: str(op.name, 100) || bin.name,
      location: op.location === undefined ? bin.location : str(op.location, 100),
      notes: op.notes === undefined ? bin.notes : str(op.notes, 2000),
    });
  },
  'bin.delete'(op) {
    const bin = binByCode(op.code);
    if (bin) deleteBin(bin.id); // already gone is fine
  },
  'item.add'(op) {
    const bin = binByCode(op.code);
    need(bin, 'bin not found');
    const name = str(op.name, 200);
    need(name, 'name required');
    need(op.uid && !itemByUid(op.uid), 'invalid or duplicate uid');
    addItem(bin.id, name, Math.max(1, Math.min(9999, parseInt(op.qty, 10) || 1)), String(op.uid));
  },
  'item.qty'(op) {
    const item = itemByUid(op.uid);
    need(item, 'item not found');
    const delta = Math.max(-9999, Math.min(9999, parseInt(op.delta, 10) || 0));
    changeQty(item.bin_id, item.id, delta);
  },
  'item.delete'(op) {
    const item = itemByUid(op.uid);
    if (item) deleteItem(item.bin_id, item.id);
  },
  'photo.delete'(op) {
    const p = db.prepare(`SELECT * FROM photos WHERE uid = ?`).get(String(op.uid ?? ''));
    if (p) deletePhoto(p.bin_id, p.id);
  },
};

const seenOp = db.prepare(`SELECT 1 FROM applied_ops WHERE id = ?`);
const markOp = db.prepare(`INSERT INTO applied_ops (id) VALUES (?)`);

/**
 * Apply one operation atomically. Returns {id, status: applied|duplicate|rejected, error?}.
 * `run` overrides the handler (used for photo uploads, which arrive as multipart).
 */
export function applyOp(op, run) {
  const id = String(op?.id ?? '');
  if (!id) return { id, status: 'rejected', error: 'missing op id' };
  if (seenOp.get(id)) return { id, status: 'duplicate' };
  run ??= Object.hasOwn(handlers, op.type) ? () => handlers[op.type](op) : null;
  if (!run) return { id, status: 'rejected', error: `unknown op type: ${op.type}` };
  db.exec('BEGIN');
  try {
    run();
    markOp.run(id);
    db.exec('COMMIT');
    return { id, status: 'applied' };
  } catch (e) {
    db.exec('ROLLBACK');
    if (e instanceof Rejected) {
      // Record rejections too, so a retry gets the same answer.
      markOp.run(id);
      return { id, status: 'rejected', error: e.message };
    }
    throw e;
  }
}

/** Photo upload as an operation (file already saved to UPLOAD_DIR by multer). */
export function applyPhotoUpload({ opId, code, uid, filename }) {
  return applyOp({ id: opId }, () => {
    const bin = binByCode(code);
    need(bin, 'bin not found');
    need(uid && !db.prepare(`SELECT 1 FROM photos WHERE uid = ?`).get(String(uid)), 'invalid or duplicate uid');
    addPhoto(bin.id, filename, String(uid));
  });
}
