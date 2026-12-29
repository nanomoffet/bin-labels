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
`);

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

export function addItem(binId, name, qty = 1) {
  db.prepare(`INSERT INTO items (bin_id, name, qty) VALUES (?, ?, ?)`).run(binId, name, qty);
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

export function addPhoto(binId, filename) {
  db.prepare(`INSERT INTO photos (bin_id, filename) VALUES (?, ?)`).run(binId, filename);
  touch.run(binId);
}

export function deletePhoto(binId, photoId) {
  const p = db.prepare(`SELECT * FROM photos WHERE id = ? AND bin_id = ?`).get(photoId, binId);
  if (!p) return;
  db.prepare(`DELETE FROM photos WHERE id = ?`).run(photoId);
  fs.rm(path.join(UPLOAD_DIR, p.filename), { force: true }, () => {});
  touch.run(binId);
}
