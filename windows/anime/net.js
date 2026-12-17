'use strict';
/*
 * HTTP and stream-finding helpers shared by every anime site.
 * Port of the Android AnimeNet class. Everything here runs in the main process (no CORS limits).
 *
 * Shapes used across the anime code:
 *   Entry  { title, url, thumb }
 *   Ep     { name, url, number }
 *   Option { label, dub, url, referer }
 *   Stream { url, headers: {}, subs: [{ url, label }] }
 */
const cheerio = require('cheerio');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';

let webResolver = null;          // (pageUrl, timeoutMs) -> { url, headers, subs } | null   (set by main.js: the hidden-window sniffer)
function setWebResolver(fn) { webResolver = fn; }

// ---- sites that ask the person to prove they are human (Cloudflare, DDoS-Guard)
// main.js provides: solver(url) opens the check window and resolves when it is passed; chFetch is the browser-grade fetch that
// shares the window's cookies (same engine, same cookies, same identity, so the pass is accepted).
let solver = null, chFetch = null;
const chHosts = new Set();
function setChallenge(solveFn, fetchFn, hasCookies) { solver = solveFn; chFetch = fetchFn; hasCookiesFn = hasCookies; }
let hasCookiesFn = null;
const hostOf = (u) => { try { return new URL(u).hostname; } catch (e) { return ''; } };

function looksBlocked(status, headers, body) {
  if (status !== 403 && status !== 503 && status !== 429) return false;
  if (headers && headers.get && /challenge/i.test(headers.get('cf-mitigated') || '')) return true;
  return /just a moment|cf-chl|challenge-platform|attention required|checking your browser|ddos-guard|enable javascript and cookies/i.test(String(body).slice(0, 6000));
}

async function once(url, o, viaBrowser) {
  const headers = Object.assign(viaBrowser ? {} : { 'User-Agent': UA }, o.headers || {});
  const init = { method: o.method || 'GET', headers, body: o.body, redirect: 'follow', signal: AbortSignal.timeout(o.timeoutMs || 25000) };
  if (viaBrowser) init.credentials = 'include';
  const r = await (viaBrowser ? chFetch : fetch)(url, init);
  const body = await r.text();
  return { r, body };
}

async function request(url, opts) {
  const o = opts || {};
  const host = hostOf(url);
  let viaBrowser = !!(chFetch && chHosts.has(host));
  let { r, body } = await once(url, o, viaBrowser);
  if (looksBlocked(r.status, r.headers, body) && solver && chFetch) {
    // a pass from an earlier run may still be saved; otherwise ask the person
    let ok = false;
    if (!viaBrowser && hasCookiesFn && await hasCookiesFn(url)) {
      chHosts.add(host);
      ({ r, body } = await once(url, o, true));
      ok = !looksBlocked(r.status, r.headers, body);
    }
    if (!ok) {
      await solver(url);
      chHosts.add(host);
      ({ r, body } = await once(url, o, true));
    }
  }
  if (!r.ok) throw new Error('HTTP ' + r.status + ' for ' + url);
  return body;
}

/** GET a page as text. Throws "HTTP code for url" when the site says no. */
function get(url, headers) { return request(url, { headers }); }

/** POST a form (application/x-www-form-urlencoded). */
function post(url, form, headers) {
  const body = new URLSearchParams(form || {}).toString();
  return request(url, { method: 'POST', body, headers: Object.assign({ 'Content-Type': 'application/x-www-form-urlencoded' }, headers || {}) });
}

/** POST JSON. */
function postJson(url, obj, headers) {
  return request(url, { method: 'POST', body: JSON.stringify(obj || {}), headers: Object.assign({ 'Content-Type': 'application/json' }, headers || {}) });
}

async function getJson(url, headers) { return JSON.parse(await get(url, headers)); }

const enc = (s) => encodeURIComponent(s == null ? '' : s);

function origin(url) { try { return new URL(url).origin; } catch (e) { return url; } }

/** host + https check used by the stricter scrapers. */
function sameSite(url, host) {
  try { const u = new URL(url); return u.protocol === 'https:' && u.hostname === host && !u.username && !u.password; } catch (e) { return false; }
}

