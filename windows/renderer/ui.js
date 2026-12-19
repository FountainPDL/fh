'use strict';
/* Small helpers shared by every page: element building, theme, toasts, dialogs, the PIN pad, the poster viewer. */

const $ = (s, r) => (r || document).querySelector(s);
const $$ = (s, r) => Array.from((r || document).querySelectorAll(s));
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
function h(html) { const t = document.createElement('template'); t.innerHTML = html.trim(); return t.content.firstChild; }
const fmtTime = (s) => { s = Math.max(0, Math.floor(s || 0)); const hh = Math.floor(s / 3600), mm = Math.floor((s % 3600) / 60), ss = s % 60; return (hh ? hh + ':' + String(mm).padStart(2, '0') : mm) + ':' + String(ss).padStart(2, '0'); };
const fmtDur = (ms) => { const m = Math.round(ms / 60000); return m >= 60 ? Math.floor(m / 60) + ' h ' + (m % 60) + ' min' : m + ' min'; };
const fmtSize = (b) => b >= 1073741824 ? (b / 1073741824).toFixed(1) + ' GB' : b >= 1048576 ? Math.round(b / 1048576) + ' MB' : Math.round(b / 1024) + ' KB';

function toast(msg, ms) {
  const t = h('<div class="toast">' + esc(msg) + '</div>');
  $('#toasts').appendChild(t);
  setTimeout(() => t.remove(), ms || 3500);
}

// ---- theme
const FONTS = {
  system: '"Segoe UI", system-ui, sans-serif',
  rounded: '"Trebuchet MS", "Segoe UI", sans-serif',
  serif: 'Georgia, "Times New Roman", serif',
  mono: 'Consolas, "Courier New", monospace'
};
const PALETTES = [
  ['Violet', 265, 70], ['Crimson', 350, 78], ['Sunset', 22, 88], ['Gold', 45, 90], ['Lime', 90, 70], ['Emerald', 150, 65],
  ['Teal', 180, 70], ['Sky', 205, 85], ['Ocean', 225, 80], ['Indigo', 245, 75], ['Orchid', 295, 65], ['Rose', 330, 80]
];

function applyTheme() {
  const t = S.settings.theme;
  const root = document.documentElement.style;
  let mode = t.mode;
  if (mode === 'auto') mode = window.matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark';
  document.body.classList.toggle('light', mode === 'light');
  document.body.classList.toggle('amoled', mode === 'amoled');
  document.body.classList.toggle('no-anim', !t.animTitle);
  const light = mode === 'light';
  root.setProperty('--accent', 'hsl(' + t.hue + ' ' + t.sat + '% ' + (light ? 45 : 62) + '%)');
  root.setProperty('--accent-soft', 'hsl(' + t.hue + ' ' + t.sat + '% ' + (light ? 45 : 62) + '% / .18)');
  // pick black or white writing on the accent so it can always be read
  const l = (light ? 45 : 62) / 100, s = t.sat / 100;
  const c = (1 - Math.abs(2 * l - 1)) * s, hp = (t.hue % 360) / 60, x = c * (1 - Math.abs(hp % 2 - 1)), m = l - c / 2;
  const rgb = [[c, x, 0], [x, c, 0], [0, c, x], [0, x, c], [x, 0, c], [c, 0, x]][Math.min(5, Math.floor(hp))].map((v) => v + m);
  const lin = rgb.map((v) => (v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4)));
  const lum = 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2];
  root.setProperty('--on-accent', lum > 0.36 ? '#111' : '#fff');
  // background tint (not on pure black)
  const tint = mode === 'amoled' ? 0 : t.bgTint;
  if (tint > 0) {
    const base = light ? 96 : 7, up = light ? -9 : 12;
    root.setProperty('--bg', 'hsl(' + t.bgHue + ' ' + (tint * 0.5) + '% ' + base + '%)');
    root.setProperty('--surface', 'hsl(' + t.bgHue + ' ' + (tint * 0.45) + '% ' + (light ? 99 : base + 5) + '%)');
    root.setProperty('--surface2', 'hsl(' + t.bgHue + ' ' + (tint * 0.4) + '% ' + (light ? 92 : base + 10) + '%)');
    root.setProperty('--line', 'hsl(' + t.bgHue + ' ' + (tint * 0.35) + '% ' + (light ? 85 : base + 16) + '%)');
    void up;
  } else {
    for (const v of ['--bg', '--surface', '--surface2', '--line']) root.removeProperty(v);
  }
  root.setProperty('--radius', t.radius + 'px');
  root.setProperty('--font', FONTS[t.font] || FONTS.system);
  document.documentElement.style.zoom = String((t.scale || 100) / 100);
  applySubtitleStyle();
}

