'use strict';
/*
 * AnimePahe, written again from the start (same design as the Android source).
 * A JSON API (search, release list) and, per episode, a play page whose server menu lists one kwik player per group,
 * resolution and language. The site sits behind a browser check which net.js handles (it opens the check once and repeats the request).
 *  - one place talks to the site (remembers the mirror that worked, keeps pages for a minute),
 *  - other mirrors are tried only when one cannot be reached, never after a cancelled check,
 *  - server buttons are read by what they say (resolution, group, language, AV1), not by where they sit,
 *  - every quality is listed, best picture first inside each language, AV1 last,
 *  - a page with no servers says what it saw, so a site change shows in the error log.
 */
const net = require('../net');

const MIRRORS = ['https://animepahe.pw', 'https://animepahe.si', 'https://animepahe.ru', 'https://animepahe.com', 'https://animepahe.org'];
const SESSION = /\/(?:anime|play)\/([0-9a-fA-F-]{8,})/;
const DUB_MARK = '#dub=';
let good = null;
const cache = new Map();

const cancelled = (e) => /verif|cancel/i.test(String((e && e.message) || ''));
const isDubTitle = (t) => /\(dub\)|\bdub\b/i.test(String(t || ''));
const plain = (t) => String(t).toLowerCase().replace(/\(dub\)|\bdub\b/g, ' ').replace(/[^a-z0-9]+/g, ' ').trim();

const order = (preferred) => {
  const l = [];
  if (preferred && /^https?:/.test(preferred)) l.push(preferred);
  if (good) l.push(good);
  for (const m of MIRRORS) l.push(m);
  return Array.from(new Set(l));
};

async function get(path, referer, preferred) {
  const hit = cache.get(path);
  if (hit && Date.now() - hit.at < 60000) return hit.page;
  let last = null;
  for (const b of order(preferred)) {
    try {
      const body = await net.get(b + path, { Referer: referer || b + '/', Accept: 'application/json, text/html, */*' });
      good = b;
      const page = { body, base: b };
      cache.set(path, { at: Date.now(), page });
      if (cache.size > 24) cache.delete(cache.keys().next().value);
      return page;
    } catch (e) {
      last = e;
      if (cancelled(e)) throw e;
    }
  }
  throw last || new Error('AnimePahe is not reachable');
}

async function json(path, referer, preferred) {
  const p = await get(path, referer, preferred);
  try { return { data: JSON.parse(p.body), base: p.base }; }
  catch (e) { throw new Error('AnimePahe sent something that is not data (' + String(p.body).slice(0, 80).replace(/\s+/g, ' ') + ')'); }
}

async function searchHits(q, preferred) {
  const { data, base } = await json('/api?m=search&q=' + net.enc(String(q).trim()), null, preferred);
  const hits = [];
  for (const o of (data && data.data) || []) if (o && o.session && o.title) hits.push({ title: String(o.title), session: o.session, poster: o.poster || null });
  return { hits, base };
}

async function release(animeId, referer, preferred) {
  const list = [];
  const seen = new Set();
  let page = 1, last = 1, b = preferred;
  do {
    const r = await json('/api?m=release&id=' + animeId + '&sort=episode_asc&page=' + page, referer, b);
    b = r.base;
    for (const o of (r.data && r.data.data) || []) {
      if (!o || !o.session || seen.has(o.session)) continue;
      seen.add(o.session);
      const n = parseFloat(o.episode);
      list.push({ number: isNaN(n) ? list.length + 1 : n, title: o.title ? String(o.title) : '', session: o.session });
    }
    last = Math.max(1, parseInt((r.data && r.data.last_page) || 1, 10) || 1);
    page++;
  } while (page <= last && page < 80);
  return { list, base: b };
}

async function dubTwin(entry, base) {
  try {
    if (isDubTitle(entry.title)) return null;
    const want = plain(entry.title);
    for (const q of [entry.title, entry.title + ' dub']) {
      const { hits } = await searchHits(q, base);
      for (const h of hits) if (isDubTitle(h.title) && plain(h.title) === want) return h.session;
    }
  } catch (e) { /* no dub */ }
  return null;
}

