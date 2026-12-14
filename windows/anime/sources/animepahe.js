'use strict';
/** animepahetv.to: HTML search, JSON release and server lists, embed players (kwik style). Port of AnimePaheSource.java. */
const net = require('../net');

const BASE = 'https://animepahetv.to';
const ANIME_ID = /\/anime\/([0-9a-fA-F]{32})/;

const str = (v) => (v == null ? '' : String(v));
function dbl(v, def) {
  if (typeof v === 'number') return isFinite(v) ? v : def;
  if (typeof v === 'string') { const n = Number(v.trim()); return v.trim() !== '' && isFinite(n) ? n : def; }
  return def;
}
function parseObj(text) {
  const o = JSON.parse(text);
  if (o === null || typeof o !== 'object' || Array.isArray(o)) throw new Error('not an object');
  return o;
}
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);

function firstNonBlank(...v) {
  for (const s of v) if (s != null && String(s).trim() !== '') return String(s).trim();
  return '';
}

// jsoup-style select on an element: includes the element itself, document order.
function selFirst($, el, sel) {
  const $e = $(el);
  if ($e.is(sel)) return $e;
  const f = $e.find(sel).first();
  return f.length ? f : null;
}

function inChrome($, el) {
  for (const p of $(el).parents().toArray()) {
    const t = (p.tagName || p.name || '').toLowerCase();
    const $p = $(p);
    if (t === 'nav' || t === 'header' || t === 'footer' || $p.hasClass('dropdown-menu') || $p.hasClass('navbar')) return true;
  }
  return false;
}

function parentWithImage($, a) {
  for (const p of $(a).parents().toArray()) {
    const $p = $(p);
    if (selFirst($, p, 'img') && ($p.find('a[href]').length + ($p.is('a[href]') ? 1 : 0)) <= 4) return $p;
  }
  return null;
}

function parseListing(html) {
  const $ = net.load(html);
  const found = new Map();
  $('a[href*="/anime/"]').each((i, a) => {
    if (inChrome($, a)) return;
    const m = ANIME_ID.exec(net.abs($(a).attr('href'), BASE));
    if (!m) return;
    const url = BASE + '/anime/' + m[1];
    let box = selFirst($, a, 'img') ? $(a) : parentWithImage($, a);
    if (!box) box = $(a);
    const alt = selFirst($, box, 'img[alt]');
    const tt = selFirst($, box, '.title, .name, .film-name, h2, h3, h4, h5');
    let title = firstNonBlank($(a).attr('title') || '', alt ? alt.attr('alt') : null, tt ? tt.text().trim() : null, $(a).text().trim());
    title = title.replace(/^Poster of /, '').trim();
    const img = selFirst($, box, 'img');
    const thumb = img ? firstNonBlank(net.abs(img.attr('src'), BASE), net.abs(img.attr('data-src'), BASE)) : null;
    const e = found.get(url);
    if (!e) found.set(url, { title, url, thumb: !thumb ? null : thumb });
    else {
      if (e.title === '' && title !== '') e.title = title;
      if (e.thumb == null && thumb) e.thumb = thumb;
    }
  });
  return [...found.values()].filter((e) => e.title !== '');
}

async function search(q) {
  const query = str(q).trim();
  for (const key of ['keyword', 'q', 's']) {
    let html;
    try { html = await net.get(BASE + '/search?' + key + '=' + net.enc(query)); }
    catch (e) { if (String(e && e.message).includes('404')) continue; throw e; }
    const r = parseListing(html);
    if (r.length) return r;
  }
  return [];
}

async function episodes(series) {
  const m = ANIME_ID.exec(series.url);
  if (!m) throw new Error('Bad AnimePahe URL');
  const animeId = m[1];
  const h = { Referer: series.url, Accept: 'application/json' };
  const out = [];
  let page = 1, last = 1;
  do {
    const text = await net.get(BASE + '/viewApi?m=release&id=' + animeId + '&sort=episode_desc&page=' + page, h);
    let r;
    try { r = parseObj(text); } catch (e) { throw new Error('AnimePahe sent an unexpected answer'); }
    if (Array.isArray(r.data)) for (const o of r.data) {
      if (!isObj(o)) continue;
      const session = str(o.session);
      if (!session) continue;
      const n = dbl(o.episode, -1);
      const title = str(o.title);
      const num = n % 1 === 0 ? String(Math.trunc(n)) : String(n);
      out.push({ name: title === '' ? 'Episode ' + num : title, url: BASE + '/play/' + animeId + '/' + session, number: n });
    }
    last = Math.max(1, Math.trunc(dbl(r.last_page, 1)));
    page++;
  } while (page <= last && page < 60);
  if (!out.length) throw new Error('AnimePahe returned no episodes');
  out.sort((a, b) => a.number - b.number);
  return out;
}

async function options(ep) {
  const session = str(ep.url).substring(str(ep.url).lastIndexOf('/') + 1).split(/[?#]/)[0];
  if (!session) throw new Error('No release session');
  const text = await net.get(BASE + '/anime/get-servers/' + session, { Referer: ep.url, Accept: 'application/json' });
  let r;
  try { r = parseObj(text); } catch (e) { throw new Error('AnimePahe sent an unexpected answer'); }
  if (str(r.status).toLowerCase() !== 'success') throw new Error('AnimePahe has no servers');
  const out = [];
  if (Array.isArray(r.servers)) r.servers.forEach((o, i) => {
    if (!isObj(o)) return;
    const raw = str(o.url).trim();
    if (!raw) return;
    const url = raw.startsWith('http') ? raw : raw.startsWith('//') ? 'https:' + raw : BASE + (raw.startsWith('/') ? '' : '/') + raw;
    const name = str(o.name);
    const res = str(o.resolution);
    let label = name === '' ? 'Server ' + (i + 1) : name;
    if (res !== '' && res.toLowerCase() !== 'multi') label += ' ' + res;
    out.push({ label, dub: name.toLowerCase().includes('dub'), url, referer: ep.url });
  });
  if (!out.length) throw new Error('AnimePahe returned no servers');
  return out;
}

module.exports = { id: 'animepahe', name: 'AnimePahe', adult: false, search, episodes, options };
