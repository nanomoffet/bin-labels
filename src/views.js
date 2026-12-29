// Server-rendered HTML. `html` escapes every interpolated value unless it was
// produced by `html` itself (or wrapped in raw()), so user text is always safe.

class Safe { constructor(s) { this.s = s; } toString() { return this.s; } }
export const raw = (s) => new Safe(s);

const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) =>
  ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

const render = (v) => v instanceof Safe ? v.s : Array.isArray(v) ? v.map(render).join('') : esc(v);

export function html(strings, ...vals) {
  return new Safe(strings.reduce((out, s, i) => out + s + (i < vals.length ? render(vals[i]) : ''), ''));
}

const plural = (n, word) => `${n} ${word}${n === 1 ? '' : 's'}`;
const binLabel = (b) => html`<span class="num">#${b.id}</span> ${b.name}`;
const tagsOf = (b) => (b.tags ? b.tags.split(',') : []);
const tagChips = (tags) => tags.length ? html`<span class="tags">${tags.map((t) => html`<a class="tag" href="/?tag=${encodeURIComponent(t)}">${t}</a>`)}</span>` : '';
const locationList = (locations) => html`<datalist id="locations">${locations.map((l) => html`<option value="${l.name}">`)}</datalist>`;
const qtyText = (qty) => (qty > 1 ? html` <span class="muted">×${qty}</span>` : '');

/** UTC SQLite time, shown in the reader's own time zone by the script in layout(). */
const when = (at) => html`<time datetime="${at.replace(' ', 'T')}Z">${at.slice(0, 16)} UTC</time>`;

export function layout(title, body, { bodyClass = '' } = {}) {
  return html`<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${title}</title>
<link rel="stylesheet" href="/style.css">
</head>
<body class="${bodyClass}">
<header class="top no-print"><a href="/" class="brand">Bins</a>
  <form action="/" method="get" class="topsearch"><input type="search" name="q" placeholder="Find an item…" aria-label="Search"></form>
  <a href="/system" class="sys" title="Labels, backups and logins" aria-label="System settings">⚙︎</a>
</header>
<main>${body}</main>
<script>
  for (const t of document.querySelectorAll('time[datetime]')) {
    const d = new Date(t.dateTime);
    if (!isNaN(d)) t.textContent = d.toLocaleString(undefined, { month: 'short', day: 'numeric', year: d.getFullYear() === new Date().getFullYear() ? undefined : 'numeric', hour: 'numeric', minute: '2-digit' });
  }
</script>
</body>
</html>`.s;
}

function binRow(b, { pick = false } = {}) {
  return html`
    <li>${pick ? html`<label class="pick"><input type="checkbox" name="bin" value="${b.code}" aria-label="Select ${b.name}"></label>` : ''}
      <div><a href="/b/${b.code}">${binLabel(b)}</a>
        ${b.location ? html`<span class="loc">${b.location}</span>` : ''} ${tagChips(tagsOf(b))}
        <div class="preview">${b.item_count ? html`${b.preview}${b.item_count > 6 ? '…' : ''}` : html`<em>empty</em>`}</div>
      </div>
    </li>`;
}

