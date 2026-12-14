'use strict';
const net = require('../net');

const BASE = 'https://anikototv.to';
const EP_TAIL = /\/ep-[A-Za-z0-9._-]+\/?$/;

const str = (v) => (v == null ? '' : String(v));
function pf(s) { return /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(s) ? parseFloat(s) : -1; }

async function seriesId(seriesUrl) {
  const $ = net.load(await net.get(seriesUrl, null));
  const id = $('#watch-main[data-id]').first().attr('data-id') || '';
  if (!/^\d+$/.test(id)) throw new Error('Anikoto did not provide a series ID');
  return id;
}

function ajax(body, what) {
  let o;
  try {
    o = JSON.parse(body);
    if (o === null || typeof o !== 'object' || Array.isArray(o)) throw new SyntaxError('not an object');
  } catch (e) { throw new Error('Anikoto sent an unexpected answer for ' + what); }
  if ((parseInt(o.status, 10) || 0) !== 200) throw new Error('Anikoto could not load ' + what);
  return str(o.result);
}

async function search(q) {
  const $ = net.load(await net.get(BASE + '/search?keyword=' + net.enc(String(q).trim()), null));
  const out = new Map();
  $('.item .info a.name.d-title[href]').each((i, el) => {
    const link = $(el);
    const href = net.abs(link.attr('href'), BASE);
    let path;
    try { path = decodeURIComponent(new URL(href).pathname); } catch (e) { return; }
    path = path.replace(EP_TAIL, '');
    if (!path.startsWith('/watch/')) return;
    const title = link.text().trim();
    if (!title) return;
    const inner = link.closest('.inner');
    const img = inner.length ? inner.find('.poster img[src]').first() : null;
    const url = BASE + path;
    if (!out.has(url)) out.set(url, { title, url, thumb: img && img.length ? net.abs(img.attr('src'), BASE) : null });
  });
  return [...out.values()];
}

async function episodes(series) {
  const id = await seriesId(series.url);
  const html = ajax(await net.get(BASE + '/ajax/episode/list/' + id,
    { 'X-Requested-With': 'XMLHttpRequest', Referer: series.url }), 'episodes');
  const $ = net.load(html);
  const eps = [];
  $('a[data-id][data-slug][data-num]').each((i, el) => {
    const a = $(el);
    const num = (a.attr('data-num') || '').trim();
    const t = a.find('.d-title').first();
    const title = t.length ? t.text().trim() : '';
    const name = 'Episode ' + num + (title && title !== 'Episode ' + num ? ' - ' + title : '');
    eps.push({ name, url: series.url.replace(/\/+$/, '') + '/ep-' + (a.attr('data-slug') || ''), number: pf(num) });
  });
  if (!eps.length) throw new Error('Anikoto returned no episodes');
  return eps;
}

async function options(ep) {
  const cut = ep.url.lastIndexOf('/ep-');
  if (cut < 0) throw new Error('Bad Anikoto episode URL');
  const slug = ep.url.substring(cut + 4).replace(/\/+$/, '');
  const seriesUrl = ep.url.substring(0, cut);
  const id = await seriesId(seriesUrl);
  const h = { 'X-Requested-With': 'XMLHttpRequest', Referer: ep.url };
  const eps = ajax(await net.get(BASE + '/ajax/episode/list/' + id, h), 'episodes');
  let ids = null;
  const $e = net.load(eps);
  $e('a[data-slug][data-ids]').each((i, el) => {
    if ($e(el).attr('data-slug') === slug) { ids = $e(el).attr('data-ids') || ''; return false; }
  });
  if (ids == null || !ids) throw new Error('Anikoto has no servers for this episode');
  const servers = ajax(await net.get(BASE + '/ajax/server/list?servers=' + net.enc(ids), h), 'servers');
  const $ = net.load(servers);
  const out = [];
  $('.servers .type[data-type] li[data-link-id]').each((i, el) => {
    const li = $(el);
    const type = li.parent().parent();
    const t = type.length ? (type.attr('data-type') || '') : '';
    if (t !== 'sub' && t !== 'dub') return;
    const linkId = (li.attr('data-link-id') || '').trim(), label = li.text().trim();
    if (!linkId || !label) return;
    out.push({ label: t.toUpperCase() + ' ' + label, dub: t === 'dub', url: 'anikoto-link:' + linkId, referer: ep.url });
  });
  if (!out.length) throw new Error('Anikoto returned no servers');
  return out;
}

async function resolve(o) {
  if (!o.url.startsWith('anikoto-link:')) return net.toStream(o.url, o.referer);
  const linkId = o.url.substring('anikoto-link:'.length);
  let data;
  const body = await net.get(BASE + '/ajax/server?get=' + net.enc(linkId),
    { 'X-Requested-With': 'XMLHttpRequest', Referer: o.referer });
  try {
    data = JSON.parse(body);
    if (data === null || typeof data !== 'object' || Array.isArray(data)) throw new SyntaxError('not an object');
  } catch (e) { throw new Error('Anikoto sent an unexpected answer'); }
  const res = data.result && typeof data.result === 'object' && !Array.isArray(data.result) ? data.result : null;
  const embed = res ? str(res.url) : '';
  if ((parseInt(data.status, 10) || 0) !== 200 || !embed.startsWith('https://')) throw new Error('Anikoto server unavailable');
  return net.toStream(embed, o.referer);
}

module.exports = { id: 'anikoto', name: 'Anikoto', adult: false, search, episodes, options, resolve };
