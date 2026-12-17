'use strict';
/** animeparadise.moe: JSON API, episodes play in the site's own player (found by the stream sniffer). Port of AnimeParadiseSource.java. */
const net = require('../net');

const HOST = 'www.animeparadise.moe';
const BASE = 'https://' + HOST;
const API = 'https://api.animeparadise.moe';
const ID = /^[A-Za-z0-9_-]+$/;
const SERIES = /^\/anime\/([A-Za-z0-9_-]+)\/?$/;
const UNEXPECTED = 'AnimeParadise sent an unexpected answer';

const str = (v) => (v == null ? '' : String(v));
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
function parseObj(text) {
  let o;
  try { o = JSON.parse(text); } catch (e) { throw new Error(UNEXPECTED); }
  if (!isObj(o)) throw new Error(UNEXPECTED);
  return o;
}
function parseFloatStrict(s) {
  return /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?[fFdD]?$/.test(s) ? parseFloat(s) : -1;
}

async function catalog(url, recent) {
  const data = parseObj(await net.get(url)).data;
  if (!Array.isArray(data)) throw new Error('AnimeParadise did not return a catalog');
  const seen = new Map();
  for (const item of data) {
    if (!isObj(item)) continue;
    const anime = recent ? item.origin : item;
    if (!isObj(anime)) continue;
    const slug = str(anime.link);
    const title = str(anime.title).trim();
    if (!ID.test(slug) || title === '') continue;
    const img = isObj(anime.posterImage) ? str(anime.posterImage.large) : '';
    const u = BASE + '/anime/' + slug;
    if (!seen.has(u)) seen.set(u, { title, url: u, thumb: img === '' ? null : img });
  }
  return [...seen.values()];
}

async function search(q) {
  return catalog(API + '/search?q=' + net.enc(str(q).trim()) + '&page=1&limit=25&v=1', false);
}

async function details(url) {
  const m = SERIES.exec(url.startsWith(BASE) ? url.substring(BASE.length) : '');
  if (!net.sameSite(url, HOST) || !m) throw new Error('Invalid AnimeParadise series URL');
  const d = parseObj(await net.get(API + '/anime/' + m[1])).data;
  if (!isObj(d)) throw new Error('AnimeParadise did not return series details');
  return d;
}

async function episodes(s) {
  const id = str((await details(str(s.url)))._id);
  if (!ID.test(id)) throw new Error('AnimeParadise returned an invalid series ID');
  const data = parseObj(await net.get(API + '/anime/' + id + '/episode')).data;
  if (!Array.isArray(data)) throw new Error('AnimeParadise did not return episodes');
  const seen = new Map();
  for (const it of data) {
    if (!isObj(it)) continue;
    const uid = str(it.uid);
    if (!/^[A-Za-z0-9-]+$/.test(uid)) continue;
    const num = str(it.number).trim(), title = str(it.title).trim();
    let name = '';
    if (num !== '') name += 'Episode ' + num;
    if (title !== '') name += (name.length > 0 ? ' - ' : '') + title;
    const url = BASE + '/watch/' + uid + '?origin=' + id;
    if (!seen.has(url)) seen.set(url, { name: name.length > 0 ? name : 'Episode', url, number: parseFloatStrict(num) });
  }
  const out = [...seen.values()];
  if (!out.length) throw new Error('AnimeParadise returned no episodes');
  out.sort((a, b) => a.number - b.number);
  return out;
}

async function options(ep) {
  if (!net.sameSite(str(ep.url), HOST)) throw new Error('Invalid AnimeParadise episode URL');
  return [{ label: 'Site player', dub: false, url: ep.url, referer: BASE + '/' }];
}

/** The site's own API is asked first (several likely addresses), the page player is the fallback. */
async function resolve(o) {
  const m = /\/watch\/([A-Za-z0-9-]+)\?origin=([A-Za-z0-9_-]+)/.exec(o.url);
  if (m) {
    const uid = m[1], origin = m[2];
    const urls = [API + '/stream/' + uid + '?origin=' + origin, API + '/stream/' + uid, API + '/episode/' + uid + '?origin=' + origin,
      API + '/episode/' + uid, API + '/anime/' + origin + '/episode/' + uid];
    const st = await net.probe(urls, { Referer: BASE + '/', Origin: BASE, Accept: 'application/json, */*' }, BASE + '/');
    if (st) return st;
  }
  return net.toStream(o.url, o.referer);
}

module.exports = { id: 'animeparadise', name: 'AnimeParadise', adult: false, search, episodes, options, resolve };
