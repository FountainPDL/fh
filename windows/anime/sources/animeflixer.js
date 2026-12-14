'use strict';
const net = require('../net');

const BASE = 'https://animeflixer.com';
const API = 'https://api.animeflixer.com/api';

const str = (v) => (v == null ? '' : String(v));
const lng = (v) => { const n = Math.trunc(Number(v)); return Number.isFinite(n) ? n : 0; };
const bool = (v, d) => (typeof v === 'boolean' ? v : (v === 'true' ? true : (v === 'false' ? false : d)));
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
function pf(s) { return /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(s) ? parseFloat(s) : -1; }
const unexpected = () => new Error('AnimeFlixer sent an unexpected answer');

async function search(q) {
  const body = await net.get(API + '/filter?keyword=' + net.enc(String(q).trim()), null);
  let a;
  try { a = JSON.parse(body); if (!Array.isArray(a)) throw 0; } catch (e) { throw unexpected(); }
  const out = [];
  for (const o of a) {
    if (!isObj(o) || !bool(o.is_series, false)) continue;
    const id = lng(o.id);
    const title = str(o.title).trim();
    if (id <= 0 || !title) continue;
    const th = str(o.thumbnail_url);
    out.push({ title, url: BASE + '/series/' + id, thumb: th ? th : null });
  }
  return out;
}

async function series(url) {
  const m = /\/series\/(\d+)/.exec(url);
  if (!m) throw new Error('Bad AnimeFlixer series URL');
  const body = await net.get(API + '/series/' + m[1], null);
  try { const o = JSON.parse(body); if (!isObj(o)) throw 0; return o; } catch (e) { throw unexpected(); }
}

async function episodes(s) {
  const data = await series(s.url);
  const id = lng(data.id);
  const eps = Array.isArray(data.episodes) ? data.episodes : null;
  if (id <= 0 || !eps) throw new Error('AnimeFlixer did not return episodes');
  const out = [];
  const seen = new Set();
  for (const o of eps) {
    if (!isObj(o) || !bool(o.is_released, true)) continue;
    const eid = lng(o.id);
    if (eid <= 0) continue;
    const url = BASE + '/watch/' + eid + '?series=' + id;
    if (seen.has(url)) continue;
    seen.add(url);
    const season = lng(o.season_number);
    const num = str(o.episode_number).trim(), title = str(o.title).trim();
    let name = '';
    if (season > 0) name += 'Season ' + season;
    if (num) name += (name ? ' - ' : '') + 'Episode ' + num;
    if (title) name += (name ? ' - ' : '') + title;
    out.push({ name: name || 'Episode', url, number: pf(num) });
  }
  if (!out.length) throw new Error('AnimeFlixer returned no episodes');
  return out;
}

async function options(ep) {
  const w = /\/watch\/(\d+)\?series=(\d+)/.exec(ep.url);
  if (!w) throw new Error('Bad AnimeFlixer episode URL');
  const episodeId = parseInt(w[1], 10);
  const sd = await series(BASE + '/series/' + w[2]);
  const eps = Array.isArray(sd.episodes) ? sd.episodes : null;
  if (!eps) throw new Error('AnimeFlixer did not return episodes');
  const episode = eps.find((o) => isObj(o) && lng(o.id) === episodeId);
  if (!episode) throw new Error('This episode is no longer available');
  const out = [];
  const seen = new Set();
  const def = str(episode.video_url);
  const versions = Array.isArray(episode.video_versions) ? episode.video_versions : null;
  if (def.startsWith('https://') && !seen.has(def)) { seen.add(def); out.push({ label: 'Site player', dub: false, url: def, referer: BASE + '/' }); }
  if (versions) for (const v of versions) {
    if (!isObj(v) || !bool(v.is_working, true)) continue;
    const url = str(v.video_url);
    if (!url.startsWith('https://') || seen.has(url)) continue;
    seen.add(url);
    let label = str(v.label).trim();
    if (!label) label = 'Site player';
    out.push({ label, dub: label.toLowerCase().includes('dub'), url, referer: BASE + '/' });
  }
  if (!out.length) throw new Error('AnimeFlixer did not provide a player');
  return out;
}

module.exports = { id: 'animeflixer', name: 'AnimeFlixer', adult: false, search, episodes, options };
