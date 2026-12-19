'use strict';
/*
 * Connects an AniList title to the anime websites: finds the same show on a site (fuzzy title match),
 * lists its real episodes, and turns an episode into a direct stream.
 * Port of the Android AnimeLookup class.
 *
 * Ref = { id, episodes, english, romaji, alts: [], pinSource, pinUrl }
 */
const fs = require('fs');
const path = require('path');

const AniPm = require('./sources/anipm');
const Anikoto = require('./sources/anikoto');
const AnimeFlixer = require('./sources/animeflixer');
const AnimePahe = require('./sources/animepahe');
const AnimeParadise = require('./sources/animeparadise');
const UniqueStream = require('./sources/uniquestream');
const HentaiMama = require('./sources/hentaimama');
const HentaiPlay = require('./sources/hentaiplay');
const XAnimePorn = require('./sources/xanimeporn');

const SITE_NAMES = ['Auto', 'AnimePahe', 'AniPM', 'Anikoto', 'AnimeFlixer', 'AnimeParadise', 'AnimeStream'];
const ALL = [AnimePahe, AniPm, Anikoto, AnimeFlixer, AnimeParadise, UniqueStream, HentaiMama, HentaiPlay, XAnimePorn];
const THREE_HOURS = 3 * 3600 * 1000;

let cacheDir = null;
function init(opts) {
  cacheDir = opts && opts.cacheDir;
  if (cacheDir) { try { fs.mkdirSync(cacheDir, { recursive: true }); } catch (e) { /* ignore */ } }
}

const adultSources = () => ALL.filter((s) => s.adult);
const byId = (id) => ALL.find((s) => s.id === id) || null;

function ordered(pref) {
  const normal = ALL.filter((s) => !s.adult);
  const first = normal.filter((s) => s.name.toLowerCase() === String(pref || '').toLowerCase());
  // AnimeStream lists a different series (or all seasons joined) too often: only used when picked by hand
  return first.concat(normal.filter((s) => !first.includes(s) && s.id !== 'animestream'));
}

function queriesOf(ref) {
  const q = new Set();
  for (const t of [ref.english, ref.romaji]) {
    if (!t || t.trim().length < 2) continue;
    q.add(t.trim());
    const colon = t.indexOf(':');
    if (colon > 3) q.add(t.substring(0, colon).trim());
  }
  let extra = 0;
  for (const t of (ref.alts || [])) {
    if (!t || t.trim().length < 2 || extra >= 4) continue;
    if (!q.has(t.trim())) { q.add(t.trim()); extra++; }
  }
  return Array.from(q);
}

// ------------------------------------------------------------------ matching
function norm(s) {
  return String(s == null ? '' : s).toLowerCase().replace(/\(.*?\)/g, ' ').replace(/[^a-z0-9 ]/g, ' ').replace(/\s+/g, ' ').trim();
}
function score(a, b) {
  const x = norm(a), y = norm(b);
  if (!x || !y) return 0;
  if (x === y) return 1;
  const tx = new Set(x.split(' ')), ty = new Set(y.split(' '));
  let inter = 0;
  for (const t of tx) if (ty.has(t)) inter++;
  const union = new Set([...tx, ...ty]).size;
  let j = inter / union;
  if (x.includes(y) || y.includes(x)) j = Math.max(j, 0.8);
  return j;
}

/** The best title match on one site, or null. */
async function bestHit(src, ref) {
  let best = null;
  const qs = queriesOf(ref);
  for (const q of qs) {
    try {
      const r = await src.search(q);
      for (let i = 0; i < Math.min(r.length, 10); i++) {
        const e = r[i];
        let sc = 0;
        for (const t of qs) sc = Math.max(sc, score(t, e.title));
        if (ref.romaji) sc = Math.max(sc, score(ref.romaji, e.title));
        if (!best || sc > best.score) best = { src, entry: e, score: sc };
      }
      if (best && best.score >= 0.95) break;
    } catch (e) { /* this query failed, try the next */ }
  }
  return best && best.score >= 0.6 ? best : null;
}