function applySubtitleStyle() {
  const s = S.settings.sub;
  const root = document.documentElement.style;
  root.setProperty('--cue-size', (s.size || 100) + '%');
  root.setProperty('--cue-color', s.color || '#fff');
  root.setProperty('--cue-edge', s.edge === 'shadow' ? '2px 2px 3px #000' : s.edge === 'outline' ? '-1px -1px 0 #000, 1px -1px 0 #000, -1px 1px 0 #000, 1px 1px 0 #000' : 'none');
  document.body.classList.toggle('norate', S.settings.general && S.settings.general.showRating === false);
  root.setProperty('--cols', (S.settings.general && S.settings.general.gridCols) || 0);
  root.setProperty('--cw', [160, 120, 160, 200][(S.settings.general && S.settings.general.posterSize) || 0] + 'px');
  root.setProperty('--cue-bg', s.bg === 'none' ? 'transparent' : s.bg === 'solid' ? '#000' : 'rgba(0,0,0,.6)');
}

// ---- dialogs
function closeModal() { const m = $('#modal'); m.hidden = true; m.innerHTML = ''; }
function modal(html, opts) {
  const m = $('#modal');
  m.innerHTML = '';
  const d = h('<div class="dialog">' + html + '</div>');
  m.appendChild(d);
  m.hidden = false;
  m.onclick = (e) => { if (e.target === m && !(opts && opts.sticky)) closeModal(); };
  return d;
}
function ask(title, body, yes, no) {
  return new Promise((res) => {
    const d = modal('<h3>' + esc(title) + '</h3><p class="sub">' + esc(body) + '</p><div class="acts"><button class="btn" data-n>' + esc(no || 'Cancel') + '</button><button class="btn primary" data-y>' + esc(yes || 'OK') + '</button></div>');
    $('[data-n]', d).onclick = () => { closeModal(); res(false); };
    $('[data-y]', d).onclick = () => { closeModal(); res(true); };
  });
}
function choose(title, options, note) {
  return new Promise((res) => {
    const d = modal('<h3>' + esc(title) + '</h3>' + (note ? '<p class="small">' + esc(note) + '</p>' : '') + options.map((o, i) => '<button class="opt" data-i="' + i + '">' + esc(o) + '</button>').join('') + '<div class="acts"><button class="btn" data-c>Cancel</button></div>');
    $$('[data-i]', d).forEach((b) => { b.onclick = () => { closeModal(); res(+b.dataset.i); }; });
    $('[data-c]', d).onclick = () => { closeModal(); res(-1); };
  });
}
function prompt2(title, label, value, type) {
  return new Promise((res) => {
    const d = modal('<h3>' + esc(title) + '</h3><label class="small">' + esc(label) + '</label><br><input class="field" style="width:100%;margin:8px 0 16px" type="' + (type || 'text') + '" value="' + esc(value || '') + '"><div class="acts"><button class="btn" data-n>Cancel</button><button class="btn primary" data-y>Save</button></div>');
    const inp = $('input', d); inp.focus(); inp.select();
    const ok = () => { closeModal(); res(inp.value); };
    inp.onkeydown = (e) => { if (e.key === 'Enter') ok(); };
    $('[data-n]', d).onclick = () => { closeModal(); res(null); };
    $('[data-y]', d).onclick = ok;
  });
}

