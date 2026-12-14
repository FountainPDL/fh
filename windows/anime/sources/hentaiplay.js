'use strict';
/** hentaiplay.net (18+). Every post is one episode with a direct MP4. */
const net = require('../net');
const { blocked } = require('./adult');

const HOST = 'hentaiplay.net';
const BASE = 'https://' + HOST;
const EPNUM = /\bepisode\s+(\d+(?:\.\d+)?)/i;

const txt = (e) => e.text().replace(/\s+/g, ' ').trim();

function path(url, re) {
  try {
    const u = new URL(url);
    return net.sameSite(url, HOST) && !/\?/.test(url.split('#')[0]) && re.test(u.pathname);
  } catch (e) { return false; }
}
const isPost = (u) => path(u, /^\/[^/]+\/$/);
const isSeries = (u) => path(u, /^\/episode-list\/[^/]+\/$/);

function tags($, e) {
  const t = [];
  e.find('a[rel=tag][href*="/genre/"]').each((i, a) => { const s = txt($(a)); if (s) t.push(s); });
  return t;
}

function catalog($, base) {
  const cards = $('div.item.item-post');
  if (!cards.length && !$('.post.no-results').length && !$('.loop-content').length)
    throw new Error('HentaiPlay catalog markup not found');
  const out = new Map();
  cards.each((i, el) => {
    const card = $(el);
    const link = card.find('a.clip-link[href]').first();
    if (!link.length) return;
    const url = net.abs(link.attr('href'), base), title = (link.attr('title') || '').trim();
    const t = tags($, card);
    if (!isPost(url) || !title || !t.length) return;
    t.push(title);
    if (blocked(t)) return;
    const img = card.find('img[src]').first();
    const cover = img.length ? net.abs(img.attr('src'), base) : '';
    if (!out.has(url)) out.set(url, { title, url, thumb: cover.startsWith('https://') ? cover : null });
  });
  return Array.from(out.values());
}

async function latest(page) {
  const url = BASE + '/hentai/episodes/' + (page <= 1 ? '' : 'page/' + page + '/');
  return catalog(net.load(await net.get(url)), url);
}

async function search(q) {
  if (!q.trim() || blocked(q)) return [];
  const url = BASE + '/?s=' + net.enc(q.trim());
  return catalog(net.load(await net.get(url)), url);
}

async function checked(url) {
  if (!isPost(url)) throw new Error('Invalid HentaiPlay episode URL');
  const $ = net.load(await net.get(url));
  const post = $('div.post[id^="post-"]:not(.item)').first();
  if (!post.length) throw new Error('HentaiPlay episode metadata not found');
  const t = tags($, post);
  if (!t.length) throw new Error('HentaiPlay episode tags not found');
  $('h1.entry-title').each((i, h) => { t.push($(h).text()); });
  if (blocked(t)) throw new Error('Blocked: this episode is tagged as depicting minors');
  return $;
}

function nextSeries($, base, seriesUrl) {
  const n = $('.wp-pagenavi a.nextpostslink[href], link[rel=next][href]').first();
  if (!n.length) return null;
  const next = net.abs(n.attr('href'), base);
  try {
    const u = new URL(next);
    const root = new URL(seriesUrl).pathname;
    const re = new RegExp('^' + root.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + 'page/\\d+/$');
    if (net.sameSite(next, HOST) && !/\?/.test(next.split('#')[0]) && re.test(u.pathname)) return next;
  } catch (e) { /* ignored */ }
  return null;
}

async function episodes(s) {
  const $ = await checked(s.url);
  const sm = $('.seriesmetatop a[href]').first();
  const series = sm.length ? net.abs(sm.attr('href'), s.url) : null;
  if (series == null || !isSeries(series)) {
    return [{ name: s.title, url: s.url, number: Math.max(1, net.number(EPNUM, s.title)) }];
  }
  const eps = new Map();
  const seen = new Set();
  let next = series;
  while (next != null && !seen.has(next) && (seen.add(next), seen.size < 30)) {
    const page = net.load(await net.get(next));
    for (const e of catalog(page, next)) {
      if (!eps.has(e.url)) eps.set(e.url, { name: e.title, url: e.url, number: net.number(EPNUM, e.title) });
    }
    next = nextSeries(page, next, series);
  }
  if (!eps.size) throw new Error('HentaiPlay returned no available episodes');
  return Array.from(eps.values()).sort((x, y) => x.number - y.number);
}

async function options(ep) {
  const $ = await checked(ep.url);
  const src = $('video source[src]').first();
  const url = src.length ? net.abs(src.attr('src'), ep.url) : '';
  if (!url) throw new Error('HentaiPlay did not provide a video');
  if (!net.sameSite(url, 'hentaiplanet.info') || !url.split(/[?#]/)[0].toLowerCase().endsWith('.mp4'))
    throw new Error('HentaiPlay did not provide a supported MP4');
  return [{ label: 'MP4', dub: false, url, referer: BASE + '/' }];
}

module.exports = { id: 'hentaiplay', name: 'HentaiPlay', adult: true, search, latest, episodes, options };