async function matches(pref, ref) {
  const hits = [];
  for (const s of ordered(pref)) {
    const h = await bestHit(s, ref);
    if (h) hits.push(h);
  }
  // a clearly good match on an earlier site (the chosen one first) beats a slightly better score on a later one
  hits.sort((a, b) => (b.score >= 0.85 ? 1 : 0) - (a.score >= 0.85 ? 1 : 0));
  return hits;
}

// ------------------------------------------------------------------ episodes (cached)
const cacheFile = (name) => (cacheDir ? path.join(cacheDir, name) : null);
function readCache(name, maxAge) {
  const f = cacheFile(name);
  if (!f) return null;
  try {
    const st = fs.statSync(f);
    const s = JSON.parse(fs.readFileSync(f, 'utf8'));
    s._age = Date.now() - st.mtimeMs;
    if (maxAge != null && s._age > maxAge) return null;
    return s;
  } catch (e) { return null; }
}
function writeCache(name, s) {
  const f = cacheFile(name);
  if (!f) return;
  try { fs.mkdirSync(cacheDir, { recursive: true }); fs.writeFileSync(f, JSON.stringify(s)); } catch (e) { /* ignore */ }
}
/** Drops the remembered site/episode lists so the next lookup starts fresh (after the user changes the site). */
function forget(id) {
  if (!cacheDir) return;
  try { for (const f of fs.readdirSync(cacheDir)) if (f === id + '.json' || f.startsWith(id + '_')) fs.unlinkSync(path.join(cacheDir, f)); } catch (e) { /* ignore */ }
}

async function build(src, entry) {
  const eps = await src.episodes(entry);
  eps.sort((a, b) => a.number - b.number);
  return { sourceId: src.id, url: entry.url, title: entry.title, episodes: eps, fetchedAt: Date.now() };
}

/** The show's episodes from the best site (cached for 3 hours, stale copy used if the site is down). */
async function series(pref, ref, skip) {
  if (ref.pinSource && ref.pinUrl) return pinned(ref, skip);
  const cached = readCache(ref.id + '.json');
  const usable = cached && cached.url && !(skip && skip.includes(cached.sourceId));
  if (usable && cached._age < THREE_HOURS && cached.episodes && cached.episodes.length) return cached;
  let last = null;
  if (usable) {
    const s = byId(cached.sourceId);
    if (s) {
      try { const fresh = await build(s, { title: cached.title, url: cached.url }); writeCache(ref.id + '.json', fresh); return fresh; } catch (e) { last = e; }
    }
  }
  for (const h of await matches(pref, ref)) {
    if (skip && skip.includes(h.src.id)) continue;
    try { const s = await build(h.src, h.entry); writeCache(ref.id + '.json', s); return s; } catch (e) { last = e; }
  }
  if (usable && cached.episodes && cached.episodes.length) return cached;
  throw last || new Error('This anime was not found on any site');
}

/** 18+ titles: always the site they were found on. */
async function pinned(ref, skip) {
  const s = byId(ref.pinSource);
  if (!s || (skip && skip.includes(s.id))) throw new Error('This title is no longer available');
  const cached = readCache(ref.id + '.json');
  if (cached && cached.episodes && cached.episodes.length && cached._age < THREE_HOURS) return cached;
  try {
    const fresh = await build(s, { title: ref.english, url: ref.pinUrl });
    writeCache(ref.id + '.json', fresh);
    return fresh;
  } catch (e) {
    if (cached && cached.episodes && cached.episodes.length) return cached;
    throw e;
  }
}

/** This show's episodes on one specific site (cached per site for 3 hours). */
async function seriesOn(ref, src) {
  const name = ref.id + '_' + src.id + '.json';
  const cached = readCache(name, THREE_HOURS);
  if (cached && cached.episodes && cached.episodes.length) return cached;
  let entry;
  if (ref.pinSource && ref.pinUrl && src.id === ref.pinSource) entry = { title: ref.english, url: ref.pinUrl };
  else {
    const h = await bestHit(src, ref);
    if (!h) throw new Error('title not found');
    entry = h.entry;
  }
  const s = await build(src, entry);
  writeCache(name, s);
  return s;
}

