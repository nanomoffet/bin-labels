import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import express from 'express';
import multer from 'multer';
import QRCode from 'qrcode';
import {
  PORT, HOST, BASE_URL, BASE_URL_WARNING, UPLOAD_DIR, DATA_DIR, BACKUP_DIR, BACKUP_KEEP, BACKUP_INTERVAL_HOURS,
  USERS, AI_ENABLED, AI_MODEL, ANDROID_PACKAGE, ANDROID_CERT_SHA256,
} from './config.js';
import * as db from './db.js';
import * as views from './views.js';
import { listBackups, runBackup, scheduleBackups } from './backup.js';
import { suggestItems, AiError } from './ai.js';

const app = express();
app.disable('x-powered-by');
app.set('trust proxy', true); // fine behind a reverse proxy later

// Lets Android open https label links in the app without asking (App Links).
// Public on purpose: Android fetches it without logging in.
app.get('/.well-known/assetlinks.json', (_req, res) => {
  if (!ANDROID_CERT_SHA256.length) return res.status(404).json([]);
  res.json([{
    relation: ['delegate_permission/common.handle_all_urls'],
    target: { namespace: 'android_app', package_name: ANDROID_PACKAGE, sha256_cert_fingerprints: ANDROID_CERT_SHA256 },
  }]);
});

// Optional logins (APP_USERS, or APP_USER + APP_PASSWORD). The name a person
// logs in with is what the change history shows.
if (USERS.size) {
  const same = (a, b) => {
    const x = Buffer.from(a), y = Buffer.from(b);
    return x.length === y.length && crypto.timingSafeEqual(x, y);
  };
  app.use((req, res, next) => {
    const [scheme, token] = (req.headers.authorization || '').split(' ');
    const decoded = scheme === 'Basic' && token ? Buffer.from(token, 'base64').toString() : '';
    const i = decoded.indexOf(':');
    const user = i > 0 ? decoded.slice(0, i) : '';
    const expected = USERS.get(user);
    // Compare against a dummy when the user is unknown, so timing doesn't reveal which names exist.
    if (same(decoded.slice(i + 1), expected ?? '\0'.repeat(32)) && expected !== undefined) {
      req.user = user;
      return next();
    }
    res.set('WWW-Authenticate', 'Basic realm="Bins", charset="UTF-8"').status(401).send('Login required');
  });
}

app.use(express.urlencoded({ extended: false }));
app.use(express.static(path.resolve(import.meta.dirname, '../public')));
app.use('/photos', express.static(UPLOAD_DIR, { maxAge: '30d', immutable: true }));

const upload = multer({
  storage: multer.diskStorage({
    destination: UPLOAD_DIR,
    filename: (_req, file, cb) => cb(null, crypto.randomUUID() + (path.extname(file.originalname).toLowerCase() || '.jpg')),
  }),
  limits: { fileSize: 20 * 1024 * 1024, files: 20 },
  fileFilter: (_req, file, cb) => cb(null, file.mimetype.startsWith('image/')),
});

const binUrl = (bin) => `${BASE_URL}/b/${bin.code}`;
const qrSvg = (bin) => QRCode.toString(binUrl(bin), { type: 'svg', margin: 1, errorCorrectionLevel: 'M' });
const clean = (s, max = 500) => String(s ?? '').trim().slice(0, max);
const qtyOf = (v) => Math.max(1, Math.min(9999, parseInt(v, 10) || 1));
const back = (res, bin) => res.redirect(303, `/b/${bin.code}`);
const all = (v) => [].concat(v ?? []);

/** Who made a change from the web pages: the login name, or "web". */
const webCtx = (req) => ({ actor: req.user || 'web' });

// Resolve :code to a bin for every /b/:code/* route.
function resolveBin(req, res, next, code) {
  req.bin = db.getBin(code);
  if (!req.bin) {
    if (req.originalUrl.startsWith('/api/')) return res.status(404).json({ status: 'error', error: 'bin not found' });
    return res.status(404).send(views.messagePage('Bin not found',
      'This label doesn’t match any bin. It may have been deleted.'));
  }
  next();
}
app.param('code', resolveBin);
// Items and photos named in a URL must belong to that bin.
const withItem = (req, res, next) => {
  req.item = db.getItem(req.bin.id, Number(req.params.id));
  req.item ? next() : back(res, req.bin);
};
const withPhoto = (req, res, next) => {
  req.photo = db.getPhoto(req.bin.id, Number(req.params.id));
  req.photo ? next() : back(res, req.bin);
};

app.get('/', (req, res) => {
  const q = clean(req.query.q, 100);
  const location = clean(req.query.loc, 100) || undefined;
  const tag = db.normalizeTags(clean(req.query.tag, 30)) || undefined;
  res.send(views.homePage({
    q, results: q ? db.search(q) : null,
    bins: q ? null : db.listBins({ location, tag }),
    filter: { location, tag },
    locations: db.listLocations(), tags: db.listTags(),
  }));
});

