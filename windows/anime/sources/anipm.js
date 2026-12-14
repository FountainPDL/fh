'use strict';
/*
 * ani.pm. JSON API: catalog search, series with episodes, then a playback chain (bootstrap, settlar session,
 * embed session) that ends in a signed HLS manifest plus subtitle files. Port of AniPmSource.
 */
const net = require('../net');
const proxy = require('./anipm-proxy');

const HOST = 'ani.pm';
const BASE = 'https://' + HOST;
const API = BASE + '/api';
const EMBED = 'https://embed.settlar.io';
const SCHEME = 'anipm::';

const hdr = () => ({ Referer: BASE + '/', Accept: 'application/json' });
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
/** Like org.json optString: text of a value, '' when missing, "null" kept as the literal word (callers check it). */
const str = (v) => (v === undefined || v === null ? '' : String(v));

function toLong(v) {
  if (typeof v === 'number') return Number.isFinite(v) ? Math.trunc(v) : 0;
  if (typeof v === 'string' && /^\s*[+-]?\d+(\.\d+)?\s*$/.test(v)) return Math.trunc(parseFloat(v));
  return 0;
}
function toDouble(v, dflt) {
  if (typeof v === 'number') return v;
  if (typeof v === 'string' && v.trim() !== '' && !isNaN(Number(v))) return Number(v);
  return dflt;
}
function toBool(v, dflt) {
  if (typeof v === 'boolean') return v;
  if (typeof v === 'string') { const s = v.toLowerCase(); if (s === 'true') return true; if (s === 'false') return false; }
  return dflt;
}

function parseObj(text) {
  let o;
  try { o = JSON.parse(text); } catch (e) { throw new Error('AniPM sent an unexpected answer'); }
  if (!isObj(o)) throw new Error('AniPM sent an unexpected answer');
  return o;
}
async function json(url) { return parseObj(await net.get(url, hdr())); }
async function step(name, url) {
  try { return await json(url); } catch (e) { throw new Error('AniPM ' + name + ' failed: ' + e.message); }
}
const dec = (s) => { try { return decodeURIComponent(String(s).replace(/\+/g, ' ')); } catch (e) { return s; } };

/** Same rule as the site's own extension: AniList entries use ani-<id>, normal ids set-<id>, else the route id. */
function handleOf(it) {
  const id = toLong(it.id);
  const src = str(it.source);
  let route = str(it.routeId);
  if (route === 'null') route = '';
  let al = 0;
  const as = str(it.anilistId).trim();
  if (/^[+-]?\d+$/.test(as)) al = parseInt(as, 10);
  if (al < 1 || al >= 800000000) al = 0;
  if (src === 'anilist' && al > 0) return 'ani-' + al;
  if (id >= 1 && id < 800000000) return 'set-' + id;
  if (route) return route;
  return al > 0 ? 'ani-' + al : '';
}

function handle(url) {
  if (!net.sameSite(url, HOST)) throw new Error('Invalid AniPM URL');
  const h = url.substring(url.lastIndexOf('/') + 1);
  if (!/^[A-Za-z0-9_.:-]+$/.test(h)) throw new Error('Invalid AniPM series');
  return h;
}

async function series(h) {
  const c = h.replace(/^(ani-|set-)/, '');
  const tail = c.includes('-') ? c.substring(c.lastIndexOf('-') + 1) : c;
  const urls = [];
  if (h.startsWith('ani-')) urls.push('ani/' + c);
  else if (h.startsWith('set-')) urls.push('series/' + c);
  else { urls.push('series/' + c); urls.push('ani/' + c); }
  if (/^\d+$/.test(tail) && tail !== c) { urls.push('series/' + tail); urls.push('ani/' + tail); }
  if (/^\d+$/.test(c)) { if (!urls.includes('series/' + c)) urls.push('series/' + c); if (!urls.includes('ani/' + c)) urls.push('ani/' + c); }
  let last = null;
  for (const u of urls) {
    const i = u.indexOf('/');
    try { return await json(API + '/anime/' + u.substring(0, i + 1) + net.enc(u.substring(i + 1)) + '?routes=e4'); }
    catch (e) { last = e; }
  }
  throw last || new Error('AniPM series not found');
}

async function search(q) {
  const query = String(q == null ? '' : q).trim();
  let items = (await json(API + '/anime/catalog?page=1&limit=30&q=' + net.enc(query))).items;
  if (!Array.isArray(items)) items = (await json(API + '/anime/search?q=' + net.enc(query))).items;
  if (!Array.isArray(items)) return [];
  const seen = new Map();
  for (const it of items) {
    if (!isObj(it)) continue;
    const h = handleOf(it);
    const title = str(it.title).trim();
    if (!h || !title) continue;
    const poster = str(it.poster);
    const u = BASE + '/anime/' + h;
    if (!seen.has(u)) seen.set(u, { title, url: u, thumb: !poster || poster === 'null' ? null : poster });
  }
  return Array.from(seen.values());
}

