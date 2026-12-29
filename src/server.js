import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import express from 'express';
import multer from 'multer';
import QRCode from 'qrcode';
import { PORT, HOST, BASE_URL, UPLOAD_DIR, DATA_DIR, APP_USER, APP_PASSWORD } from './config.js';
import * as db from './db.js';
import * as views from './views.js';

const app = express();
app.disable('x-powered-by');
app.set('trust proxy', true); // fine behind a reverse proxy later

// Optional basic auth (set APP_USER + APP_PASSWORD).
if (APP_USER && APP_PASSWORD) {
  const expected = Buffer.from(`${APP_USER}:${APP_PASSWORD}`);
  app.use((req, res, next) => {
    const [scheme, token] = (req.headers.authorization || '').split(' ');
    const got = Buffer.from(scheme === 'Basic' && token ? Buffer.from(token, 'base64').toString() : '');
    if (got.length === expected.length && crypto.timingSafeEqual(got, expected)) return next();
    res.set('WWW-Authenticate', 'Basic realm="Bins"').status(401).send('Authentication required');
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
const back = (res, bin) => res.redirect(303, `/b/${bin.code}`);

// Resolve :code to a bin for every /b/:code/* route.
app.param('code', (req, res, next, code) => {
  req.bin = db.getBin(code);
  if (!req.bin) return res.status(404).send(views.messagePage('Bin not found',
    'This label doesn’t match any bin. It may have been deleted.'));
  next();
});

app.get('/', (req, res) => {
  const q = clean(req.query.q, 100);
  res.send(views.homePage(q ? { q, results: db.searchBins(q) } : { bins: db.listBins() }));
});

app.post('/bins', (req, res) => {
  const name = clean(req.body.name, 100);
  if (!name) return res.redirect(303, '/');
  const code = db.createBin({ name, location: clean(req.body.location, 100) });
  res.redirect(303, `/b/${code}`);
});

app.get('/b/:code', async (req, res) => {
  const { bin } = req;
  res.send(views.binPage({
    bin, items: db.listItems(bin.id), photos: db.listPhotos(bin.id),
    qrSvg: await qrSvg(bin), url: binUrl(bin),
  }));
});

app.post('/b/:code', (req, res) => {
  const name = clean(req.body.name, 100) || req.bin.name;
  db.updateBin(req.bin.id, { name, location: clean(req.body.location, 100), notes: clean(req.body.notes, 2000) });
  back(res, req.bin);
});

app.post('/b/:code/delete', (req, res) => {
  db.deleteBin(req.bin.id);
  res.redirect(303, '/');
});

app.post('/b/:code/items', (req, res) => {
  const name = clean(req.body.name, 200);
  const qty = Math.max(1, Math.min(9999, parseInt(req.body.qty, 10) || 1));
  if (name) db.addItem(req.bin.id, name, qty);
  back(res, req.bin);
});

app.post('/b/:code/items/:id/qty', (req, res) => {
  db.changeQty(req.bin.id, Number(req.params.id), req.body.delta === '-1' ? -1 : 1);
  back(res, req.bin);
});

app.post('/b/:code/items/:id/delete', (req, res) => {
  db.deleteItem(req.bin.id, Number(req.params.id));
  back(res, req.bin);
});

app.post('/b/:code/photos', upload.array('photos'), (req, res) => {
  for (const f of req.files ?? []) db.addPhoto(req.bin.id, f.filename);
  back(res, req.bin);
});

app.post('/b/:code/photos/:id/delete', (req, res) => {
  db.deletePhoto(req.bin.id, Number(req.params.id));
  back(res, req.bin);
});

app.get('/b/:code/qr.svg', async (req, res) => {
  res.type('image/svg+xml').send(await qrSvg(req.bin));
});

// ---- JSON API for the Android app (see db.js "Sync API") ----
const api = express.Router();
api.use(express.json({ limit: '1mb' }));

api.get('/snapshot', (_req, res) => {
  res.json({ baseUrl: BASE_URL, serverTime: new Date().toISOString(), bins: db.snapshot() });
});

// Body: {ops: [{id, type, ...}]}. Applied in order; each result reports
// applied / duplicate (already applied earlier) / rejected (dropped for good).
api.post('/ops', (req, res) => {
  const ops = Array.isArray(req.body?.ops) ? req.body.ops.slice(0, 500) : [];
  res.json({ results: ops.map((op) => db.applyOp(op)) });
});

// Multipart: fields opId, code, uid + file "photo".
api.post('/photos', upload.single('photo'), (req, res) => {
  const { opId, code, uid } = req.body ?? {};
  if (!req.file) return res.status(400).json({ id: opId, status: 'rejected', error: 'no image file' });
  const result = db.applyPhotoUpload({ opId, code, uid, filename: req.file.filename });
  if (result.status !== 'applied') fs.rm(req.file.path, { force: true }, () => {});
  res.json(result);
});

app.use('/api', api);

app.get('/labels', async (req, res) => {
  const codes = [].concat(req.query.bin ?? []);
  const bins = codes.length ? db.getBinsByCodes(codes) : db.listBins();
  const size = Object.hasOwn(views.LABEL_SIZES, req.query.size) ? req.query.size : views.DEFAULT_LABEL_SIZE;
  const labels = await Promise.all(bins.map(async (bin) => ({ bin, qrSvg: await qrSvg(bin) })));
  res.send(views.labelsPage({ labels, size }));
});

app.use((err, req, res, _next) => {
  console.error(err);
  if (req.path.startsWith('/api/')) return res.status(err.status || 500).json({ status: 'error', error: err.message });
  const msg = err instanceof multer.MulterError ? `Upload failed: ${err.message}` : 'Something went wrong.';
  res.status(err instanceof multer.MulterError ? 400 : 500).send(views.messagePage('Error', msg));
});

app.listen(PORT, HOST, () => {
  console.log(`Bins running on http://${HOST}:${PORT}`);
  console.log(`QR codes point to ${BASE_URL}  (set BASE_URL to change)`);
  console.log(`Data stored in ${DATA_DIR}`);
});