async function readServers(url, referer, forceDub) {
  const u = new URL(url);
  const p = await get(u.pathname + u.search, referer, u.origin);
  const $ = net.load(p.body);
  const byUrl = new Map();
  $('[data-src]').each((i, e) => {
    const src = ($(e).attr('data-src') || '').trim();
    if (!src) return;
    const abs = net.abs(src, p.base + '/') || src;
    if (!/^https?:/.test(abs) || abs === p.base + '/') return;
    const text = $(e).text().trim();
    const audio = ($(e).attr('data-audio') || '').trim().toLowerCase();
    let res = ($(e).attr('data-resolution') || '').trim();
    if (!res) res = ($(e).attr('data-quality') || '').trim();
    const hm = /(\d{3,4})\s*p/i.exec(res || text);
    byUrl.set(abs, {
      url: abs, text,
      group: ($(e).attr('data-fansub') || '').trim(),
      av1: ($(e).attr('data-av1') || '').trim() === '1' || /av1/i.test(text),
      height: hm ? parseInt(hm[1], 10) : (parseInt(res, 10) || 0),
      dub: forceDub || ['eng', 'en', 'english'].includes(audio) || /dub/i.test(text)
    });
  });
  if (!byUrl.size) { // an older or changed page: any kwik player address in the text
    const re = /https?:\/\/kwik\.[a-z]+\/e\/[A-Za-z0-9]+/g;
    const flat = String(p.body).replace(/\\\//g, '/');
    let m;
    while ((m = re.exec(flat)) !== null) if (!byUrl.has(m[0])) byUrl.set(m[0], { url: m[0], text: '', group: '', av1: false, height: 0, dub: forceDub });
  }
  if (!byUrl.size) {
    const title = ($('title').text() || '').slice(0, 40);
    throw new Error('AnimePahe\'s play page had no servers (page "' + title + '", ' + Math.round(String(p.body).length / 1024) + ' KB, ' + $('button').length + ' buttons). The site may have changed');
  }
  return Array.from(byUrl.values());
}

module.exports = {
  id: 'animepahe', name: 'AnimePahe', adult: false,

  async search(query) {
    const { hits, base } = await searchHits(query);
    const all = hits.map((h) => ({ title: h.title, url: base + '/anime/' + h.session, thumb: h.poster }));
    return all.filter((x) => !isDubTitle(x.title)).concat(all.filter((x) => isDubTitle(x.title))); // the original comes first
  },

  async episodes(entry) {
    const m = SESSION.exec(entry.url);
    if (!m) throw new Error('Bad AnimePahe address');
    const animeId = m[1];
    const main = await release(animeId, entry.url, net.origin(entry.url));
    if (!main.list.length) throw new Error('AnimePahe returned no episodes');
    const b = main.base;
    const dub = new Map();
    const twin = await dubTwin(entry, b);
    if (twin) {
      try { for (const r of (await release(twin, b + '/anime/' + twin, b)).list) dub.set(Math.round(r.number * 100), twin + '/' + r.session); }
      catch (e) { if (cancelled(e)) throw e; /* sub only */ }
    }
    const out = main.list.map((r) => {
      const d = dub.get(Math.round(r.number * 100));
      return { name: r.title || 'Episode ' + r.number, url: b + '/play/' + animeId + '/' + r.session + (d ? DUB_MARK + d : ''), number: r.number };
    });
    out.sort((a, c) => a.number - c.number);
    return out;
  },

  async options(ep) {
    let url = ep.url, dubPart = null;
    const h = url.indexOf(DUB_MARK);
    if (h >= 0) { dubPart = url.slice(h + DUB_MARK.length); url = url.slice(0, h); }
    const all = await readServers(url, url, false);
    if (dubPart) {
      try { all.push(...await readServers(net.origin(url) + '/play/' + dubPart, url, true)); }
      catch (e) { if (cancelled(e)) throw e; /* the dub page is optional */ }
    }
    // per language: normal encodes before AV1, then the biggest picture first
    all.sort((a, b) => (a.dub !== b.dub ? (a.dub ? 1 : -1) : a.av1 !== b.av1 ? (a.av1 ? 1 : -1) : b.height - a.height));
    return all.map((s) => ({
      label: 'Kwik' + (s.height > 0 ? ' ' + s.height + 'p' : '') + (s.group ? ' · ' + s.group : '') + (s.av1 ? ' · AV1' : ''),
      dub: s.dub, url: s.url, referer: url
    }));
  }
};
