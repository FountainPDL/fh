'use strict';
/** hentaimama.io (18+). Mirrors come from an admin-ajax endpoint and end in an HLS playlist. */
const net = require('../net');
const { blocked } = require('./adult');

const HOST = 'hentaimama.io';
const BASE = 'https://' + HOST;
const EPNUM = /\b(?:episode|ep)\s*(\d+(?:\.\d+)?)/i;
const SERIES = /^\/tvshows\/[^/]+\/$/;
const EPISODE = /^\/episodes\/[^/]+\/$/;

const txt = (e) => e.text().replace(/\s+/g, ' ').trim();   // jsoup text()

function isPath(url, re) {
  try {
    const u = new URL(url);
    return net.sameSite(url, HOST) && !/\?/.test(url.split('#')[0]) && re.test(u.pathname);
  } catch (e) { return false; }
}

function tags($, root, sel) {
  const t = [];
  root.find(sel).each((i, e) => { const s = txt($(e)); if (s) t.push(s); });
  return t;
}

async function series(url) {
  if (!isPath(url, SERIES)) throw new Error('Invalid HentaiMama series URL');
  return net.load(await net.get(url));
}

function validate($) {
  const t = tags($, $.root(), '.dsc-genres a[rel=tag]');
  if (!t.length) throw new Error('HentaiMama did not provide content tags');
  return t;
}

function cover($, img, base) {
  if (!img || !img.length) return null;
  const s = net.abs(img.attr('src'), base);
  return s.startsWith('https://' + HOST + '/') ? s : null;
}

async function latest(page) {
  const url = page <= 1 ? BASE + '/tvshows/' : BASE + '/tvshows/page/' + page + '/';
  const $ = net.load(await net.get(url));
  const items = new Map();
  $('article.item.tvshows').each((i, el) => {
    const card = $(el);
    const link = card.find('.data h3 a[href]').first();
    if (!link.length) return;
    const u = net.abs(link.attr('href'), url), title = txt(link);
    if (!isPath(u, SERIES) || !title || items.has(u)) return;
    items.set(u, { title, url: u, thumb: cover($, card.find('.poster img').first(), url) });
  });
  return net.filterParallel(Array.from(items.values()), async (e) => {
    const t = validate(await series(e.url));
    t.push(e.title);
    return !blocked(t);
  });
}

async function search(q) {
  if (!q.trim() || blocked(q)) return [];
  const url = BASE + '/?s=' + net.enc(q.trim());
  const $ = net.load(await net.get(url));
  const items = new Map();
  $('article.series-card').each((i, el) => {
    const card = $(el);
    const link = card.find('.sc-title a[href]').first();
    if (!link.length) return;
    const u = net.abs(link.attr('href'), url), title = txt(link);
    const t = tags($, card, '.sc-genres a[rel=tag]');
    if (!isPath(u, SERIES) || !title || !t.length) return;
    t.push(title);
    if (blocked(t)) return;
    if (!items.has(u)) items.set(u, { title, url: u, thumb: cover($, card.find('.sc-poster img').first(), url) });
  });
  return Array.from(items.values());
}

async function episodes(s) {
  const $ = await series(s.url);
  const t = validate($);
  const h = $('h1.dsc-title').first();
  if (h.length) t.push(h.text());
  if (blocked(t)) throw new Error('Blocked: this title is tagged as depicting minors');
  const out = new Map();
  $('.dt-se-list a.dt-se-item[href]').each((i, el) => {
    const a = $(el);
    const url = net.abs(a.attr('href'), s.url);
    if (!isPath(url, EPISODE)) return;
    const te = a.find('.dt-se-title').first(), ne = a.find('.dt-se-num').first();
    const title = te.length ? txt(te) : '';
    const num = ne.length && txt(ne) ? txt(ne) : title;
    if (!out.has(url)) out.set(url, { name: title || num, url, number: net.number(EPNUM, num) });
  });
  if (!out.size) throw new Error('HentaiMama returned no available episodes');
  return Array.from(out.values()).sort((x, y) => x.number - y.number);
}

async function options(ep) {
  if (!isPath(ep.url, EPISODE)) throw new Error('Invalid HentaiMama episode URL');
  const $ = net.load(await net.get(ep.url));
  const tg = tags($, $.root(), '.ep-genres a[rel=tag]');
  if (!tg.length) throw new Error('HentaiMama episode tags not found');
  if (blocked(tg)) throw new Error('Blocked: this episode is tagged as depicting minors');
  let post = null;
  const dl = $('#dt-dl-modal[data-post]').first();
  if (dl.length && /^\d+$/.test(dl.attr('data-post'))) post = dl.attr('data-post');
  if (post == null) { const m = /"episode":"(\d+)"/.exec($.html()); if (m) post = m[1]; }
  if (post == null) throw new Error('HentaiMama episode id not found');
  const out = [];
  const seen = new Set();
  $('.dt-mi-tabs a[href^="#option-"]').each((i, el) => {
    const a = $(el);
    const raw = a.attr('href').substring('#option-'.length);
    if (!/^[+-]?\d+$/.test(raw)) return;
    const idx = parseInt(raw, 10);
    if (seen.has(idx)) return;
    seen.add(idx);
    const label = txt(a);
    out.push({ label: label || 'Mirror ' + idx, dub: false, url: 'hentaimama-mirror:' + post + ':' + idx, referer: ep.url });
  });
  if (!out.length) throw new Error('HentaiMama did not list any mirrors');
  return out;
}

async function resolve(o) {
  if (!o.url.startsWith('hentaimama-mirror:')) return net.toStream(o.url, o.referer);
  const p = o.url.split(':');
  const post = p[1];
  const index = parseInt(p[2], 10);
  if (isNaN(index)) throw new Error('For input string: "' + p[2] + '"');
  const response = await net.post(BASE + '/wp-admin/admin-ajax.php',
    { action: 'get_player_contents', a: post, i: String(index) }, { Referer: o.referer });
  let html;
  try { const v = JSON.parse(response)[index - 1]; html = v == null ? '' : String(v); } catch (e) { html = ''; }
  let embed = '';
  if (html) { const ifr = net.load(html)('iframe[src]').first(); if (ifr.length) embed = net.abs(ifr.attr('src'), BASE + '/'); }
  if (!net.sameSite(embed, HOST) || !embed.includes('dt_embed=hls')) throw new Error('HentaiMama mirror is empty');
  const page = (await net.get(embed, { Referer: o.referer })).replace(/\\\//g, '/');
  const m = /"file"\s*:\s*"([^"]+?\.m3u8)"/.exec(page);
  if (!m) throw new Error('HentaiMama mirror has no supported HLS stream');
  const url = m[1];
  if (!net.sameSite(url, 'hentaidoge.org')) throw new Error('HentaiMama mirror uses an unknown host');
  return { url, headers: { Referer: BASE + '/' }, subs: [] };
}

module.exports = { id: 'hentaimama', name: 'HentaiMama', adult: true, search, latest, episodes, options, resolve };
