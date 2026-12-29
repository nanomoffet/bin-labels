import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { DATA_DIR, UPLOAD_DIR } from './config.js';

fs.mkdirSync(UPLOAD_DIR, { recursive: true });

export const DB_PATH = path.join(DATA_DIR, 'bins.db');
const db = new DatabaseSync(DB_PATH);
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

  -- Change history, one line per change, shown on each bin's page.
  CREATE TABLE IF NOT EXISTS events (
    id       INTEGER PRIMARY KEY,
    bin_id   INTEGER NOT NULL REFERENCES bins(id) ON DELETE CASCADE,
    at       TEXT NOT NULL,
    actor    TEXT NOT NULL,
    kind     TEXT NOT NULL,
    item_uid TEXT,
    summary  TEXT NOT NULL,
    data     TEXT
  );
  CREATE INDEX IF NOT EXISTS events_bin ON events(bin_id, id);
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
// Migration: tags, stored normalized as "camping,holiday" (lowercase, sorted).
if (!db.prepare(`PRAGMA table_info(bins)`).all().some((c) => c.name === 'tags')) {
  db.exec(`ALTER TABLE bins ADD COLUMN tags TEXT NOT NULL DEFAULT ''`);
}

// Unambiguous characters only (no 0/o, 1/l/i) so codes can be read off a label.
const ALPHABET = 'abcdefghjkmnpqrstuvwxyz23456789';
function newCode(len = 6) {
  const bytes = crypto.randomBytes(len);
  return Array.from(bytes, (b) => ALPHABET[b % ALPHABET.length]).join('');
}

