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

const binLabel = (b) => html`<span class="num">#${b.id}</span> ${b.name}`;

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
</header>
<main>${body}</main>
</body>
</html>`.s;
}

export function homePage({ bins, q, results }) {
  const list = results
    ? html`<h2>${results.length} bin${results.length === 1 ? '' : 's'} matching “${q}”</h2>
      <ul class="bins">${results.map((b) => html`
        <li><a href="/b/${b.code}">${binLabel(b)}</a>
          ${b.location ? html`<span class="loc">${b.location}</span>` : ''}
          ${b.matches.length ? html`<div class="preview">${b.matches.map((i) => html`<mark>${i.name}</mark>${i.qty > 1 ? html` ×${i.qty}` : ''} `)}</div>` : ''}
        </li>`)}</ul>
      <p><a href="/">← All bins</a></p>`
    : html`
      <form action="/labels" method="get" id="pick">
        <div class="row between"><h2>All bins (${bins.length})</h2>
          ${bins.length ? html`<button type="submit">Print labels for selected</button>` : ''}</div>
        ${bins.length ? html`<label class="selall"><input type="checkbox" onclick="for (const c of document.querySelectorAll('#pick input[name=bin]')) c.checked = this.checked"> Select all</label>` : ''}
        <ul class="bins">${bins.map((b) => html`
          <li><label class="pick"><input type="checkbox" name="bin" value="${b.code}"></label>
            <div><a href="/b/${b.code}">${binLabel(b)}</a>
              ${b.location ? html`<span class="loc">${b.location}</span>` : ''}
              <div class="preview">${b.item_count ? html`${b.preview}${b.item_count > 6 ? '…' : ''}` : html`<em>empty</em>`}</div>
            </div>
          </li>`)}</ul>
        ${bins.length ? '' : html`<p class="muted">No bins yet. Create your first one above.</p>`}
      </form>`;

  return layout('Bins', html`
    <section class="card">
      <h2>New bin</h2>
      <form action="/bins" method="post" class="grid2">
        <input name="name" placeholder="Name (e.g. Holiday lights)" required>
        <input name="location" placeholder="Location (e.g. Garage shelf 2)">
        <button type="submit">Create bin</button>
      </form>
    </section>
    ${q && !results ? '' : list}`);
}

export function binPage({ bin, items, photos, qrSvg, url }) {
  return layout(`#${bin.id} ${bin.name}`, html`
    <section class="binhead">
      <div>
        <h1>${binLabel(bin)}</h1>
        ${bin.location ? html`<p class="loc big">📍 ${bin.location}</p>` : ''}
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
            <button name="delta" value="-1" aria-label="Decrease">−</button><span>${i.qty}</span><button name="delta" value="1" aria-label="Increase">+</button>
          </form>
          <form action="/b/${bin.code}/items/${i.id}/delete" method="post"><button class="x" aria-label="Remove ${i.name}">✕</button></form>
        </li>`)}</ul>
      ${items.length ? '' : html`<p class="muted">Nothing listed yet.</p>`}
    </section>

    <section class="card">
      <h2>Photos (${photos.length})</h2>
      <div class="photos">${photos.map((p) => html`
        <figure><a href="/photos/${p.filename}" target="_blank"><img src="/photos/${p.filename}" alt="" loading="lazy"></a>
          <form action="/b/${bin.code}/photos/${p.id}/delete" method="post" onsubmit="return confirm('Delete this photo?')"><button class="x" aria-label="Delete photo">✕</button></form>
        </figure>`)}</div>
      <form action="/b/${bin.code}/photos" method="post" enctype="multipart/form-data" class="row">
        <input type="file" name="photos" accept="image/*" multiple required>
        <button type="submit">Upload</button>
      </form>
    </section>

    <details class="card">
      <summary>Edit bin details</summary>
      <form action="/b/${bin.code}" method="post" class="stack">
        <label>Name <input name="name" value="${bin.name}" required></label>
        <label>Location <input name="location" value="${bin.location}"></label>
        <label>Notes <textarea name="notes" rows="3">${bin.notes}</textarea></label>
        <button type="submit">Save</button>
      </form>
      <p class="muted small">Label link: <code>${url}</code></p>
      <form action="/b/${bin.code}/delete" method="post" onsubmit="return confirm('Delete this bin, its items and photos? Its printed label will stop working.')">
        <button class="danger">Delete bin</button>
      </form>
    </details>`);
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

export function labelsPage({ labels, size }) {
  const sizes = LABEL_SIZES;
  const perPage = size === '4x6';
  return layout('Print labels', html`
    ${perPage ? raw('<style>@page { size: 4in 6in; margin: 0; }</style>') : ''}
    <div class="no-print toolbar">
      <form method="get" class="row">
        ${labels.map((l) => html`<input type="hidden" name="bin" value="${l.bin.code}">`)}
        <label>Size <select name="size" onchange="this.form.submit()">
          ${Object.entries(sizes).map(([k, v]) => html`<option value="${k}" ${k === size ? 'selected' : ''}>${v}</option>`)}
        </select></label>
        <button type="button" onclick="print()">Print</button>
        <a href="/">Back</a>
      </form>
      <p class="muted small">${labels.length} label${labels.length === 1 ? '' : 's'}.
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

export function messagePage(title, message) {
  return layout(title, html`<section class="card"><h1>${title}</h1><p>${message}</p><p><a href="/">Go to all bins</a></p></section>`);
}