app.post('/bins', (req, res) => {
  const name = clean(req.body.name, 100);
  if (!name) return res.redirect(303, '/');
  const code = db.createBin({ name, location: clean(req.body.location, 100), tags: clean(req.body.tags, 300) }, webCtx(req));
  res.redirect(303, `/b/${code}`);
});

app.get('/b/:code', async (req, res) => {
  const { bin } = req;
  res.send(views.binPage({
    bin, items: db.listItems(bin.id), photos: db.listPhotos(bin.id), events: db.listEvents(bin.id, 8),
    locations: db.listLocations(), qrSvg: await qrSvg(bin), url: binUrl(bin), aiEnabled: AI_ENABLED,
  }));
});

app.post('/b/:code', (req, res) => {
  db.updateBin(req.bin, {
    name: clean(req.body.name, 100), location: clean(req.body.location, 100),
    notes: clean(req.body.notes, 2000), tags: clean(req.body.tags, 300),
  }, webCtx(req));
  back(res, req.bin);
});

app.post('/b/:code/delete', (req, res) => {
  db.deleteBin(req.bin);
  res.redirect(303, '/');
});

app.post('/b/:code/items', (req, res) => {
  const name = clean(req.body.name, 200);
  if (name) db.addItem(req.bin, { name, qty: qtyOf(req.body.qty) }, webCtx(req));
  back(res, req.bin);
});

// The reviewed list from "List items in this photo": parallel name/qty fields, plus the ticked indexes.
app.post('/b/:code/items/bulk', (req, res) => {
  const names = all(req.body.name), qtys = all(req.body.qty);
  for (const i of new Set(all(req.body.pick).map(Number))) {
    const name = clean(names[i], 200);
    if (name) db.addItem(req.bin, { name, qty: qtyOf(qtys[i]) }, webCtx(req));
  }
  back(res, req.bin);
});

app.post('/b/:code/items/:id/qty', withItem, (req, res) => {
  db.changeQty(req.item, req.body.delta === '-1' ? -1 : 1, webCtx(req));
  back(res, req.bin);
});

app.post('/b/:code/items/:id/delete', withItem, (req, res) => {
  db.deleteItem(req.item, webCtx(req));
  back(res, req.bin);
});

app.get('/b/:code/items/:id/move', withItem, (req, res) => {
  const q = clean(req.query.q, 100).toLowerCase();
  const bins = db.listBins().filter((b) => b.id !== req.bin.id &&
    (!q || `#${b.id} ${b.name} ${b.location}`.toLowerCase().includes(q)));
  res.send(views.movePage({ bin: req.bin, item: req.item, bins, q }));
});

app.post('/b/:code/items/:id/move', withItem, (req, res) => {
  const to = db.getBin(clean(req.body.to, 20));
  if (to) db.moveItem(req.item, to, webCtx(req));
  back(res, req.bin);
});

app.post('/b/:code/photos', upload.array('photos'), (req, res) => {
  for (const f of req.files ?? []) db.addPhoto(req.bin, f.filename, undefined, webCtx(req));
  back(res, req.bin);
});

app.post('/b/:code/photos/:id/delete', withPhoto, (req, res) => {
  db.deletePhoto(req.photo, webCtx(req));
  back(res, req.bin);
});

app.post('/b/:code/photos/:id/suggest', withPhoto, async (req, res) => {
  if (!AI_ENABLED) return back(res, req.bin);
  try {
    const existing = db.listItems(req.bin.id).map((i) => i.name);
    const suggestions = await suggestItems(path.join(UPLOAD_DIR, req.photo.filename), existing);
    res.send(views.suggestPage({ bin: req.bin, photo: req.photo, suggestions }));
  } catch (e) {
    if (!(e instanceof AiError)) throw e;
    res.status(502).send(views.messagePage('Couldn’t list items', e.message, `/b/${req.bin.code}`));
  }
});

app.get('/b/:code/history', (req, res) => {
  res.send(views.historyPage({ bin: req.bin, events: db.listEvents(req.bin.id, 1000) }));
});

app.get('/b/:code/qr.svg', async (req, res) => {
  res.type('image/svg+xml').send(await qrSvg(req.bin));
});

app.get('/labels', async (req, res) => {
  const codes = all(req.query.bin);
  const bins = codes.length ? db.getBinsByCodes(codes) : db.listBins();
  const size = Object.hasOwn(views.LABEL_SIZES, req.query.size) ? req.query.size : views.DEFAULT_LABEL_SIZE;
  const labels = await Promise.all(bins.map(async (bin) => ({ bin, qrSvg: await qrSvg(bin) })));
  res.send(views.labelsPage({ labels, size, warning: BASE_URL_WARNING }));
});