/** "Camping, holiday ,camping" -> "camping,holiday". Accepts a string or an array. */
export function normalizeTags(v) {
  const list = (Array.isArray(v) ? v : String(v ?? '').split(','))
    .map((t) => String(t).trim().replace(/^#/, '').replace(/\s+/g, ' ').toLowerCase().slice(0, 30))
    .filter(Boolean);
  return [...new Set(list)].sort().slice(0, 20).join(',');
}
export const tagList = (tags) => (tags ? tags.split(',') : []);

// ---------------------------------------------------------------------------
// History. Every change goes through a function below that takes a ctx:
// {actor: who made it, at: when (SQLite UTC datetime; defaults to now)}.
// ---------------------------------------------------------------------------

const sqlNow = () => new Date().toISOString().slice(0, 19).replace('T', ' ');

/** Turns a client-supplied time into a SQLite datetime, or now if it's missing or implausible. */
export function clientTime(v) {
  const t = typeof v === 'number' ? v : Date.parse(v);
  const now = Date.now();
  if (!Number.isFinite(t) || t > now + 5 * 60e3 || t < now - 60 * 86400e3) return sqlNow();
  return new Date(t).toISOString().slice(0, 19).replace('T', ' ');
}

const ctxOf = (ctx = {}) => ({ actor: String(ctx.actor || 'web').slice(0, 80), at: ctx.at || sqlNow() });
const insertEvent = db.prepare(`INSERT INTO events (bin_id, at, actor, kind, item_uid, summary, data) VALUES (?, ?, ?, ?, ?, ?, ?)`);
function logEvent(binId, ctx, kind, summary, { itemUid = null, data = null } = {}) {
  const c = ctxOf(ctx);
  insertEvent.run(binId, c.at, c.actor, kind, itemUid, summary, data && JSON.stringify(data));
}

export function listEvents(binId, limit = 50) {
  return db.prepare(`SELECT at, actor, summary FROM events WHERE bin_id = ? ORDER BY at DESC, id DESC LIMIT ?`).all(binId, limit);
}

const qtyLabel = (name, qty) => (qty > 1 ? `${name} ×${qty}` : name);
const binName = (b) => `#${b.id} ${b.name}`;

// ---------------------------------------------------------------------------
// Bins
// ---------------------------------------------------------------------------

const touch = db.prepare(`UPDATE bins SET updated_at = datetime('now') WHERE id = ?`);

export function createBin({ code, name, location = '', notes = '', tags = '' }, ctx) {
  const insert = db.prepare(`INSERT INTO bins (code, name, location, notes, tags) VALUES (?, ?, ?, ?, ?)`);
  for (;;) {
    const c = code ?? newCode();
    try {
      const { lastInsertRowid } = insert.run(c, name, location, notes, normalizeTags(tags));
      logEvent(Number(lastInsertRowid), ctx, 'bin.create', location ? `Created bin in ${location}` : 'Created bin');
      return c;
    } catch (e) {
      if (code || !String(e.message).includes('UNIQUE')) throw e;
    }
  }
}

export function getBin(code) {
  return db.prepare(`SELECT * FROM bins WHERE code = ?`).get(String(code).toLowerCase());
}
const getBinById = (id) => db.prepare(`SELECT * FROM bins WHERE id = ?`).get(id);

/** Applies whichever of name/location/notes/tags are given, and records what changed. */
export function updateBin(bin, fields, ctx) {
  const next = {
    name: fields.name || bin.name,
    location: fields.location ?? bin.location,
    notes: fields.notes ?? bin.notes,
    tags: fields.tags === undefined ? bin.tags : normalizeTags(fields.tags),
  };
  const changes = [];
  if (next.name !== bin.name) changes.push(`Renamed from “${bin.name}” to “${next.name}”`);
  if (next.location !== bin.location) {
    changes.push(next.location ? (bin.location ? `Moved from ${bin.location} to ${next.location}` : `Location set to ${next.location}`) : 'Location cleared');
  }
  if (next.tags !== bin.tags) changes.push(next.tags ? `Tags: ${tagList(next.tags).join(', ')}` : 'Tags cleared');
  if (next.notes !== bin.notes) changes.push('Notes edited');
  if (!changes.length) return;
  db.prepare(`UPDATE bins SET name = ?, location = ?, notes = ?, tags = ?, updated_at = datetime('now') WHERE id = ?`)
    .run(next.name, next.location, next.notes, next.tags, bin.id);
  for (const c of changes) logEvent(bin.id, ctx, 'bin.update', c);
}

export function deleteBin(bin) {
  const files = listPhotos(bin.id).map((p) => p.filename);
  db.prepare(`DELETE FROM bins WHERE id = ?`).run(bin.id);
  for (const f of files) fs.rm(path.join(UPLOAD_DIR, f), { force: true }, () => {});
}

const binsWhere = (where) => db.prepare(`
  SELECT b.*,
         (SELECT COUNT(*) FROM items i WHERE i.bin_id = b.id) AS item_count,
         (SELECT group_concat(name, ', ') FROM (SELECT name FROM items i WHERE i.bin_id = b.id ORDER BY i.id LIMIT 6)) AS preview
  FROM bins b ${where} ORDER BY b.id`);

/** All bins, optionally only those at a location and/or with a tag. */
export function listBins({ location, tag } = {}) {
  const conds = [], args = [];
  if (location !== undefined) { conds.push('b.location = ?'); args.push(location); }
  if (tag) { conds.push(`(',' || b.tags || ',') LIKE ?`); args.push(`%,${tag},%`); }
  return binsWhere(conds.length ? `WHERE ${conds.join(' AND ')}` : '').all(...args);
}

export function getBinsByCodes(codes) {
  const stmt = db.prepare(`SELECT * FROM bins WHERE code = ?`);
  return codes.map((c) => stmt.get(String(c).toLowerCase())).filter(Boolean);
}

/** Locations in use, most used first, with counts. */
export function listLocations() {
  return db.prepare(`SELECT location AS name, COUNT(*) AS count FROM bins WHERE location != '' GROUP BY location ORDER BY count DESC, location`).all();
}

/** Tags in use, with counts. */
export function listTags() {
  const counts = new Map();
  for (const { tags } of db.prepare(`SELECT tags FROM bins WHERE tags != ''`).all()) {
    for (const t of tagList(tags)) counts.set(t, (counts.get(t) ?? 0) + 1);
  }
  return [...counts].map(([name, count]) => ({ name, count })).sort((a, b) => a.name.localeCompare(b.name));
}

/** Search: matching items (each with its bin), and bins matching by name, location, notes or tag. */
export function search(q) {
  const like = `%${q.replace(/[\\%_]/g, (c) => '\\' + c)}%`;
  const items = db.prepare(`
    SELECT i.name, i.qty, b.code, b.id AS bin_id, b.name AS bin_name, b.location
    FROM items i JOIN bins b ON b.id = i.bin_id
    WHERE i.name LIKE ?1 ESCAPE '\\' ORDER BY i.name COLLATE NOCASE, b.id LIMIT 200
  `).all(like);
  const bins = binsWhere(`WHERE b.name LIKE ?1 ESCAPE '\\' OR b.location LIKE ?1 ESCAPE '\\'
    OR b.notes LIKE ?1 ESCAPE '\\' OR b.tags LIKE ?1 ESCAPE '\\'`).all(like);
  return { items, bins };
}

// ---------------------------------------------------------------------------
// Items and photos
// ---------------------------------------------------------------------------

export function listItems(binId) {
  return db.prepare(`SELECT * FROM items WHERE bin_id = ? ORDER BY id`).all(binId);
}
export const getItem = (binId, itemId) => db.prepare(`SELECT * FROM items WHERE id = ? AND bin_id = ?`).get(itemId, binId);
const itemByUid = (uid) => db.prepare(`SELECT * FROM items WHERE uid = ?`).get(String(uid ?? ''));

export function addItem(bin, { name, qty = 1, uid = crypto.randomUUID() }, ctx) {
  db.prepare(`INSERT INTO items (bin_id, name, qty, uid) VALUES (?, ?, ?, ?)`).run(bin.id, name, qty, uid);
  touch.run(bin.id);
  logEvent(bin.id, ctx, 'item.add', `Added ${qtyLabel(name, qty)}`, { itemUid: uid });
}

/**
 * Quantity changes. Repeated taps by the same person within 15 minutes are
 * folded into one history line ("Batteries: 4 → 7") instead of one per tap.
 */
export function changeQty(item, delta, ctx) {
  const qty = Math.max(1, item.qty + delta);
  if (qty === item.qty) return;
  db.prepare(`UPDATE items SET qty = ? WHERE id = ?`).run(qty, item.id);
  touch.run(item.bin_id);
  const c = ctxOf(ctx);
  const last = db.prepare(`SELECT * FROM events WHERE bin_id = ? ORDER BY id DESC LIMIT 1`).get(item.bin_id);
  const recent = last && last.kind === 'item.qty' && last.item_uid === item.uid && last.actor === c.actor
    && Math.abs(Date.parse(c.at + 'Z') - Date.parse(last.at + 'Z')) < 15 * 60e3;
  const from = recent ? JSON.parse(last.data).from : item.qty;
  const summary = `${item.name}: ${from} → ${qty}`;
  if (recent) db.prepare(`UPDATE events SET at = ?, summary = ?, data = ? WHERE id = ?`).run(c.at, summary, JSON.stringify({ from, to: qty }), last.id);
  else logEvent(item.bin_id, c, 'item.qty', summary, { itemUid: item.uid, data: { from, to: qty } });
}

export function deleteItem(item, ctx) {
  db.prepare(`DELETE FROM items WHERE id = ?`).run(item.id);
  touch.run(item.bin_id);
  logEvent(item.bin_id, ctx, 'item.delete', `Removed ${qtyLabel(item.name, item.qty)}`, { itemUid: item.uid });
}

export function moveItem(item, toBin, ctx) {
  if (item.bin_id === toBin.id) return;
  const from = getBinById(item.bin_id);
  db.prepare(`UPDATE items SET bin_id = ? WHERE id = ?`).run(toBin.id, item.id);
  touch.run(from.id); touch.run(toBin.id);
  const label = qtyLabel(item.name, item.qty);
  logEvent(from.id, ctx, 'item.move', `Moved ${label} to ${binName(toBin)}`, { itemUid: item.uid });
  logEvent(toBin.id, ctx, 'item.move', `Moved ${label} here from ${binName(from)}`, { itemUid: item.uid });
}

export function listPhotos(binId) {
  return db.prepare(`SELECT * FROM photos WHERE bin_id = ? ORDER BY id`).all(binId);
}
export const getPhoto = (binId, photoId) => db.prepare(`SELECT * FROM photos WHERE id = ? AND bin_id = ?`).get(photoId, binId);
export const getPhotoByUid = (uid) => db.prepare(`SELECT * FROM photos WHERE uid = ?`).get(String(uid ?? ''));

export function addPhoto(bin, filename, uid = crypto.randomUUID(), ctx) {
  db.prepare(`INSERT INTO photos (bin_id, filename, uid) VALUES (?, ?, ?)`).run(bin.id, filename, uid);
  touch.run(bin.id);
  logEvent(bin.id, ctx, 'photo.add', 'Added a photo');
}

export function deletePhoto(photo, ctx) {
  db.prepare(`DELETE FROM photos WHERE id = ?`).run(photo.id);
  fs.rm(path.join(UPLOAD_DIR, photo.filename), { force: true }, () => {});
  touch.run(photo.bin_id);
  logEvent(photo.bin_id, ctx, 'photo.delete', 'Removed a photo');
}

/** Consistent copy of the whole database, safe while the app is running. */
export function backupTo(file) {
  db.prepare(`VACUUM INTO ?`).run(file);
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
    code: b.code, number: b.id, name: b.name, location: b.location, notes: b.notes, tags: tagList(b.tags),
    updatedAt: b.updated_at,
    items: (itemsBy[b.id] ?? []).map(({ uid, name, qty }) => ({ uid, name, qty })),
    photos: (photosBy[b.id] ?? []).map(({ uid, filename }) => ({ uid, path: `/photos/${filename}` })),
  }));
}

