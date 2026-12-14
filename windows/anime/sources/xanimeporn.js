'use strict';
/** xanimeporn.com (18+). Episodes are posts; the download buttons redirect to direct MP4 files. */
const net = require('../net');
const { blocked } = require('./adult');

const HOST = 'xanimeporn.com';
const BASE = 'https://' + HOST;
const EPNUM = /\bepisode\s+(\d+(?:\.\d+)?)/i;
const QUALITY = /(\d+)p/i;

const txt = (e) => e.text().replace(/\s+/g, ' ').trim();

function isPost(url) {
  try {
    const u = new URL(url);
    return net.sameSite(url, HOST) && /^\/[^/]+\/$/.test(u.pathname) && !/\?/.test(url.split('#')[0]);
  } catch (e) { return false; }
}

function tags($) {
  const t = [];
  $('#cat-tag a[rel=tag]').each((i, e) => { t.push(txt($(e))); });
  return t;
}

function blockedPost($) {
  const t = tags($);
  if (!t.length) throw new Error('XAnimePorn did not provide content tags');
  $('h1').each((i, h) => { t.push(txt($(h))); });
  return blocked(t);
}

async function post(url) {
  if (!isPost(url)) throw new Error('Invalid XAnimePorn episode URL');
  return net.load(await net.get(url));
}

async function catalog(url) {
  const $ = net.load(await net.get(url));
  if (!$('ul.listing-videos').length) throw new Error('XAnimePorn catalog markup was not found');
  const items = new Map();
  $('ul.listing-videos > li').each((i, el) => {
    const card = $(el);
    const link = card.find('a[href][title]').first();
    if (!link.length) return;
    const u = net.abs(link.attr('href'), url), title = (link.attr('title') || '').trim();
    if (!isPost(u) || !title || blocked(title) || items.has(u)) return;
    const img = card.find('img').first();
    let cover = '';
    if (img.length) { const lazy = net.abs(img.attr('data-lazy-src'), url); cover = lazy || net.abs(img.attr('src'), url); }
    items.set(u, { title, url: u, thumb: cover.startsWith('https://') ? cover : null });
  });
  return net.filterParallel(Array.from(items.values()), async (e) => !blockedPost(await post(e.url)));
}

const latest = (page) => catalog(BASE + '/page/' + Math.max(1, page) + '/?filtre=date');

async function search(q) {
  if (!q.trim() || blocked(q)) return [];
  return catalog(BASE + '/page/1/?s=' + net.enc(q.trim()));
}

async function episodes(s) {
  const $ = await post(s.url);
  if (blockedPost($)) throw new Error('Blocked: this episode is tagged as depicting minors');
  const eps = new Map();
  $('.su-tabs-pane[data-title=Episodes] a[href]').each((i, el) => {
    const a = $(el);
    const url = net.abs(a.attr('href'), s.url), label = txt(a);
    if (!isPost(url) || !label || blocked(label) || eps.has(url)) return;
    eps.set(url, { name: label, url, number: net.number(EPNUM, label) });
  });
  let list = Array.from(eps.values());
  if (!list.length) list.push({ name: s.title, url: s.url, number: Math.max(1, net.number(EPNUM, s.title)) });
  list = await net.filterParallel(list, async (e) => e.url === s.url || !blockedPost(await post(e.url)));
  if (!list.length) throw new Error('XAnimePorn returned no available episodes');
  return list.sort((x, y) => x.number - y.number);
}

const q = (l) => { const m = QUALITY.exec(l); return m ? parseInt(m[1], 10) : 0; };

async function options(ep) {
  const $ = await post(ep.url);
  if (blockedPost($)) throw new Error('Blocked: this episode is tagged as depicting minors');
  const out = [];
  const seen = new Set();
  $('.su-tabs-pane[data-title=Downloads] a[href]').each((i, el) => {
    const a = $(el);
    const url = net.abs(a.attr('href'), ep.url), label = txt(a);
    try {
      const u = new URL(url);
      if (!net.sameSite(url, 'videos.xanimeporn.com') || u.pathname !== '/download.php' || !label) return;
    } catch (e) { return; }
    if (!seen.has(url)) { seen.add(url); out.push({ label, dub: false, url, referer: ep.url }); }
  });
  if (!out.length) throw new Error('XAnimePorn did not provide downloadable video links');
  return out.sort((x, y) => q(y.label) - q(x.label));
}

async function resolve(o) {
  const r = await fetch(o.url, {
    headers: { 'User-Agent': net.UA, Referer: o.referer }, redirect: 'follow', signal: AbortSignal.timeout(25000)
  });
  try {
    if (!r.ok) throw new Error('XAnimePorn video returned HTTP ' + r.status);
    const fin = r.url;
    const type = r.headers.get('content-type') || '';
    if (!net.sameSite(fin, 'download.xanimeporn.com') || !fin.split(/[?#]/)[0].toLowerCase().endsWith('.mp4')
      || type.split(';')[0].trim() !== 'video/mp4') throw new Error('XAnimePorn did not return a direct MP4');
    return { url: fin, headers: { Referer: o.referer }, subs: [] };
  } finally {
    try { if (r.body) await r.body.cancel(); } catch (e) { /* ignore */ }
  }
}

module.exports = { id: 'xanimeporn', name: 'XAnimePorn', adult: true, search, latest, episodes, options, resolve };