async function episodes(entry) {
  const d = await series(handle(entry.url));
  const eps = d.episodes;
  if (!Array.isArray(eps) || eps.length === 0) throw new Error('AniPM returned no episodes');
  let source = str(d.source);
  if (!source || source === 'null') source = 'settlar';
  let sid = str(d.id);
  if (!sid || sid === 'null') sid = str(d.routeId);
  if (!sid || sid === 'null') sid = handle(entry.url);
  const out = [];
  for (const e of eps) {
    if (!isObj(e)) continue;
    const num = toDouble(e.number, -1);
    if (!(num >= 0)) continue;
    const numS = Number.isInteger(num) ? String(num) : String(num);
    let title = str(e.title).trim();
    if (title === 'null') title = '';
    let flags = '';
    if (toBool(e.sub, true)) flags += 's';
    if (toBool(e.dub, false)) flags += 'd';
    if (toBool(e.subhard, false)) flags += 'h';
    if (toBool(e.dubhard, false)) flags += 'H';
    // internal episode URL: provider / series id / number / language flags
    const url = SCHEME + net.enc(source) + '/' + net.enc(sid) + '/' + numS + '/' + flags;
    out.push({ name: 'Episode ' + numS + (title ? ' - ' + title : ''), url, number: num });
  }
  if (!out.length) throw new Error('AniPM returned no episodes');
  out.sort((a, b) => a.number - b.number);
  return out;
}

async function options(ep) {
  if (!String(ep.url).startsWith(SCHEME)) throw new Error('Invalid AniPM episode');
  let flags = ep.url.substring(ep.url.lastIndexOf('/') + 1);
  // the playback bootstrap knows which languages really exist; it overrides the series list's flags
  try {
    const p = ep.url.substring(SCHEME.length, ep.url.lastIndexOf('/')).split('/');
    const boot = await json(API + '/anime/playback-bootstrap/' + net.enc(dec(p[0])) + '/' + net.enc(dec(p[1])) + '?ep=' + p[2] + '&lang=sub');
    const pk = isObj(boot.anipmPackages) ? boot.anipmPackages : null;
    const eps = pk && isObj(pk.episodes) ? pk.episodes : null;
    const e = eps && isObj(eps[p[2]]) ? eps[p[2]] : null;
    if (e) {
      let f = '';
      if (toBool(e.sub, flags.includes('s'))) f += 's';
      if (toBool(e.dub, flags.includes('d'))) f += 'd';
      if (toBool(e.subhard, flags.includes('h'))) f += 'h';
      if (toBool(e.dubhard, flags.includes('H'))) f += 'H';
      flags = f;
    }
  } catch (e) { /* keep the series list's flags */ }
  const o = [];
  const ref = BASE + '/';
  if (flags.includes('s')) o.push({ label: 'SUB', dub: false, url: ep.url + '#sub', referer: ref });
  if (flags.includes('d')) o.push({ label: 'DUB', dub: true, url: ep.url + '#dub', referer: ref });
  if (flags.includes('h')) o.push({ label: 'SUB (hardsub)', dub: false, url: ep.url + '#subhard', referer: ref });
  if (flags.includes('H')) o.push({ label: 'DUB (hardsub)', dub: true, url: ep.url + '#dubhard', referer: ref });
  if (!o.length) o.push({ label: 'SUB', dub: false, url: ep.url + '#sub', referer: ref });
  return o;
}

function queryParam(url, key) {
  const q = url.indexOf('?');
  if (q < 0) return '';
  for (const kv of url.substring(q + 1).split('&')) {
    const eq = kv.indexOf('=');
    if (eq > 0 && kv.substring(0, eq) === key) return dec(kv.substring(eq + 1));
  }
  return '';
}

async function resolve(o) {
  const hash = String(o.url).lastIndexOf('#');
  if (!String(o.url).startsWith(SCHEME) || hash < 0) throw new Error('Invalid AniPM option');
  const channel = o.url.substring(hash + 1);
  const p = o.url.substring(SCHEME.length, hash).split('/');
  if (p.length < 3) throw new Error('Invalid AniPM option');
  const provider = dec(p[0]), sid = dec(p[1]), ep = p[2];
  const lang = channel.startsWith('dub') ? 'dub' : 'sub';

  const boot = await step('playback', API + '/anime/playback-bootstrap/' + net.enc(provider) + '/' + net.enc(sid) + '?ep=' + ep + '&lang=' + lang);
  const selection = str(boot.settlarSelection);
  if (!selection || selection === 'null') throw new Error('AniPM has no stream for this episode');

  const sess = await step('session', API + '/anime/settlar/session?selection=' + net.enc(selection) + '&provider=anipm&ep=' + ep + '&channel=' + channel + '&telemetry=0');
  const token = queryParam(str(sess.embedUrl), 't');
  if (!token) throw new Error('AniPM did not give a playback token');

  const emb = parseObj(await net.get(EMBED + '/api/embed/session?t=' + net.enc(token), { Referer: BASE + '/', Accept: 'application/json' }));
  const src = str(emb.source);
  if (!src.startsWith('http')) throw new Error('AniPM returned no stream');

  // the site rejects the player's own requests, so everything goes through the app's loopback helper
  const px = await proxy.get();
  const st = { url: px.manifestUrl(src), headers: {}, subs: [] };
  if (Array.isArray(emb.subtitles)) {
    for (const s of emb.subtitles) {
      if (!isObj(s)) continue;
      const u = str(s.url);
      if (!u.startsWith('http')) continue;
      let label = str(s.label);
      if (!label) label = str(s.srclang);
      st.subs.push({ url: px.subtitleUrl(u), label });
    }
  }
  return st;
}

module.exports = { id: 'anipm', name: 'AniPM', adult: false, search, episodes, options, resolve };
