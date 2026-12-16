'use strict';
/*
 * AnimePahe (the real site). Search and episode lists come from its JSON API, the play page lists the kwik players
 * (sub/dub and resolution per button). The site sits behind a browser check: net.js opens the check window when asked.
 */
const net = require('../net');

const MIRRORS = ['https://animepahe.pw', 'https://animepahe.si', 'https://animepahe.ru', 'https://animepahe.com', 'https://animepahe.org'];
let base = null;                 // the mirror that last worked

const bases = (preferred) => {
  const l = [];
  if (preferred) l.push(preferred);
  if (base) l.push(base);
  for (const m of MIRRORS) l.push(m);
  return Array.from(new Set(l));
};

/** Gets a path from the first mirror that answers. A cancelled or failed check stops everything (no point asking other mirrors). */
async function fetchPath(path, referer, preferred) {
  let last = null;
  for (const b of bases(preferred)) {
    try {
      const body = await net.get(b + path, { Referer: referer || b + '/', Accept: 'application/json, text/html, */*' });
      base = b;
      return { body, base: b };
    } catch (e) {
      last = e;
      if (/verif/i.test(String(e.message))) throw e;
    }
  }
  throw last || new Error('AnimePahe is not reachable');
}

async function json(path, referer, preferred) {
  const r = await fetchPath(path, referer, preferred);
  try { return { data: JSON.parse(r.body), base: r.base }; } catch (e) { throw new Error('AnimePahe sent an unexpected answer'); }
}

const SESSION = /\/(?:anime|play)\/([0-9a-fA-F-]{8,})/;

module.exports = {
  id: 'animepahe', name: 'AnimePahe', adult: false,

  async search(query) {
    const { data, base: b } = await json('/api?m=search&q=' + net.enc(String(query).trim()));
    const out = [];
    for (const o of (data && data.data) || []) {
      if (!o || !o.session || !o.title) continue;
      out.push({ title: String(o.title), url: b + '/anime/' + o.session, thumb: o.poster || null });
    }
    // dubbed copies are listed as their own titles: keep the original first
    const dubbed = (t) => /\(dub\)|\bdub\b/i.test(t.title);
    return out.filter((x) => !dubbed(x)).concat(out.filter(dubbed));
  },

  async episodes(entry) {
    const m = SESSION.exec(entry.url);
    if (!m) throw new Error('Bad AnimePahe URL');
    const animeId = m[1];
    const main = await loadEpisodes(animeId, entry.url, net.origin(entry.url));
    const b = main.base;
    // the dubbed copy is its own title: its sessions are carried after a # so options() can ask both pages
    const dub = new Map();
    const twin = await dubTwin(entry);
    if (twin) {
      try { for (const r of (await loadEpisodes(twin, b + '/anime/' + twin, b)).list) dub.set(Math.round(r.number * 100), twin + '/' + r.session); } catch (e) { /* sub only */ }
    }
    const out = main.list.map((r) => {
      const d = dub.get(Math.round(r.number * 100));
      return { name: r.title || 'Episode ' + r.number, url: b + '/play/' + animeId + '/' + r.session + (d ? '#dub=' + d : ''), number: r.number };
    });
    if (!out.length) throw new Error('AnimePahe returned no episodes');
    out.sort((a, c) => a.number - c.number);
    return out;
  },

  async options(ep) {
    let url = ep.url, dubPart = null;
    const h = url.indexOf('#dub=');
    if (h >= 0) { dubPart = url.slice(h + 5); url = url.slice(0, h); }
    const found = await players(url, url, false);
    if (dubPart) {
      try { found.push(...await players(net.origin(url) + '/play/' + dubPart, url, true)); }
      catch (e) { if (/verif/i.test(String(e.message))) throw e; /* the dub page is optional */ }
    }
    if (!found.length) throw new Error('AnimePahe returned no servers');
    // highest resolution first within each language
    const out = found.filter((o) => !o.dub).sort((a, b) => b._h - a._h).concat(found.filter((o) => o.dub).sort((a, b) => b._h - a._h));
    return out.map((o) => ({ label: o.label, dub: o.dub, url: o.url, referer: o.referer }));
  }
};

async function loadEpisodes(animeId, referer, pref) {
  const list = [];
  const seen = new Set();
  let page = 1, last = 1, b = pref;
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
  } while (page <= last && page < 60);
  return { list, base: b };
}

const isDubTitle = (t) => /\(dub\)|\bdub\b/i.test(t);
const plain = (t) => String(t).toLowerCase().replace(/\(dub\)|\bdub\b/g, ' ').replace(/[^a-z0-9]+/g, ' ').trim();

async function dubTwin(entry) {
  try {
    if (isDubTitle(entry.title || '')) return null;
    const { data } = await json('/api?m=search&q=' + net.enc(String(entry.title).trim()), null, net.origin(entry.url));
    const want = plain(entry.title);
    for (const o of (data && data.data) || []) {
      if (o && o.session && isDubTitle(String(o.title || '')) && plain(o.title) === want) return o.session;
    }
  } catch (e) { /* no dub twin */ }
  return null;
}

async function players(url, referer, forceDub) {
  const u = new URL(url);
  const r = await fetchPath(u.pathname + u.search, referer, u.origin);
  const $ = net.load(r.body);
  const out = [];
  $('#resolutionMenu button, #resolutionMenu [data-src]').each((i, e) => {
    const src = ($(e).attr('data-src') || '').trim();
    if (!src) return;
    const res = ($(e).attr('data-resolution') || '').trim();
    const audio = ($(e).attr('data-audio') || '').trim().toLowerCase();
    const fan = ($(e).attr('data-fansub') || '').trim();
    const dub = forceDub || audio === 'eng' || audio === 'en' || /dub/i.test($(e).text());
    out.push({ label: 'Kwik' + (res ? ' ' + res + 'p' : '') + (fan ? ' · ' + fan : ''), dub, url: net.abs(src, r.base + '/'), referer, _h: parseInt(res, 10) || 0 });
  });
  if (!out.length) {
    const re = /https?:\/\/kwik\.[a-z]+\/e\/[A-Za-z0-9]+/g;
    const flat = r.body.replace(/\\\//g, '/');
    const seen = new Set();
    let m;
    while ((m = re.exec(flat)) !== null) if (!seen.has(m[0])) { seen.add(m[0]); out.push({ label: 'Kwik', dub: forceDub, url: m[0], referer, _h: 0 }); }
  }
  return out;
}