const str = (v, max) => String(v ?? '').trim().slice(0, max);
const binByCode = (code) => getBin(String(code ?? ''));
const qtyOf = (v) => Math.max(1, Math.min(9999, parseInt(v, 10) || 1));

class Rejected extends Error {}
const need = (cond, msg) => { if (!cond) throw new Rejected(msg); };

const handlers = {
  'bin.create'(op, ctx) {
    const code = String(op.code ?? '').toLowerCase();
    need(CODE_RE.test(code), 'invalid code');
    need(!getBin(code), 'code already in use');
    const name = str(op.name, 100);
    need(name, 'name required');
    createBin({ code, name, location: str(op.location, 100), notes: str(op.notes, 2000), tags: op.tags ?? '' }, ctx);
  },
  'bin.update'(op, ctx) {
    const bin = binByCode(op.code);
    need(bin, 'bin not found');
    updateBin(bin, {
      name: str(op.name, 100),
      location: op.location === undefined ? undefined : str(op.location, 100),
      notes: op.notes === undefined ? undefined : str(op.notes, 2000),
      tags: op.tags,
    }, ctx);
  },
  'bin.delete'(op) {
    const bin = binByCode(op.code);
    if (bin) deleteBin(bin); // already gone is fine
  },
  'item.add'(op, ctx) {
    const bin = binByCode(op.code);
    need(bin, 'bin not found');
    const name = str(op.name, 200);
    need(name, 'name required');
    need(op.uid && !itemByUid(op.uid), 'invalid or duplicate uid');
    addItem(bin, { name, qty: qtyOf(op.qty), uid: String(op.uid) }, ctx);
  },
  'item.qty'(op, ctx) {
    const item = itemByUid(op.uid);
    need(item, 'item not found');
    changeQty(item, Math.max(-9999, Math.min(9999, parseInt(op.delta, 10) || 0)), ctx);
  },
  'item.move'(op, ctx) {
    const item = itemByUid(op.uid);
    need(item, 'item not found');
    const to = binByCode(op.to);
    need(to, 'destination bin not found');
    moveItem(item, to, ctx);
  },
  'item.delete'(op, ctx) {
    const item = itemByUid(op.uid);
    if (item) deleteItem(item, ctx);
  },
  'photo.delete'(op, ctx) {
    const p = getPhotoByUid(op.uid);
    if (p) deletePhoto(p, ctx);
  },
};