/** An address resolved against a page (like jsoup's absUrl). Empty when there is nothing to resolve. */
function abs(href, base) {
  if (!href) return '';
  try { return new URL(href, base).toString(); } catch (e) { return ''; }
}

/** Parse a page with a CSS-selector API (jsoup replacement). */
function load(html) { return cheerio.load(html || ''); }

function isDirect(url) {
  const p = String(url || '').split(/[?#]/)[0].toLowerCase();
  return p.endsWith('.m3u8') || p.endsWith('.mp4');
}

/** First number matched by group 1 of the pattern, or -1. */
function number(re, text) {
  const m = re.exec(text == null ? '' : String(text));
  if (m) { const n = parseFloat(m[1]); if (!isNaN(n)) return n; }
  return -1;
}

/** Keeps the items a check approves, up to 4 checks at a time, in the original order. Failed checks drop the item. */
async function filterParallel(items, check) {
  const out = new Array(items.length).fill(false);
  let next = 0;
  async function worker() {
    while (next < items.length) {
      const i = next++;
      try { out[i] = !!(await check(items[i])); } catch (e) { out[i] = false; }
    }
  }
  await Promise.all([worker(), worker(), worker(), worker()]);
  return items.filter((x, i) => out[i]);
}

// ------------------------------------------------------------------ packed JS (p.a.c.k.e.r)
const ALPHABET = '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ';
const PACKED = /\}\('((?:[^'\\]|\\.)*)',\s*(\d+),\s*(\d+),\s*'((?:[^'\\]|\\.)*)'\.split\('\|'\)/g;

function decodeWord(v, radix) {
  let n = 0;
  for (const ch of v) {
    const d = ALPHABET.indexOf(ch);
    if (d < 0 || d >= radix) return -1;
    n = n * radix + d;
  }
  return n;
}

/** Many embed players hide their stream URL inside one of these packed scripts. */
function unpackAll(js) {
  const out = [];
  PACKED.lastIndex = 0;
  let m;
  while ((m = PACKED.exec(js || '')) !== null) {
    const payload = m[1].replace(/\\'/g, "'").replace(/\\\\/g, '\\');
    const radix = parseInt(m[2], 10);
    if (!(radix >= 2 && radix <= 62)) continue;
    const words = m[4].split('|');
    out.push(payload.replace(/\b\w+\b/g, (tok) => {
      const idx = decodeWord(tok, radix);
      return idx >= 0 && idx < words.length && words[idx] ? words[idx] : tok;
    }));
  }
  return out;
}

const STREAM = /https?:\/\/[^\s"'<>\\)]+?\.(?:m3u8|mp4)(?:\?[^\s"'<>\\)]*)?/gi;
const EMBED = /https?:\/\/[^\s"'<>\\]+\/(?:v|e|embed|player)\/[A-Za-z0-9_-]{6,}[^\s"'<>\\]*/gi;

function findStreamUrl(text) {
  const cleaned = String(text || '').replace(/\\\//g, '/').replace(/&amp;/g, '&');
  STREAM.lastIndex = 0;
  let first = null, m;
  while ((m = STREAM.exec(cleaned)) !== null) {
    if (m[0].toLowerCase().includes('.m3u8')) return m[0];
    if (first == null) first = m[0];
  }
  return first;
}

const SUB_OBJ = /\{[^{}]*\}/g;
const SUB_URL = /"(?:file|src|url)"\s*:\s*"([^"]+?\.(?:vtt|srt|ass)(?:\?[^"]*)?)"/i;
const SUB_LABEL = /"(?:label|lang|language|name)"\s*:\s*"([^"]*)"/i;

/** Subtitle tracks listed in a player's JSON (jwplayer / plyr style "tracks": [{file, label}]). */
function findSubtitles(text, base) {
  const out = [];
  const t = String(text || '').replace(/\\\//g, '/').replace(/&amp;/g, '&');
  SUB_OBJ.lastIndex = 0;
  let o;
  while ((o = SUB_OBJ.exec(t)) !== null && out.length < 12) {
    const u = SUB_URL.exec(o[0]);
    if (!u) continue;
    const l = SUB_LABEL.exec(o[0]);
    out.push({ url: abs(u[1], base) || u[1], label: l ? l[1] : '' });
  }
  return out;
}

/** Opens an embed page and looks for a direct stream: HTML, unpacked scripts, then nested iframes (2 levels). */
async function resolveEmbed(pageUrl, referer, depth) {
  const html = await get(pageUrl, { Referer: referer });
  const texts = [html].concat(unpackAll(html));
  for (const t of texts) {
    const s = findStreamUrl(t);
    if (!s) continue;
    const o = origin(pageUrl);
    const st = { url: s, headers: { Referer: o + '/', Origin: o }, subs: [] };
    for (const tx of texts) st.subs.push(...findSubtitles(tx, pageUrl));
    return st;
  }
  if ((depth || 0) < 2) {
    const $ = load(html);
    const next = new Set();
    $('iframe[src], iframe[data-src]').each((i, e) => {
      const u = abs($(e).attr('src'), pageUrl);
      next.add(u || abs($(e).attr('data-src'), pageUrl));
    });
    $('[data-embed], [data-video], [data-url], [data-link]').each((i, e) => {
      for (const a of ['data-embed', 'data-video', 'data-url', 'data-link']) {
        const u = abs($(e).attr(a), pageUrl);
        if (u.startsWith('http')) next.add(u);
      }
    });
    EMBED.lastIndex = 0;
    const flat = html.replace(/\\\//g, '/');
    let m;
    while ((m = EMBED.exec(flat)) !== null) next.add(m[0]);
    for (const c of next) {
      if (!c || !c.startsWith('http') || c === pageUrl) continue;
      try { return await resolveEmbed(c, pageUrl, (depth || 0) + 1); } catch (e) { /* next one */ }
    }
  }
  throw new Error('No playable stream found on ' + origin(pageUrl));
}

/** Last resort: load the page in a hidden window and watch its requests (players that build the URL with JS). */
async function webResolve(pageUrl) {
  if (!webResolver) throw new Error('Not ready');
  const f = await webResolver(pageUrl, 25000);
  if (!f || !f.url) throw new Error('The player did not reveal a stream');
  return { url: f.url, headers: Object.assign({}, f.headers || {}), subs: (f.subs || []).slice() };
}

/** MegaPlay / VidWish style players: the page only holds an id, the playlist comes from a small JSON call. */
async function megaplay(pageUrl, referer) {
  const html = await get(pageUrl, { Referer: referer });
  const m = /data-id\s*=\s*["']([A-Za-z0-9_-]+)["']/.exec(html);
  if (!m) throw new Error('Player page has no id');
  const o = origin(pageUrl);
  const json = await get(o + '/stream/getSources?id=' + m[1], { Referer: pageUrl, 'X-Requested-With': 'XMLHttpRequest', Accept: 'application/json, text/plain, */*' });
  const url = findStreamUrl(json);
  if (!url) throw new Error('Player gave no playlist');
  return { url, headers: { Referer: o + '/', Origin: o }, subs: findSubtitles(json, pageUrl) };
}
const isMegaplay = (u) => /megaplay|vidwish/i.test(origin(u));

/** Asks a list of likely JSON endpoints in turn and returns the first one that contains a stream address, or null. */
async function probe(urls, headers, base) {
  for (const u of urls) {
    try {
      const body = await get(u, headers);
      const s = findStreamUrl(body);
      if (!s) continue;
      const o = origin(base);
      return { url: s, headers: { Referer: o + '/', Origin: o }, subs: findSubtitles(body, base) };
    } catch (e) { /* next */ }
  }
  return null;
}

/** Embed page or direct file to a playable stream: direct, known players, HTML scraping, then the hidden window. */
async function toStream(url, referer) {
  if (isDirect(url)) return { url, headers: { Referer: referer, Origin: origin(referer) }, subs: [] };
  if (isMegaplay(url)) { try { return await megaplay(url, referer); } catch (e) { /* fall through */ } }
  try { return await resolveEmbed(url, referer, 0); }
  catch (first) {
    try { return await webResolve(url); } catch (second) { throw new Error(first.message + ' (the player window found nothing either)'); }
  }
}

module.exports = {
  UA, setWebResolver, setChallenge, request, get, post, postJson, getJson, enc, origin, sameSite, abs, load,
  megaplay, probe, isDirect, number, filterParallel, unpackAll, findStreamUrl, findSubtitles, resolveEmbed, webResolve, toStream
};
