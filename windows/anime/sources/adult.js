'use strict';
/*
 * 18+ support (adults only, off unless the user turns it on).
 * Port of the Android AdultFilter (safety net) and AdultCatalog (browse/search across the 18+ sites).
 *
 * The filter hides anything tagged or titled as depicting minors; whole-word for the short words
 * ("child bearing hips" is fine, "loli" is not).
 */

// ------------------------------------------------------------------ AdultFilter
const WORDS = new Set(['loli', 'lolicon', 'shota', 'shotacon', 'toddlercon', 'underage', 'preteen', 'infant', 'cub']);
const TAGS = new Set(['child', 'children', 'kid', 'kids', 'toddler', 'minor', 'young child']);
const PREFIXES = ['loli', 'shota', 'shouta', 'toddlercon', 'underage', 'preteen'];

/** true = hide it. Takes strings or arrays of strings. */
function blocked(...values) {
  const flat = [];
  for (const v of values) { if (Array.isArray(v)) flat.push(...v); else flat.push(v); }
  for (const raw of flat) {
    if (raw == null) continue;
    const tag = String(raw).replace(/[^A-Za-z0-9_]+/g, ' ').toLowerCase().replace(/_/g, ' ').trim();
    if (TAGS.has(tag)) return true;
    for (const w of tag.split(' ')) {
      if (WORDS.has(w)) return true;
      for (const p of PREFIXES) if (w.startsWith(p)) return true;
    }
  }
  return false;
}

// ------------------------------------------------------------------ AdultCatalog
/** Java String.hashCode semantics, so ids match the Android app. */
function javaHash(s) {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (Math.imul(h, 31) + s.charCodeAt(i)) | 0;
  return h;
}

function pseudoId(sourceId, url) {
  const h = javaHash(sourceId + '|' + url);
  return h === -2147483648 ? -1 : -Math.abs(h) - 1;
}

// Remembered refs (the "pin": site + page), the equivalent of AnimeLookup.remember/recall.
const refs = new Map();
function remember(ref) { refs.set(ref.id, ref); }
function recall(id, fallbackTitle) {
  return refs.get(id) || { id, episodes: 0, english: fallbackTitle || null, romaji: null, alts: [] };
}

function convert(src, entries) {
  return entries.map((e) => {
    const id = pseudoId(src.id, e.url);
    const ref = { id, episodes: 0, english: e.title, romaji: null, alts: [], pinSource: src.id, pinUrl: e.url };
    remember(ref);
    // same fields as the renderer's AniList items, plus the pin
    return {
      type: 'anime', id, idMal: 0, title: e.title, titleAlt: '', poster: e.thumb || '', posterFull: e.thumb || '',
      backdrop: '', rating: 0, year: '', overview: '', episodes: 0, status: '', genres: [], next: null,
      format: src.name, adult: true, pinSource: src.id, pinUrl: e.url
    };
  });
}

async function fanOut(job) {
  const sources = require('../lookup').adultSources();
  const results = await Promise.allSettled(sources.map((s) => Promise.resolve().then(() => job(s))));
  const out = [];
  let last = null, any = false;
  results.forEach((r, i) => {
    if (r.status === 'fulfilled') { out.push(...convert(sources[i], r.value)); any = true; }
    else last = new Error(sources[i].name + ': ' + (r.reason && r.reason.message ? r.reason.message : String(r.reason)));
  });
  if (!any && last) throw last;
  return out;
}

const latest = (page) => fanOut((s) => s.latest(page));
const search = (q) => fanOut((s) => s.search(q));

module.exports = { blocked, pseudoId, latest, search, recall, remember };