// ---- PIN pad (the PIN is stored only as a hash)
async function sha(s) {
  const b = await crypto.subtle.digest('SHA-256', new TextEncoder().encode('fh:' + s));
  return Array.from(new Uint8Array(b)).map((x) => x.toString(16).padStart(2, '0')).join('');
}
function pinPad(title, sub) {
  return new Promise((res) => {
    let v = '';
    const d = modal('<h3 style="text-align:center">' + esc(title) + '</h3><p class="small" style="text-align:center">' + esc(sub || '') + '</p><div class="pindots"><i></i><i></i><i></i><i></i></div><div class="pin">' +
      [1, 2, 3, 4, 5, 6, 7, 8, 9, '⌫', 0, '✕'].map((k) => '<button data-k="' + k + '">' + k + '</button>').join('') + '</div>', { sticky: true });
    const dots = () => $$('.pindots i', d).forEach((e, i) => e.classList.toggle('on', i < v.length));
    const key = (k) => {
      if (k === '✕') { cleanup(); closeModal(); return res(null); }
      if (k === '⌫') v = v.slice(0, -1);
      else if (/^\d$/.test(k) && v.length < 4) v += k;
      dots();
      if (v.length === 4) { cleanup(); closeModal(); res(v); }
    };
    const onKey = (e) => { if (/^\d$/.test(e.key) || e.key === 'Backspace') { key(e.key === 'Backspace' ? '⌫' : e.key); e.preventDefault(); } else if (e.key === 'Escape') key('✕'); };
    const cleanup = () => document.removeEventListener('keydown', onKey, true);
    document.addEventListener('keydown', onKey, true);
    $$('[data-k]', d).forEach((b) => { b.onclick = () => key(b.dataset.k); });
  });
}

// ---- full-size poster, zoom and save
function posterViewer(it) {
  const url = it.posterFull || it.poster;
  if (!url) return;
  const m = $('#modal');
  m.innerHTML = '';
  m.hidden = false;
  const v = h('<div class="viewer"><div class="vt"><button class="btn small" data-save>Save poster</button><button class="btn small" data-close>Close</button></div><img alt=""></div>');
  m.appendChild(v);
  const im = $('img', v);
  im.src = url;
  let scale = 1, x = 0, y = 0, drag = null;
  const apply = () => { im.style.transform = 'translate(calc(-50% + ' + x + 'px), calc(-50% + ' + y + 'px)) scale(' + scale + ')'; };
  v.addEventListener('wheel', (e) => { e.preventDefault(); scale = Math.max(1, Math.min(6, scale * (e.deltaY < 0 ? 1.15 : 1 / 1.15))); if (scale === 1) { x = 0; y = 0; } apply(); }, { passive: false });
  im.addEventListener('dblclick', () => { scale = scale > 1 ? 1 : 2.5; x = 0; y = 0; apply(); });
  im.addEventListener('mousedown', (e) => { drag = { x: e.clientX - x, y: e.clientY - y }; e.preventDefault(); });
  window.addEventListener('mousemove', mv); window.addEventListener('mouseup', up);
  function mv(e) { if (drag && scale > 1) { x = e.clientX - drag.x; y = e.clientY - drag.y; apply(); } }
  function up() { drag = null; }
  const close = () => { window.removeEventListener('mousemove', mv); window.removeEventListener('mouseup', up); closeModal(); };
  $('[data-close]', v).onclick = close;
  v.addEventListener('click', (e) => { if (e.target === v) close(); });
  $('[data-save]', v).onclick = async () => {
    const r = await window.fh.savePoster(url, it.title);
    if (r.ok) toast('Saved: ' + r.file); else if (!r.cancelled) toast('Could not save the poster');
  };
}