/** Same, but an older saved list is used when the site cannot be reached (a saved page must never go blank). */
async function seriesOnKeep(ref, src) {
  try { return await seriesOn(ref, src); }
  catch (e) { const old = readCache(ref.id + '_' + src.id + '.json', null); if (old && old.episodes && old.episodes.length) return old; throw e; }
}

function pick(s, number) {
  for (const e of s.episodes) if (Math.abs(e.number - number) < 0.01) return e;
  if (number >= 1 && number <= s.episodes.length) return s.episodes[number - 1];
  return null;
}

function shortWhy(e) {
  let m = (e && e.message) || String(e);
  m = m.replace(/\n/g, ' ');
  return m.length > 70 ? m.substring(0, 70) + '…' : m;
}

/** 1 when a playlist offers the wanted height or lower, -1 when every variant is higher, 0 when there is nothing to judge by. */
async function fits(st, quality) {
  const t = /(\d{3,4})/.exec(String(quality || ''));
  if (!t || !st.url || !/m3u8/i.test(st.url)) return 1;
  const target = parseInt(t[1], 10);
  try {
    const text = await require('./net').get(st.url, st.headers || {});
    let min = Infinity, m;
    const re = /RESOLUTION=(\d+)x(\d+)/g;
    while ((m = re.exec(text)) !== null) min = Math.min(min, Math.max(parseInt(m[2], 10), Math.floor(parseInt(m[1], 10) * 9 / 16)));
    if (min === Infinity) return 0;
    return min <= target * 1.05 ? 1 : -1;
  } catch (e) { return 1; }
}

/**
 * Tries a site's servers in preference order (two at a time when the site allows it) and returns the first that plays.
 * With a wanted quality, a server whose playlist only has bigger variants is kept as a fallback while the others are tried.
 */
async function resolveWanted(src, wanted, quality) {
  const net = require('./net');
  const run = (opt) => (src.resolve ? src.resolve(opt) : net.toStream(opt.url, opt.referer));
  let fallback = null, error = null;
  const list = wanted.slice(0, src.parallel ? 3 : wanted.length);
  const jobs = src.parallel ? list.map((opt) => run(opt)) : null;
  if (jobs) jobs.forEach((p) => p.catch(() => {}));
  for (let i = 0; i < list.length; i++) {
    try {
      const st = await (jobs ? jobs[i] : run(list[i]));
      const f = await fits(st, quality);
      if (f >= 0) return { hit: { st, opt: list[i] } };
      if (!fallback) fallback = { st, opt: list[i] };
    } catch (e) { error = e; }
  }
  return fallback ? { hit: fallback } : { error };
}

const heightOf = (label) => { const m = /(\d{3,4})p/.exec(String(label || '')); return m ? parseInt(m[1], 10) : 0; };

/** Orders a site's options for a quality ('best', '1080p', ...) or one exact label: the closest at or under the target first. */
function byQuality(list, quality, label) {
  if (label) {
    const exact = list.filter((x) => x.label === label);
    if (exact.length) return exact.concat(list.filter((x) => x.label !== label));
  }
  const m = /(\d{3,4})/.exec(String(quality || ''));
  if (!m || !list.some((x) => heightOf(x.label))) return list;
  const target = parseInt(m[1], 10);
  const h = (x) => heightOf(x.label) || 0;
  const under = list.filter((x) => h(x) && h(x) <= target).sort((a, b) => h(b) - h(a));
  const over = list.filter((x) => h(x) > target).sort((a, b) => h(a) - h(b));
  const none = list.filter((x) => !h(x));
  return under.concat(over, none);
}

/** The quality labels of the first site that has the episode in the wanted language (for a quality picker). */
async function labels(ref, episode, dub, pref) {
  for (const src of ordered(pref)) {
    try {
      const s = await seriesOnKeep(ref, src);
      const ep = pick(s, episode);
      if (!ep) continue;
      const w = (await src.options(ep)).filter((x) => !!x.dub === !!dub);
      if (w.length) return { site: src.name, labels: w.map((x) => x.label) };
    } catch (e) { /* next site */ }
  }
  return { site: '', labels: [] };
}

/**
 * A direct stream for one episode in the wanted language. Every site is tried in turn (the chosen one first),
 * asking each for the wanted language; only when no site has it does the other language play, and the result says so.
 * opts: { pref: 'Auto' | site name, only: site id to use alone, exclude: [site names to skip] }
 */
