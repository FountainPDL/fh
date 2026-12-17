'use strict';
const net = require('../net');

const HOST = 'anime.uniquestream.net';
const BASE = 'https://' + HOST;
const PAGE = 20;

const str = (v) => (v == null ? '' : String(v));
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const validId = (v) => (v != null && /^[A-Za-z0-9_-]+$/.test(v) ? v : null);
const unexpected = () => new Error('AnimeStream sent an unexpected answer');

async function search(q) {
  const body = await net.get(BASE + '/api/v1/search?page=1&limit=' + PAGE + '&query=' + net.enc(String(q).trim()) + '&t=series', null);
  let r;
  try { r = JSON.parse(body); if (!isObj(r)) throw 0; } catch (e) { throw unexpected(); }
  const a = Array.isArray(r.series) ? r.series : null;
  if (!a) throw new Error('AnimeStream did not return search results');
  const seen = new Map();
  for (const it of a) {
    if (!isObj(it) || str(it.type) !== 'show') continue;
    const id = validId(str(it.content_id));
    const title = str(it.title).trim();
    if (id == null || !title) continue;
    const slug = title.replace(/[^A-Za-z0-9]+/g, '-').replace(/^-|-$/g, '');
    const url = BASE + '/series/' + id + '/' + (slug || 'anime');
    const img = str(it.image);
    if (!seen.has(url)) seen.set(url, { title, url, thumb: img ? img : null });
  }
  return [...seen.values()];
}

async function series(url) {
  let id = null;
  try {
    const p = new URL(url).pathname.split('/');
    while (p.length && p[p.length - 1] === '') p.pop();
    if (p.length > 2) id = validId(p[2]);
  } catch (e) { /* ignored */ }
  if (!net.sameSite(url, HOST) || id == null) throw new Error('Invalid AnimeStream series URL');
  const body = await net.get(BASE + '/api/v1/series/' + id, null);
  try { const o = JSON.parse(body); if (!isObj(o)) throw 0; return o; } catch (e) { throw unexpected(); }
}

async function episodes(s) {
  const sd = await series(s.url);
  let seasons = Array.isArray(sd.seasons) ? sd.seasons : (Array.isArray(sd.season) ? sd.season : null);
  if (!seasons || !seasons.length) {
    if (Array.isArray(sd.episodes) && sd.episodes.length && validId(str(sd.content_id))) seasons = [{ content_id: sd.content_id, title: '' }];
    else throw new Error('AnimeStream did not return a season list');
  }
  const out = new Map();
  let counter = 0;
  for (const se of seasons) {
    if (!isObj(se)) continue;
    const id = validId(str(se.content_id));
    if (id == null) throw new Error('Invalid AnimeStream season ID');
    const seasonName = str(se.title).trim();
    for (let page = 1; page < 60; page++) {
      const body = await net.get(BASE + '/api/v1/season/' + id + '/episodes?page=' + page + '&limit=' + PAGE + '&order_by=asc', null);
      let eps;
      try {
        eps = JSON.parse(body);
        if (!Array.isArray(eps)) eps = isObj(eps) ? (eps.episodes || eps.data || eps.items || []) : null;
        if (!Array.isArray(eps)) throw 0;
      } catch (e) { throw unexpected(); }
      const before = out.size;
      for (const e of eps) {
        if (!isObj(e)) continue;
        const eid = validId(str(e.content_id));
        if (eid == null) continue;
        const num = str(e.episode).trim(), title = str(e.title).trim();
        let name = seasons.length > 1 ? seasonName : '';
        if (num) name += (name ? ' - ' : '') + 'Episode ' + num;
        if (title) name += (name ? ' - ' : '') + title;
        const url = BASE + '/watch/' + eid;
        if (!out.has(url)) out.set(url, { name: name || 'Episode', url, number: ++counter });
      }
      if (eps.length < PAGE) break;
      if (out.size === before) throw new Error('AnimeStream repeated an episode page');
    }
  }
  if (!out.size) throw new Error('AnimeStream returned no episodes');
  return [...out.values()];
}

async function options(ep) {
  if (!net.sameSite(ep.url, HOST)) throw new Error('Invalid AnimeStream episode URL');
  return [{ label: 'Site player', dub: false, url: ep.url, referer: BASE + '/' }];
}

/** The episode's media endpoints are asked first, the page player is the fallback. */
async function resolve(o) {
  const m = /\/watch\/([A-Za-z0-9_-]+)/.exec(o.url);
  if (m) {
    const id = m[1];
    const urls = [];
    for (const loc of ['ja-JP', 'en-US']) { urls.push(BASE + '/api/v1/episode/' + id + '/media/hls/' + loc); urls.push(BASE + '/api/v1/episode/' + id + '/media/dash/' + loc); }
    urls.push(BASE + '/api/v1/episode/' + id);
    const st = await net.probe(urls, { Referer: o.url, Accept: 'application/json, */*' }, BASE + '/');
    if (st) return st;
  }
  return net.toStream(o.url, o.referer);
}

module.exports = { id: 'animestream', name: 'AnimeStream', adult: false, search, episodes, options, resolve };