export function homePage({ q, results, bins, filter, locations, tags }) {
  let list;
  if (results) {
    const { items, bins: matchBins } = results;
    list = html`
      <h2>Results for “${q}”</h2>
      ${items.length || matchBins.length ? '' : html`<p class="muted">Nothing matches. Try a shorter or different word.</p>`}
      ${items.length ? html`<section class="card"><h3>${plural(items.length, 'item')}</h3>
        <ul class="hits">${items.map((i) => html`
          <li><a href="/b/${i.code}"><mark>${i.name}</mark>${qtyText(i.qty)}</a>
            <span class="where">in <a href="/b/${i.code}"><span class="num">#${i.bin_id}</span> ${i.bin_name}</a>${i.location ? html` · 📍 ${i.location}` : ''}</span></li>`)}
        </ul></section>` : ''}
      ${matchBins.length ? html`<h3>${plural(matchBins.length, 'bin')}</h3><ul class="bins">${matchBins.map((b) => binRow(b))}</ul>` : ''}
      <p><a href="/">← All bins</a></p>`;
  } else {
    const filtered = filter.location !== undefined || filter.tag;
    list = html`
      ${locations.length || tags.length ? html`
        <form method="get" action="/" class="filters row">
          ${locations.length ? html`<label>Location <select name="loc" onchange="this.form.submit()">
            <option value="">All locations</option>
            ${locations.map((l) => html`<option value="${l.name}" ${filter.location === l.name ? 'selected' : ''}>${l.name} (${l.count})</option>`)}
          </select></label>` : ''}
          ${filter.tag ? html`<input type="hidden" name="tag" value="${filter.tag}">` : ''}
          ${tags.length ? html`<span class="tags">${tags.map((t) => html`<a class="tag ${filter.tag === t.name ? 'on' : ''}"
            href="/?${new URLSearchParams({ ...(filter.location !== undefined ? { loc: filter.location } : {}), ...(filter.tag === t.name ? {} : { tag: t.name }) })}">${t.name}</a>`)}</span>` : ''}
          ${filtered ? html`<a href="/" class="small">Clear filters</a>` : ''}
        </form>` : ''}
      <form action="/labels" method="get" id="pick">
        <div class="row between"><h2>${filtered ? 'Matching bins' : 'All bins'} (${bins.length})</h2>
          ${bins.length ? html`<button type="submit">Print labels for selected</button>` : ''}</div>
        ${bins.length ? html`<label class="selall"><input type="checkbox" onclick="for (const c of document.querySelectorAll('#pick input[name=bin]')) c.checked = this.checked"> Select all</label>` : ''}
        <ul class="bins">${bins.map((b) => binRow(b, { pick: true }))}</ul>
        ${bins.length ? '' : html`<p class="muted">${filtered ? 'No bins match these filters.' : 'No bins yet. Create your first one above.'}</p>`}
      </form>`;
  }

  return layout('Bins', html`
    <section class="card">
      <h2>New bin</h2>
      <form action="/bins" method="post" class="grid3">
        <input name="name" placeholder="Name (e.g. Holiday lights)" required>
        <input name="location" placeholder="Location (e.g. Garage shelf 2)" list="locations" autocomplete="off">
        <input name="tags" placeholder="Tags, comma separated">
        <button type="submit">Create bin</button>
      </form>
      ${locationList(locations)}
    </section>
    ${list}`);
}

function historyList(events) {
  return html`<ul class="history">${events.map((e) => html`
    <li><span class="what">${e.summary}</span><span class="who">${e.actor} · ${when(e.at)}</span></li>`)}</ul>`;
}

export function binPage({ bin, items, photos, events, locations, qrSvg, url, aiEnabled }) {
  const tags = tagsOf(bin);
  return layout(`#${bin.id} ${bin.name}`, html`
    <section class="binhead">
      <div>
        <h1>${binLabel(bin)}</h1>
        ${bin.location ? html`<p class="loc big">📍 <a href="/?loc=${encodeURIComponent(bin.location)}">${bin.location}</a></p>` : ''}
        ${tagChips(tags)}
        ${bin.notes ? html`<p class="notes">${bin.notes}</p>` : ''}
      </div>
      <a class="qr" href="/labels?bin=${bin.code}" title="Print this label">${raw(qrSvg)}<span>Print label</span></a>
    </section>

    <section class="card">
      <h2>Contents (${items.length})</h2>
      <form action="/b/${bin.code}/items" method="post" class="additem">
        <input name="name" placeholder="Add an item…" required autocomplete="off">
        <input name="qty" type="number" min="1" value="1" aria-label="Quantity">
        <button type="submit">Add</button>
      </form>
      <ul class="items">${items.map((i) => html`
        <li><span class="iname">${i.name}</span>
          <form action="/b/${bin.code}/items/${i.id}/qty" method="post" class="qty">
            <button name="delta" value="-1" aria-label="Decrease ${i.name}">−</button><span>${i.qty}</span><button name="delta" value="1" aria-label="Increase ${i.name}">+</button>
          </form>
          <a class="move" href="/b/${bin.code}/items/${i.id}/move" aria-label="Move ${i.name} to another bin" title="Move to another bin">Move</a>
          <form action="/b/${bin.code}/items/${i.id}/delete" method="post"><button class="x" aria-label="Remove ${i.name}">✕</button></form>
        </li>`)}</ul>
      ${items.length ? '' : html`<p class="muted">Nothing listed yet.${aiEnabled ? ' Add a photo below and tap “List items” to fill this in from the photo.' : ''}</p>`}
    </section>

    <section class="card">
      <h2>Photos (${photos.length})</h2>
      <div class="photos">${photos.map((p) => html`
        <figure><a href="/photos/${p.filename}" target="_blank"><img src="/photos/${p.filename}" alt="" loading="lazy"></a>
          <form action="/b/${bin.code}/photos/${p.id}/delete" method="post" onsubmit="return confirm('Delete this photo?')" class="del"><button class="x" aria-label="Delete photo">✕</button></form>
          ${aiEnabled ? html`<form action="/b/${bin.code}/photos/${p.id}/suggest" method="post" class="suggest"
              onsubmit="const b = this.querySelector('button'); b.disabled = true; b.textContent = 'Looking…'">
            <button type="submit" title="Suggest items from what's in this photo">✨ List items</button></form>` : ''}
        </figure>`)}</div>
      <form action="/b/${bin.code}/photos" method="post" enctype="multipart/form-data" class="row">
        <input type="file" name="photos" accept="image/*" multiple required>
        <button type="submit">Upload</button>
      </form>
    </section>

    ${events.length ? html`<section class="card">
      <div class="row between"><h2>History</h2>${events.length >= 8 ? html`<a href="/b/${bin.code}/history" class="small">See all</a>` : ''}</div>
      ${historyList(events)}
    </section>` : ''}

    <details class="card">
      <summary>Edit bin details</summary>
      <form action="/b/${bin.code}" method="post" class="stack">
        <label>Name <input name="name" value="${bin.name}" required></label>
        <label>Location <input name="location" value="${bin.location}" list="locations" autocomplete="off"></label>
        <label>Tags <input name="tags" value="${tags.join(', ')}" placeholder="e.g. camping, holiday"></label>
        <label>Notes <textarea name="notes" rows="3">${bin.notes}</textarea></label>
        <button type="submit">Save</button>
      </form>
      ${locationList(locations)}
      <p class="muted small">Label link: <code>${url}</code></p>
      <form action="/b/${bin.code}/delete" method="post" onsubmit="return confirm('Delete this bin, its items and photos? Its printed label will stop working.')">
        <button class="danger">Delete bin</button>
      </form>
    </details>`);
}