// Setup and health at a glance: label address, backups, logins, AI.
const systemInfo = () => ({
  baseUrl: BASE_URL, baseUrlWarning: BASE_URL_WARNING, dataDir: DATA_DIR,
  backupDir: BACKUP_DIR, backupKeep: BACKUP_KEEP, backupInterval: BACKUP_INTERVAL_HOURS, backups: listBackups(),
  logins: [...USERS.keys()], aiEnabled: AI_ENABLED, aiModel: AI_MODEL, assetLinks: ANDROID_CERT_SHA256.length > 0,
});
app.get('/system', (req, res) => res.send(views.systemPage({ ...systemInfo(), notice: clean(req.query.notice, 200) })));
app.post('/system/backup', (_req, res) => {
  const { name } = runBackup();
  res.redirect(303, `/system?notice=${encodeURIComponent(`Backup ${name} saved.`)}`);
});

// ---- JSON API for the Android app (see db.js "Sync API") ----
const api = express.Router();
api.use(express.json({ limit: '1mb' }));
api.param('code', resolveBin);

/** Who made a change from the app: login name and/or the device name the app sends. */
const apiActor = (req) => {
  const device = clean(req.get('X-Client-Name'), 40).replace(/[\r\n]/g, ' ');
  return req.user && device ? `${req.user} (${device})` : req.user || device || 'app';
};

api.get('/snapshot', (_req, res) => {
  res.json({
    baseUrl: BASE_URL, serverTime: new Date().toISOString(),
    features: { suggestItems: AI_ENABLED, history: true, moveItems: true, tags: true },
    bins: db.snapshot(),
  });
});

// Body: {ops: [{id, type, at?, ...}]}. Applied in order; each result reports
// applied / duplicate (already applied earlier) / rejected (dropped for good).
api.post('/ops', (req, res) => {
  const ops = Array.isArray(req.body?.ops) ? req.body.ops.slice(0, 500) : [];
  const actor = apiActor(req);
  res.json({ results: ops.map((op) => db.applyOp(op, actor)) });
});

// Multipart: fields opId, code, uid, at? + file "photo".
api.post('/photos', upload.single('photo'), (req, res) => {
  const { opId, code, uid, at } = req.body ?? {};
  if (!req.file) return res.status(400).json({ id: opId, status: 'rejected', error: 'no image file' });
  const result = db.applyPhotoUpload({ opId, code, uid, filename: req.file.filename, at: Number(at) || at }, apiActor(req));
  if (result.status !== 'applied') fs.rm(req.file.path, { force: true }, () => {});
  res.json(result);
});

// "List items in this photo". Multipart with a "photo" file (one not uploaded
// yet), or a photoUid of one already on the server; optional bin code so items
// already listed are left out. Returns {items: [{name, qty}]}.
api.post('/suggest-items', upload.single('photo'), async (req, res) => {
  const tmp = req.file?.path;
  try {
    if (!AI_ENABLED) return res.status(503).json({ status: 'error', error: 'Photo item listing isn’t set up on the server (no ANTHROPIC_API_KEY).' });
    const photo = tmp ? null : db.getPhotoByUid(req.body?.photoUid);
    if (!tmp && !photo) return res.status(404).json({ status: 'error', error: 'Photo not found on the server.' });
    const bin = db.getBin(clean(req.body?.code, 20));
    const existing = bin ? db.listItems(bin.id).map((i) => i.name) : [];
    const items = await suggestItems(tmp ?? path.join(UPLOAD_DIR, photo.filename), existing);
    res.json({ items });
  } catch (e) {
    if (!(e instanceof AiError)) throw e;
    res.status(502).json({ status: 'error', error: e.message });
  } finally {
    if (tmp) fs.rm(tmp, { force: true }, () => {});
  }
});

api.get('/bins/:code/history', (req, res) => {
  res.json({ events: db.listEvents(req.bin.id, 500).map((e) => ({ at: e.at.replace(' ', 'T') + 'Z', actor: e.actor, summary: e.summary })) });
});

app.use('/api', api);

app.use((err, req, res, _next) => {
  console.error(err);
  if (req.originalUrl.startsWith('/api/')) return res.status(err.status || 500).json({ status: 'error', error: err.message });
  const msg = err instanceof multer.MulterError ? `Upload failed: ${err.message}` : 'Something went wrong.';
  res.status(err instanceof multer.MulterError ? 400 : 500).send(views.messagePage('Error', msg));
});

app.listen(PORT, HOST, () => {
  console.log(`Bins running on http://${HOST}:${PORT}`);
  console.log(`QR codes point to ${BASE_URL}  (set BASE_URL to change)`);
  if (BASE_URL_WARNING) console.warn(`Warning: ${BASE_URL_WARNING}`);
  console.log(`Data stored in ${DATA_DIR}; backups in ${BACKUP_DIR}`);
  console.log(USERS.size ? `Login required (${USERS.size} user${USERS.size === 1 ? '' : 's'})` : 'No login required (set APP_USERS to add one)');
  console.log(AI_ENABLED ? `Photo item listing on (${AI_MODEL})` : 'Photo item listing off (set ANTHROPIC_API_KEY to turn on)');
  scheduleBackups();
});