async function stream(ref, episode, dub, opts) {
  const o = opts || {};
  const skipped = [];
  let last = null;
  let fbSrc = null, fbOpt = null;
  let order;
  if (ref.pinSource && ref.pinUrl) { const p = byId(ref.pinSource); order = p ? [p] : []; }
  else order = ordered(o.pref);
  if (o.only) order = order.filter((s) => s.id === o.only || s.name === o.only);
  if (o.exclude && o.exclude.length) order = order.filter((s) => !o.exclude.includes(s.name));
  for (const src of order) {
    try {
      const s = await seriesOnKeep(ref, src);
      const ep = pick(s, episode);
      if (!ep) { skipped.push(src.name + ': no episode ' + episode); continue; }
      const options = await src.options(ep);
      const wanted = byQuality(options.filter((x) => !!x.dub === !!dub), o.quality, o.label);
      if (!wanted.length) {
        if (!fbSrc && options.length) { fbSrc = src; fbOpt = options[0]; }
        skipped.push(src.name + ': no ' + (dub ? 'dub' : 'sub'));
        continue;
      }
      const got = await resolveWanted(src, wanted, o.quality);
      if (got.hit) return { stream: got.hit.st, site: src.name, serverLabel: got.hit.opt.label, dub: !!got.hit.opt.dub, skipped, note: '', labels: wanted.map((x) => x.label) };
      const lastOpt = got.error;
      skipped.push(src.name + ': ' + shortWhy(lastOpt || new Error("no server worked")));
    } catch (e) { last = e; skipped.push(src.name + ': ' + shortWhy(e)); }
  }
  if (fbSrc) {
    try {
      const st = await (fbSrc.resolve ? fbSrc.resolve(fbOpt) : require('./net').toStream(fbOpt.url, fbOpt.referer));
      return { stream: st, site: fbSrc.name, serverLabel: fbOpt.label, dub: !!fbOpt.dub, skipped, note: dub ? 'No dub found, playing sub' : 'No sub found, playing dub' };
    } catch (e) { last = e; }
  }
  const err = last || new Error('No playable stream found');
  err.skipped = skipped;
  throw err;
}

/** Every site's languages for one episode: used to let the user choose a site by hand. */
async function sitesFor(ref, episode, pref) {
  const out = [];
  for (const src of ordered(pref)) {
    try {
      const s = await seriesOnKeep(ref, src);
      const ep = pick(s, episode);
      if (!ep) continue;
      const options = await src.options(ep);
      if (options.length) out.push({ site: src.name, sub: options.some((x) => !x.dub), dub: options.some((x) => x.dub) });
    } catch (e) { /* this site does not have it */ }
  }
  return out;
}

// ---- how many episodes exist subbed / dubbed on the site in use
async function countLanguages(pref, ref, onCount, isStopped) {
  const sr = await series(pref, ref);
  const src = byId(sr.sourceId);
  if (!src) throw new Error('no source');
  const eps = sr.episodes.slice();
  const total = eps.length;
  let sub = 0, dub = 0, done = 0, next = 0;
  async function worker() {
    while (next < eps.length) {
      if (isStopped && isStopped()) return;
      const e = eps[next++];
      try {
        let hs = false, hd = false;
        for (const o of await src.options(e)) { if (o.dub) hd = true; else hs = true; }
        if (hs) sub++;
        if (hd) dub++;
      } catch (err) { /* ignore */ }
      done++;
      if (done % 3 === 0 || done === total) onCount({ sub, dub, checked: done, total, done: done === total });
    }
  }
  await Promise.all([worker(), worker()]);
  if (isStopped && isStopped()) return null;
  const res = { sub, dub, total, at: Date.now() };
  writeCache('count_' + ref.id + '.json', res);
  return res;
}
function cachedCount(id) {
  const c = readCache('count_' + id + '.json', 6 * 3600 * 1000);
  return c ? { sub: c.sub, dub: c.dub, total: c.total } : null;
}

module.exports = { init, SITE_NAMES, ALL, ordered, adultSources, byId, series, seriesOn, stream, labels, sitesFor, countLanguages, cachedCount, forget };