export function movePage({ bin, item, bins, q }) {
  return layout(`Move ${item.name}`, html`
    <p><a href="/b/${bin.code}">← ${binLabel(bin)}</a></p>
    <section class="card">
      <h1>Move “${item.name}”${qtyText(item.qty)}</h1>
      <p class="muted">Pick the bin it’s going into.</p>
      <form method="get" class="row"><input type="search" name="q" value="${q}" placeholder="Find a bin…" autofocus><button type="submit">Find</button></form>
      <ul class="bins pickbins">${bins.map((b) => html`
        <li><form method="post" action="/b/${bin.code}/items/${item.id}/move">
          <input type="hidden" name="to" value="${b.code}">
          <button type="submit" class="plain">${binLabel(b)}${b.location ? html`<span class="loc">${b.location}</span>` : ''}</button>
        </form></li>`)}</ul>
      ${bins.length ? '' : html`<p class="muted">${q ? 'No bins match.' : 'There are no other bins yet.'}</p>`}
    </section>`);
}

export function suggestPage({ bin, photo, suggestions }) {
  return layout(`Items in photo – ${bin.name}`, html`
    <p><a href="/b/${bin.code}">← ${binLabel(bin)}</a></p>
    <section class="card">
      <h1>Items in this photo</h1>
      <div class="suggestwrap">
        <img src="/photos/${photo.filename}" alt="" class="thumb">
        ${suggestions.length ? html`
        <form method="post" action="/b/${bin.code}/items/bulk" class="suggestions">
          <p class="muted small">Untick anything that’s wrong, fix names or counts, then add.</p>
          <table>${suggestions.map((s, i) => html`
            <tr><td><input type="checkbox" name="pick" value="${i}" checked aria-label="Add ${s.name}"></td>
              <td><input name="name" value="${s.name}" aria-label="Name"></td>
              <td><input name="qty" type="number" min="1" value="${s.qty}" aria-label="Quantity" class="qtyin"></td></tr>`)}
          </table>
          <button type="submit">Add selected items</button>
        </form>`
        : html`<p>No new items found in this photo${' '}— everything visible may already be listed. You can still add items by hand.</p>`}
      </div>
      <p class="muted small">Suggested by AI from the photo. It can miss or misname things, so check before adding.</p>
    </section>`);
}

export function historyPage({ bin, events }) {
  return layout(`History – ${bin.name}`, html`
    <p><a href="/b/${bin.code}">← ${binLabel(bin)}</a></p>
    <section class="card"><h1>History</h1>
      ${events.length ? historyList(events) : html`<p class="muted">No changes recorded yet.</p>`}
    </section>`);
}