/** Release notes as small HTML: "## heading" lines, "- item" lines, links reduced to their text. */
function notesHtml(text) {
  const lines = String(text || '').replace(/\[([^\]]*)\]\([^)]*\)/g, '$1').replace(/\*\*/g, '').replace(/`/g, '').split(/\r?\n/);
  let out = '', open = false;
  for (const raw of lines) {
    const t = raw.trim();
    if (!t) continue;
    if (/^#/.test(t) || /^what's new/i.test(t)) { if (open) { out += '</ul>'; open = false; } out += '<h4 style="margin:14px 0 6px">' + esc(t.replace(/^#+\s*/, '')) + '</h4>'; }
    else if (/^[-*] /.test(t)) { if (!open) { out += '<ul style="margin:0 0 6px;padding-left:20px">'; open = true; } out += '<li>' + esc(t.slice(2)) + '</li>'; }
    else { if (open) { out += '</ul>'; open = false; } out += '<p class="small">' + esc(t) + '</p>'; }
  }
  return out + (open ? '</ul>' : '');
}

/**
 * The update screen: version and release notes, then one button that goes Download -> a progress bar -> Install.
 * "Install" closes the app, installs the update and opens the new version.
 */
function showUpdate(r, current) {
  const d = modal('<h2 style="margin:0 0 4px">New version available!</h2><div class="sub" style="margin-bottom:12px">v' + esc(String(r.tag).replace(/^v/i, '')) + (current ? ' · you have ' + esc(current) : '') + '</div>'
    + '<div style="max-height:46vh;overflow:auto;margin:0 0 16px;padding-right:6px">' + (notesHtml(r.notes) || '<p class="small">A new version is ready.</p>') + '</div>'
    + '<div id="upBtn" class="btn primary" style="position:relative;overflow:hidden;justify-content:center;width:100%;box-sizing:border-box;cursor:pointer"><i id="upFill" style="position:absolute;left:0;top:0;bottom:0;width:0;background:var(--accent)"></i><span id="upLbl" style="position:relative">Download</span></div>'
    + '<div class="acts" style="margin-top:10px"><button class="btn" id="upLater" style="width:100%;justify-content:center">Not now</button></div>'
    + '<div class="small" style="text-align:center;margin-top:8px"><a href="#" id="upSkip">Skip this version</a> · <a href="#" id="upPage">Open on GitHub</a></div>', { sticky: true });
  const btn = $('#upBtn', d), fill = $('#upFill', d), lbl = $('#upLbl', d), later = $('#upLater', d);
  let state = 'idle', downloading = false;
  window.fh.onUpdateProgress((p) => {
    if (!downloading) return;
    const pct = p.total ? Math.round(p.got * 100 / p.total) : 0;
    fill.style.width = pct + '%';
    lbl.textContent = p.total ? 'Downloading… ' + pct + '%' : 'Downloading… ' + (p.got / 1048576).toFixed(1) + ' MB';
  });
  btn.onclick = async () => {
    if (state === 'ready') {
      lbl.textContent = 'Installing…';
      const res = await window.fh.runUpdate();
      if (!(res && res.ok)) { toast((res && res.error) || 'Could not start the installer'); state = 'idle'; lbl.textContent = 'Download'; }
      return;
    }
    if (downloading) return;
    downloading = true; fill.style.width = '0%'; btn.style.background = '#ffffff22'; lbl.textContent = 'Downloading… 0%'; later.textContent = 'Close';
    const res = await window.fh.downloadUpdate(r.url);
    downloading = false;
    if (res && res.ok) { state = 'ready'; fill.style.width = '100%'; btn.style.background = ''; lbl.textContent = 'Install'; return; }
    btn.style.background = ''; fill.style.width = '100%'; lbl.textContent = 'Download';
    if (res && res.portable) { closeModal(); toast('This is the portable version, so the new one opens in your browser'); window.fh.openExternal(r.page || r.url); return; }
    lbl.textContent = 'Try again';
    toast('Could not download the update: ' + String((res && res.error) || 'unknown problem'));
  };
  later.onclick = () => closeModal();
  $('#upSkip', d).onclick = (e) => { e.preventDefault(); S.settings.notify.skipTag = r.tag; save(); closeModal(); };
  $('#upPage', d).onclick = (e) => { e.preventDefault(); window.fh.openExternal(r.page || r.url); };
  fill.style.width = '100%';
}