const seenOp = db.prepare(`SELECT 1 FROM applied_ops WHERE id = ?`);
const markOp = db.prepare(`INSERT INTO applied_ops (id) VALUES (?)`);

/**
 * Apply one operation atomically. Returns {id, status: applied|duplicate|rejected, error?}.
 * `actor` is who sent it; `op.at` (when the change was made, maybe offline) dates its history.
 * `run` overrides the handler (used for photo uploads, which arrive as multipart).
 */
export function applyOp(op, actor, run) {
  const id = String(op?.id ?? '');
  if (!id) return { id, status: 'rejected', error: 'missing op id' };
  if (seenOp.get(id)) return { id, status: 'duplicate' };
  const ctx = { actor, at: clientTime(op.at) };
  run ??= Object.hasOwn(handlers, op.type) ? () => handlers[op.type](op, ctx) : null;
  if (!run) return { id, status: 'rejected', error: `unknown op type: ${op.type}` };
  db.exec('BEGIN');
  try {
    run(ctx);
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
export function applyPhotoUpload({ opId, code, uid, filename, at }, actor) {
  return applyOp({ id: opId, at }, actor, (ctx) => {
    const bin = binByCode(code);
    need(bin, 'bin not found');
    need(uid && !getPhotoByUid(uid), 'invalid or duplicate uid');
    addPhoto(bin, filename, String(uid), ctx);
  });
}
