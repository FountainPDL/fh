'use strict';
/* Everything the app remembers. Saved to one JSON file by the main process. */

const DEFAULTS = {
  theme: { mode: 'dark', hue: 265, sat: 70, bgTint: 0, bgHue: 265, radius: 14, font: 'system', scale: 100, animTitle: true },
  general: { startTab: 'home', gridCols: 0, showRating: true, showContinue: true, showTop10: true, showMyList: true },
  play: { skipIntro: 85, skipOutro: 85, showSkip: true, autoSkipIntro: false, autoNext: true, resume: true, speed: 1, hideAfter: 4, seek: 10, resize: 'fit', keepAwake: true, autoplay: true, hold: 2, external: 'builtin' },
  stream: { animeLang: 'sub', animeSite: 'AnimePahe', quality: 'best', server: '', timeoutSec: 15, last: '', bad: {}, wrong: {} },
  dl: { dir: '', quality: 'best', parallel: 2, subs: true, notifyNew: true, autoNew: false },
  sub: { wyzieKey: '', lang: 'en', auto: true, size: 100, color: '#ffffff', bg: 'semi', edge: 'outline', bottom: 8 },
  adult: { enabled: false, mode: false },
  notify: { updates: true }
};

let S = null;
let saveTimer = null;

function merge(base, over) {
  const out = Array.isArray(base) ? base.slice() : Object.assign({}, base);
  for (const k of Object.keys(over || {})) {
    if (over[k] && typeof over[k] === 'object' && !Array.isArray(over[k]) && base && typeof base[k] === 'object' && !Array.isArray(base[k])) out[k] = merge(base[k], over[k]);
    else if (base && base[k] && typeof base[k] === 'object' && !Array.isArray(base[k]) && !(over[k] && typeof over[k] === 'object')) continue; // keep defaults if a saved value has the wrong shape
    else out[k] = over[k];
  }
  return out;
}

function loadState() {
  let raw = null;
  try { raw = window.fh.loadStore(); } catch (e) { raw = null; }
  const base = {
    settings: DEFAULTS, list: {}, hist: [], prog: {}, priv: [], pin: '', stats: { total: 0, days: {} }, notes: {}, status: {}, eps: {}, saved: {}
  };
  S = merge(base, raw || {});
  S.settings = merge(DEFAULTS, (raw && raw.settings) || {});
}

function save() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => { try { window.fh.saveStore(S); } catch (e) { /* ignore */ } }, 300);
}
window.addEventListener('beforeunload', () => { try { window.fh.saveStore(S); } catch (e) { /* ignore */ } });

const keyOf = (it) => it.type + ':' + it.id;
const isPriv = (it) => S.priv.includes(typeof it === 'string' ? it : keyOf(it));
let privUnlockedUntil = 0;
const privOpen = () => Date.now() < privUnlockedUntil;
const visible = (items) => items.filter((i) => !isPriv(i));

// ---- my list
function inList(it) { return !!S.list[keyOf(it)]; }
function isFav(it) { return !!(S.list[keyOf(it)] && S.list[keyOf(it)].fav); }
function slim(it) { return { type: it.type, id: it.id, title: it.title, poster: it.poster, posterFull: it.posterFull || '', backdrop: it.backdrop || '', rating: it.rating || 0, year: it.year || '', idMal: it.idMal || 0, ...(it.pinSource ? { pinSource: it.pinSource, pinUrl: it.pinUrl || null, overview: it.overview || '', format: it.format || '', episodes: it.episodes || 0, status: it.status || '', alts: it.alts || [] } : {}) }; }
function toggleList(it) {
  const k = keyOf(it);
  if (S.list[k]) delete S.list[k]; else S.list[k] = Object.assign(slim(it), { fav: false, t: Date.now() });
  save();
}
function toggleFav(it) {
  const k = keyOf(it);
  if (!S.list[k]) S.list[k] = Object.assign(slim(it), { fav: true, t: Date.now() });
  else S.list[k].fav = !S.list[k].fav;
  save();
}

// ---- progress and history
const epKey = (it, s, e) => keyOf(it) + ':' + (s || 1) + ':' + (e || 1);
function getProg(it, s, e) { return S.prog[epKey(it, s, e)] || null; }
function setProg(it, s, e, pos, dur) {
  const k = epKey(it, s, e);
  const p = S.prog[k] || {};
  p.pos = pos; p.dur = dur; p.t = Date.now();
  if (dur > 0 && pos / dur > 0.9) p.watched = true;
  S.prog[k] = p;
  save();
}
function setWatched(it, s, e, v) {
  const k = epKey(it, s, e);
  const p = S.prog[k] || { pos: 0, dur: 0 };
  p.watched = v; p.t = Date.now();
  if (!v) { p.pos = 0; }
  S.prog[k] = p;
  save();
}
function watchedCount(it) {
  const pre = keyOf(it) + ':';
  let n = 0;
  for (const k in S.prog) if (k.startsWith(pre) && S.prog[k].watched) n++;
  return n;
}
/** One entry per title: the series and the last episode played (never one per episode). */
function recordHistory(it, s, e) {
  if (isPriv(it)) return;
  const k = keyOf(it);
  const i = S.hist.findIndex((h) => keyOf(h) === k);
  let plays = 1;
  if (i >= 0) {
    const o = S.hist[i];
    plays = (o.plays || 1) + ((o.season === s && o.episode === e) ? 0 : 1);
    S.hist.splice(i, 1);
  }
  S.hist.unshift(Object.assign(slim(it), { season: s || 1, episode: e || 1, plays, t: Date.now() }));
  if (S.hist.length > 300) S.hist.length = 300;
  save();
}

// ---- stats
const dayKey = (t) => { const d = new Date(t || Date.now()); return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0'); };
function addWatchTime(ms) {
  if (ms <= 0 || ms > 60000) return;
  S.stats.total += ms;
  const k = dayKey();
  S.stats.days[k] = (S.stats.days[k] || 0) + ms;
}

// ---- watch status (planning / watching / watched / dropped)
const STATUSES = [['planning', 'Planning to Watch'], ['watching', 'Watching'], ['watched', 'Watched'], ['dropped', 'Dropped']];
const getStatus = (it) => (S.status && S.status[keyOf(it)]) || '';
function setStatus(it, v) { S.status = S.status || {}; if (v) S.status[keyOf(it)] = v; else delete S.status[keyOf(it)]; save(); }

// anything the page fails on goes to the error log (More > Error log)
window.addEventListener('error', (e) => { try { window.fh.errlog.add('page', (e.error && e.error.stack) || (e.message + ' at ' + e.filename + ':' + e.lineno)); } catch (x) { /* ignore */ } });
window.addEventListener('unhandledrejection', (e) => { try { const r = e.reason; window.fh.errlog.add('page (promise)', (r && r.stack) || String(r)); } catch (x) { /* ignore */ } });