export function systemPage(s) {
  const last = s.backups[0];
  return layout('System', html`
    ${s.notice ? html`<p class="notice">${s.notice}</p>` : ''}
    <section class="card">
      <h2>Label address</h2>
      <p>Every QR code points to <code>${s.baseUrl}</code>.</p>
      ${s.baseUrlWarning ? html`<p class="warn">⚠️ ${s.baseUrlWarning}</p>` : html`<p class="ok">✓ This is a hostname, so it can follow the app to a new machine.</p>`}
      <p class="muted small">Change it with the <code>BASE_URL</code> setting <em>before</em> printing labels you mean to keep. Labels already printed keep the old address.</p>
    </section>
    <section class="card">
      <h2>Backups</h2>
      ${s.backupInterval > 0
        ? html`<p>A backup is taken every ${plural(s.backupInterval, 'hour')}; the newest ${s.backupKeep} are kept in <code>${s.backupDir}</code>.</p>`
        : html`<p class="warn">⚠️ Automatic backups are off (BACKUP_INTERVAL_HOURS=0).</p>`}
      ${last ? html`<p>Last backup: <b>${last.name}</b>, ${when(last.at.toISOString().slice(0, 19).replace('T', ' '))}.</p>` : html`<p class="warn">⚠️ No backups yet.</p>`}
      ${s.backupDir.startsWith(s.dataDir) ? html`<p class="muted small">Backups are on the same disk as the data. Set <code>BACKUP_PATH</code> to another disk or a synced folder (iCloud Drive, Dropbox, a NAS) so they survive the disk failing.</p>` : ''}
      <form method="post" action="/system/backup"><button type="submit">Back up now</button></form>
    </section>
    <section class="card">
      <h2>Logins</h2>
      ${s.logins.length
        ? html`<p>✓ Login required. Accounts: ${s.logins.join(', ')}.</p>`
        : html`<p class="warn">⚠️ No login: anyone who can reach this server can change or delete bins. Fine on a home network you trust; set <code>APP_USERS</code> before putting it on the internet.</p>`}
    </section>
    <section class="card">
      <h2>List items from photos</h2>
      ${s.aiEnabled ? html`<p>✓ On, using ${s.aiModel}.</p>` : html`<p>Off. Set <code>ANTHROPIC_API_KEY</code> on the server to turn it on.</p>`}
    </section>
    <section class="card">
      <h2>Android app links</h2>
      ${s.assetLinks ? html`<p>✓ <code>/.well-known/assetlinks.json</code> is published, so on an https address label links open the app directly.</p>`
        : html`<p class="muted">Not set up. On an https address, set <code>ANDROID_CERT_SHA256</code> so label links open the Android app without any setup on each phone.</p>`}
    </section>`);
}

// Sheet layouts flow many labels onto a letter page with cut lines; the 4x6
// layout prints one label per page for pre-cut 4x6 sticker sheets.
export const LABEL_SIZES = {
  '4x6': '4×6 in sticker (1 per page)',
  small: 'Small (1.5 in) – cut from sheet',
  medium: 'Medium (2 in) – cut from sheet',
  large: 'Large (3 in) – cut from sheet',
};
export const DEFAULT_LABEL_SIZE = '4x6';

export function labelsPage({ labels, size, warning }) {
  const sizes = LABEL_SIZES;
  const perPage = size === '4x6';
  return layout('Print labels', html`
    ${perPage ? raw('<style>@page { size: 4in 6in; margin: 0; }</style>') : ''}
    <div class="no-print toolbar">
      ${warning ? html`<p class="warn">⚠️ ${warning}</p>` : ''}
      <form method="get" class="row">
        ${labels.map((l) => html`<input type="hidden" name="bin" value="${l.bin.code}">`)}
        <label>Size <select name="size" onchange="this.form.submit()">
          ${Object.entries(sizes).map(([k, v]) => html`<option value="${k}" ${k === size ? 'selected' : ''}>${v}</option>`)}
        </select></label>
        <button type="button" onclick="print()">Print</button>
        <a href="/">Back</a>
      </form>
      <p class="muted small">${plural(labels.length, 'label')}.
        ${perPage
          ? html`In the print dialog set paper size to <b>4 × 6 in</b>, margins <b>None</b>, scale <b>100%</b>, and turn off headers and footers.`
          : 'Dashed lines are cut guides.'}</p>
    </div>
    <div class="sheet size-${size}">${labels.map(({ bin, qrSvg }) => html`
      <div class="label">
        ${raw(qrSvg)}
        <div class="ltext"><div class="lnum">#${bin.id}</div><div class="lname${bin.name.length > 40 ? ' xlong' : bin.name.length > 20 ? ' long' : ''}">${bin.name}</div>
          ${bin.location ? html`<div class="lloc">${bin.location}</div>` : ''}<div class="lcode">${bin.code}</div></div>
      </div>`)}</div>`, { bodyClass: 'labels' });
}

export function messagePage(title, message, backHref = '/') {
  return layout(title, html`<section class="card"><h1>${title}</h1><p>${message}</p>
    <p><a href="${backHref}">${backHref === '/' ? 'Go to all bins' : '← Back to the bin'}</a></p></section>`);
}
