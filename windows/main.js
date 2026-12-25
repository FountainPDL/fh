'use strict';
/*
 * Fountain Home for Windows: main process.
 * Jobs: the window, saving data, finding the real video behind an embed page (like the Android
 * StreamResolver), downloading with ffmpeg, subtitles, and a few file dialogs.
 * The page you see (renderer) never gets Node access; it only talks through preload.js.
 */
const { app, BrowserWindow, ipcMain, shell, dialog, session, Menu, powerSaveBlocker, Notification } = require('electron');
const path = require('path');
const fs = require('fs');
const { spawn } = require('child_process');
const zlib = require('zlib');
const animeNet = require('./anime/net');
const lookup = require('./anime/lookup');
const adult = require('./anime/sources/adult');
const challenge = require('./anime/challenge');

const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36';
const REPO = 'FountainPDL/fh';

let ffmpegPath = null;
try {
  ffmpegPath = require('ffmpeg-static');
  if (ffmpegPath) ffmpegPath = ffmpegPath.replace('app.asar' + path.sep, 'app.asar.unpacked' + path.sep);
} catch (e) { ffmpegPath = null; }

// ------------------------------------------------------------------ ad blocking (same list as the Android app)
const AD_HOSTS = [
  'doubleclick.net', 'googlesyndication.com', 'googleadservices.com', 'adservice.google.com',
  'outbrain.com', 'taboola.com', 'exoclick.com', 'juicyads.com', 'trafficjunky.net',
  'popads.net', 'popcash.net', 'adsterra.com', 'highperformanceformat.com',
  'profitableratecpm.com', 'propellerads.com', 'propellerclick.com', 'criteo.com',
  'media.net', 'pubmatic.com', 'appnexus.com', 'clickadu.com', 'coinzilla.com',
  'adfoc.us', 'bc.vc', 'shorte.st', 'ouo.io', 'linkvertise.com', 'onclickalgo.com',
  'adnium.com', 'clickagy.com', 'smartadserver.com', 'yllix.com', 'adcash.com',
  'revcontent.com', 'mgid.com', 'zedo.com', 'adroll.com', 'hilltopads.net',
  'adskeeper.com', 'monetag.com', 'a-ads.com', 'realsrv.com', 'tsyndicate.com',
  'ad-maven.com', 'admaven.com'
];
function isAdHost(host) {
  host = (host || '').toLowerCase();
  return AD_HOSTS.some((b) => host === b || host.endsWith('.' + b));
}
function sameSite(a, b) {
  const t = (h) => (h || '').toLowerCase().split('.').slice(-2).join('.');
  return t(a) === t(b);
}
function hostOf(u) { try { return new URL(u).hostname; } catch (e) { return ''; } }

// ------------------------------------------------------------------ saved data
const userData = () => app.getPath('userData');
const storeFile = () => path.join(userData(), 'store.json');
const errFile = () => path.join(userData(), 'error-log.txt');

/** Adds one entry to the error log (newest last, kept to about 200 KB). Never throws. */
function logError(where, err) {
  try {
    const stamp = new Date().toISOString().replace('T', ' ').slice(0, 19);
    const text = (err && err.stack) ? err.stack : String(err);
    let old = '';
    try { old = fs.readFileSync(errFile(), 'utf8'); } catch (e) { /* none yet */ }
    let all = old + (old ? '\n' : '') + '=== ERROR ' + stamp + ' (' + where + ') ===\n' + text.split('\n').slice(0, 25).join('\n') + '\n';
    if (all.length > 200000) { all = all.slice(all.length - 200000); const i = all.indexOf('\n=== '); if (i > 0) all = all.slice(i + 1); }
    fs.writeFileSync(errFile(), all);
  } catch (e) { /* ignore */ }
}
process.on('uncaughtException', (err) => { logError('main process', err); });
process.on('unhandledRejection', (err) => { logError('main process (promise)', err); });
const dlFile = () => path.join(userData(), 'downloads.json');

function readJson(file, fallback) {
  try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch (e) { return fallback; }
}
function writeJson(file, obj) {
  const tmp = file + '.tmp';
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(tmp, JSON.stringify(obj));
  fs.renameSync(tmp, file);
}

// ------------------------------------------------------------------ window
let win = null;

function createWindow() {
  win = new BrowserWindow({
    icon: path.join(__dirname, 'build', 'icon.png'),
    width: 1360, height: 860, minWidth: 900, minHeight: 600,
    backgroundColor: '#0e0e12', title: 'Fountain Home', autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true
    }
  });
  Menu.setApplicationMenu(null);
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:/i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('file:')) e.preventDefault(); });
  win.on('closed', () => { win = null; });
}

// Lets the page read video from other websites: adds the Referer the stream wants and CORS answers.
const MEDIA = { referer: '', origin: '' };
const APP_HOST = /(themoviedb\.org|tmdb\.org|anilist\.co|anili\.st|opensubtitles\.org|github\.com|githubusercontent\.com)$/i;

function setupSession() {
  const ses = session.defaultSession;
  ses.webRequest.onBeforeSendHeaders({ urls: ['http://*/*', 'https://*/*'] }, (d, cb) => {
    const h = d.requestHeaders;
    try {
      const host = new URL(d.url).hostname;
      if (MEDIA.referer && !APP_HOST.test(host) && d.resourceType !== 'image') {
        h['Referer'] = MEDIA.referer;
        h['Origin'] = MEDIA.origin;
      }
    } catch (e) { /* ignore */ }
    cb({ requestHeaders: h });
  });
  ses.webRequest.onHeadersReceived({ urls: ['http://*/*', 'https://*/*'] }, (d, cb) => {
    const rh = d.responseHeaders || {};
    try {
      const host = new URL(d.url).hostname;
      if (!APP_HOST.test(host) && (d.resourceType === 'xhr' || d.resourceType === 'media' || d.resourceType === 'other')) {
        for (const k of Object.keys(rh)) if (/^access-control-allow-/i.test(k)) delete rh[k];
        rh['Access-Control-Allow-Origin'] = ['*'];
        rh['Access-Control-Allow-Headers'] = ['*'];
        rh['Access-Control-Allow-Methods'] = ['GET, HEAD, OPTIONS'];
        if (d.method === 'OPTIONS') return cb({ responseHeaders: rh, statusLine: 'HTTP/1.1 200 OK' });
      }
    } catch (e) { /* ignore */ }
    cb({ responseHeaders: rh });
  });
}

// ------------------------------------------------------------------ stream resolver
const CLICK_JS =
  '(function(){try{' +
  "['.jw-icon-display','.vjs-big-play-button','.plyr__control--overlaid','.play-button','.play','#play','button[aria-label=\"Play\"]']" +
  '.forEach(function(s){var e=document.querySelector(s);if(e)e.click();});' +
  "document.querySelectorAll('video').forEach(function(v){v.muted=true;try{v.play();}catch(x){}});" +
  'var d=document.elementFromPoint(window.innerWidth/2,window.innerHeight/2);if(d)d.click();' +
  '}catch(e){}})();';
const SEGMENT = /\.(ts|m4s|aac)(\?|$)/i;
const SUBFILE = /\.(vtt|srt|ass|ssa)(\?|$)/i;

/** Loads an embed page out of sight and reports the first real video address it asks for. */
function resolveStream(embedUrl, timeoutMs) {
  return new Promise((resolve) => {
    const ses = session.fromPartition('resolver-' + Date.now() + '-' + Math.random());
    const w = new BrowserWindow({
      show: false, width: 1280, height: 720,
      webPreferences: { session: ses, sandbox: true, contextIsolation: true, nodeIntegration: false, backgroundThrottling: false, autoplayPolicy: 'no-user-gesture-required' }
    });
    w.webContents.setAudioMuted(true);
    w.webContents.setUserAgent(UA);
    const embedHost = hostOf(embedUrl);
    const subs = [];
    const timers = [];
    let done = false;
    let found = null;

    const finish = (f) => {
      if (done) return;
      done = true;
      timers.forEach(clearTimeout);
      try { w.destroy(); } catch (e) { /* already gone */ }
      ses.clearStorageData().catch(() => {});
      resolve(f);
    };

    w.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    w.webContents.on('will-navigate', (e, url) => { if (!sameSite(hostOf(url), embedHost) || isAdHost(hostOf(url))) e.preventDefault(); });

    ses.webRequest.onBeforeSendHeaders({ urls: ['http://*/*', 'https://*/*'] }, (d, cb) => {
      const url = d.url;
      const low = url.toLowerCase();
      if (isAdHost(hostOf(url))) return cb({ cancel: true });
      if (SUBFILE.test(low) && subs.length < 12) subs.push({ url, label: decodeURIComponent(url.split('?')[0].split('/').pop() || '') });
      const m3u8 = low.includes('.m3u8');
      const mp4 = low.includes('.mp4') && !SEGMENT.test(low);
      if ((m3u8 || mp4) && !done && !found) {
        found = { url, headers: Object.assign({}, d.requestHeaders), subs };
        if (!found.headers['Referer']) found.headers['Referer'] = new URL(embedUrl).origin + '/';
        // players ask for subtitle files around the same time: wait a moment so we see them
        timers.push(setTimeout(() => finish(found), 2500));
        return cb({ cancel: true });
      }
      if (SEGMENT.test(low)) return cb({ cancel: true });   // never load media data here
      cb({ requestHeaders: d.requestHeaders });
    });

    const click = () => {
      if (done || w.isDestroyed()) return;
      try {
        for (const f of w.webContents.mainFrame.framesInSubtree) f.executeJavaScript(CLICK_JS).catch(() => {});
      } catch (e) { /* ignore */ }
    };
    w.webContents.on('did-finish-load', () => { for (let i = 1; i <= 4; i++) timers.push(setTimeout(click, i * 2000)); });
    timers.push(setTimeout(() => finish(found), timeoutMs));
    w.loadURL(embedUrl, { userAgent: UA }).catch(() => {});
  });
}

// ------------------------------------------------------------------ subtitles (OpenSubtitles open search, no key)
const LANG3 = { en: 'eng', es: 'spa', fr: 'fre', de: 'ger', pt: 'por', it: 'ita', ar: 'ara', ru: 'rus', tr: 'tur', id: 'ind', hi: 'hin', ja: 'jpn', ko: 'kor', zh: 'chi', nl: 'dut', pl: 'pol', vi: 'vie', th: 'tha' };

function decodeText(buf) {
  if (buf[0] === 0xEF && buf[1] === 0xBB && buf[2] === 0xBF) buf = buf.subarray(3);
  const s = buf.toString('utf8');
  return s.includes('�') ? buf.toString('latin1') : s;
}

function toVtt(text) {
  if (!text) return null;
  text = text.replace(/\r\n?/g, '\n');
  if (text.trim().startsWith('WEBVTT')) return text;
  if (!text.includes('-->')) return null;
  return 'WEBVTT\n\n' + text.replace(/(\d{2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2');
}

async function getBytes(url, headers) {
  const r = await fetch(url, { headers: Object.assign({ 'User-Agent': UA }, headers || {}), redirect: 'follow' });
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return Buffer.from(await r.arrayBuffer());
}

async function openSubsSearch(url) {
  const h = { 'User-Agent': 'TemporaryUserAgent' };
  const arr = JSON.parse((await getBytes(url, h)).toString('utf8'));
  const found = (Array.isArray(arr) ? arr : []).filter((o) => o && o.SubDownloadLink);
  found.sort((a, b) => (parseInt(b.SubDownloadsCnt, 10) || 0) - (parseInt(a.SubDownloadsCnt, 10) || 0));
  let tried = 0;
  for (const pass of [0, 1]) {                   // without hearing-impaired versions first
    for (const o of found) {
      const hi = o.SubHearingImpaired === '1';
      if ((pass === 0 && hi) || (pass === 1 && !hi)) continue;
      if (tried++ >= 6) return null;
      try {
        let raw = await getBytes(o.SubDownloadLink, h);
        try { raw = zlib.gunzipSync(raw); } catch (e) { /* not zipped */ }
        const t = decodeText(raw);
        if (t.includes('-->')) return t;
      } catch (e) { /* next one */ }
    }
  }
  return null;
}

/** p: { type, tmdbId, imdbId, title, season, episode, lang, pageTracks } -> WebVTT text or null */
async function findSubtitle(p) {
  const lang = p.lang || 'en';
  const l3 = LANG3[lang] || 'eng';
  const base = 'https://rest.opensubtitles.org/search/';
  const ep = Math.max(1, parseInt(p.episode, 10) || 1);
  const se = Math.max(1, parseInt(p.season, 10) || 1);
  // 1. subtitle files the stream page itself loaded
  for (const t of (p.pageTracks || [])) {
    try {
      const txt = toVtt(decodeText(await getBytes(t.url, p.headers)));
      if (txt && (new RegExp('(^|[^a-z])' + lang + '([^a-z]|$)|' + (LANG3[lang] || 'xxx'), 'i').test(t.label || t.url))) return txt;
    } catch (e) { /* next */ }
  }
  // 2. Wyzie, when the user has a key
  if (p.wyzieKey && p.tmdbId && p.type !== 'anime') {
    try {
      let u = 'https://sub.wyzie.io/search?id=' + p.tmdbId + '&language=' + lang + '&format=srt&key=' + encodeURIComponent(p.wyzieKey);
      if (p.type === 'tv') u += '&season=' + se + '&episode=' + ep;
      const arr = JSON.parse(decodeText(await getBytes(u, null)));
      for (const pass of [0, 1]) for (const o of (Array.isArray(arr) ? arr : [])) {
        if (!o || !o.url || (pass === 0 && o.isHearingImpaired)) continue;
        const txt = toVtt(decodeText(await getBytes(o.url, null)));
        if (txt) return txt;
      }
    } catch (e) { /* fall through */ }
  }
  // 3. public lookup
  try {
    let text = null;
    if (p.type === 'anime' || (!p.imdbId && p.title)) {
      const q = encodeURIComponent(String(p.title || '').toLowerCase().replace(/[^\p{L}\p{N} ]/gu, ' ').replace(/\s+/g, ' ').trim()).replace(/\+/g, '%20');
      if (!q) return null;
      text = await openSubsSearch(base + 'episode-' + ep + '/query-' + q + '/season-1/sublanguageid-' + l3).catch(() => null);
      if (!text) text = await openSubsSearch(base + 'episode-' + ep + '/query-' + q + '/sublanguageid-' + l3).catch(() => null);
    } else if (p.imdbId) {
      const n = parseInt(String(p.imdbId).replace('tt', ''), 10);
      if (!n) return null;
      const u = p.type === 'tv'
        ? base + 'episode-' + ep + '/imdbid-' + n + '/season-' + se + '/sublanguageid-' + l3
        : base + 'imdbid-' + n + '/sublanguageid-' + l3;
      text = await openSubsSearch(u).catch(() => null);
    }
    return toVtt(text);
  } catch (e) { return null; }
}

// ------------------------------------------------------------------ downloads (ffmpeg)
let downloads = [];                       // persisted list
const jobs = new Map();                   // key -> { proc, cancelled }
const queue = [];                         // keys waiting
let running = 0;
let maxParallel = 2;

function send(ch, data) { if (win && !win.isDestroyed()) win.webContents.send(ch, data); }
function saveDownloads() { try { writeJson(dlFile(), downloads); } catch (e) { /* ignore */ } }
function update(item, patch) { Object.assign(item, patch); saveDownloads(); send('dl:update', item); }
const safe = (s) => String(s || 'Untitled').replace(/[<>:"/\\|?*\x00-\x1f]/g, '').replace(/\s+/g, ' ').trim().slice(0, 90) || 'Untitled';

function absUrl(rel, base) { try { return new URL(rel, base).toString(); } catch (e) { return rel; } }

/** Chooses the video (and separate sound, if any) to download from a master playlist. */
async function pickVariant(url, headers, maxHeight, audioLang) {
  let text;
  try { text = (await getBytes(url, headers)).toString('utf8'); } catch (e) { return { video: url, audio: null }; }
  if (!text.includes('#EXT-X-STREAM-INF')) return { video: url, audio: null };
  const lines = text.split(/\r?\n/);
  const variants = [];
  const audios = [];
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i];
    if (l.startsWith('#EXT-X-STREAM-INF:')) {
      const bw = parseInt((l.match(/BANDWIDTH=(\d+)/) || [])[1], 10) || 0;
      const res = (l.match(/RESOLUTION=\d+x(\d+)/) || [])[1];
      const aud = (l.match(/AUDIO="([^"]+)"/) || [])[1];
      let j = i + 1;
      while (j < lines.length && (!lines[j] || lines[j].startsWith('#'))) j++;
      if (lines[j]) variants.push({ url: absUrl(lines[j], url), bw, h: parseInt(res, 10) || 0, aud });
    } else if (l.startsWith('#EXT-X-MEDIA:') && /TYPE=AUDIO/.test(l)) {
      const uri = (l.match(/URI="([^"]+)"/) || [])[1];
      if (uri) audios.push({ url: absUrl(uri, url), group: (l.match(/GROUP-ID="([^"]+)"/) || [])[1], def: /DEFAULT=YES/.test(l), lang: ((l.match(/LANGUAGE="([^"]+)"/) || [])[1] || '').toLowerCase(), name: ((l.match(/NAME="([^"]+)"/) || [])[1] || '').toLowerCase() });
    }
  }
  if (!variants.length) return { video: url, audio: null };
  let pool = variants;
  if (maxHeight > 0) {
    const ok = variants.filter((v) => v.h && v.h <= maxHeight);
    if (ok.length) pool = ok;
  }
  pool.sort((a, b) => (b.h - a.h) || (b.bw - a.bw));
  const best = pool[0];
  let audio = null;
  if (best.aud) {
    const g = audios.filter((a) => a.group === best.aud);
    const want = audioLang === 'en' ? (a) => /^en/.test(a.lang) || /english|dub/.test(a.name) : audioLang === 'ja' ? (a) => /^ja/.test(a.lang) || /japan|sub/.test(a.name) : null;
    audio = ((want && g.find(want)) || g.find((a) => a.def) || g[0] || {}).url || null;
  }
  return { video: best.url, audio };
}

function hdrArg(headers) {
  const keep = ['Referer', 'Origin', 'Cookie'];
  let s = '';
  for (const k of keep) if (headers && headers[k]) s += k + ': ' + headers[k] + '\r\n';
  return s;
}

function runFfmpeg(item, input, headers, outFile) {
  return new Promise((resolve, reject) => {
    if (!ffmpegPath || !fs.existsSync(ffmpegPath)) return reject(new Error('The built-in video tool (ffmpeg) is missing.'));
    const args = ['-y', '-hide_banner', '-user_agent', UA];
    const h = hdrArg(headers);
    args.push('-protocol_whitelist', 'file,http,https,tcp,tls,crypto');
    if (h) args.push('-headers', h);
    args.push('-i', input.video);
    if (input.audio) { if (h) args.push('-headers', h); args.push('-i', input.audio); }
    if (input.audio) args.push('-map', '0:v:0', '-map', '1:a:0');
    else args.push('-map', '0:v:0?', '-map', '0:a?');
    args.push('-c', 'copy', '-bsf:a', 'aac_adtstoasc', '-movflags', '+faststart', outFile);
    const proc = spawn(ffmpegPath, args, { windowsHide: true });
    const job = jobs.get(item.key);
    if (job) job.proc = proc;
    let dur = 0;
    let tail = '';
    proc.stderr.on('data', (b) => {
      const s = b.toString();
      tail = (tail + s).slice(-1500);
      if (!dur) {
        const d = s.match(/Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)/);
        if (d) dur = (+d[1]) * 3600 + (+d[2]) * 60 + parseFloat(d[3]);
      }
      const sz = s.match(/size=\s*(\d+)\s*[kK]i?B/);
      if (sz) item.sizeNow = parseInt(sz[1], 10) * 1024;
      const t = s.match(/time=(\d+):(\d+):(\d+(?:\.\d+)?)/g);
      if (t && dur) {
        const m = t[t.length - 1].match(/time=(\d+):(\d+):(\d+(?:\.\d+)?)/);
        const cur = (+m[1]) * 3600 + (+m[2]) * 60 + parseFloat(m[3]);
        const pct = Math.max(0, Math.min(99, Math.round((cur / dur) * 100)));
        if (pct !== item.progress) update(item, { progress: pct, sizeNow: item.sizeNow || 0 });
      }
    });
    proc.on('error', (e) => reject(e));
    proc.on('close', (code) => {
      if (job && job.cancelled) return reject(new Error('cancelled'));
      if (code === 0) resolve();
      else reject(new Error('The download stopped (' + (tail.split('\n').filter(Boolean).pop() || 'code ' + code) + ')'));
    });
  });
}

async function runDownload(item, req) {
  const job = { proc: null, cancelled: false };
  jobs.set(item.key, job);
  try {
    update(item, { status: 'resolving', progress: 0, error: null });
    let found = null;
    if (req.anime) {
      update(item, { note: 'Looking for the episode on the anime sites…' });
      try {
        const r = await lookup.stream(req.anime.ref, req.anime.episode, !!req.anime.dub, { pref: req.anime.pref, quality: req.maxHeight ? req.maxHeight + 'p' : 'best' });
        found = { url: r.stream.url, headers: r.stream.headers || {}, subs: r.stream.subs || [] };
        update(item, { source: r.site + (r.serverLabel ? ' · ' + r.serverLabel : ''), note: r.note || '' });
      } catch (e) { found = null; }
    } else {
      for (const s of (req.embedUrls || [])) {
        if (job.cancelled) throw new Error('cancelled');
        update(item, { note: 'Looking for a stream on ' + s.label + '…', source: s.label });
        found = await resolveStream(s.url, 20000);
        if (found) { update(item, { source: s.label }); break; }
      }
    }
    if (!found) throw new Error('No stream could be found. Try again in a minute, or try another title.');
    if (job.cancelled) throw new Error('cancelled');
    update(item, { status: 'downloading', note: 'Downloading' });
    const input = await pickVariant(found.url, found.headers, req.maxHeight || 0, req.anime ? (req.anime.dub ? 'en' : 'ja') : '');
    const dir = path.join(req.dir, safe(item.title));
    fs.mkdirSync(dir, { recursive: true });
    const stem = item.type === 'movie' ? safe(item.title) : safe(item.title) + ' ' + (item.type === 'anime' ? 'E' + String(item.episode).padStart(2, '0') : 'S' + String(item.season).padStart(2, '0') + 'E' + String(item.episode).padStart(2, '0'));
    const out = path.join(dir, stem + '.mp4');
    await runFfmpeg(item, input, found.headers, out);
    const size = fs.statSync(out).size;
    update(item, { status: 'done', progress: 100, file: out, size, note: '' });
    // subtitles next to the video
    if (req.subs && req.subs.on) {
      try {
        const vtt = await findSubtitle(Object.assign({}, req.subs, { pageTracks: found.subs, headers: found.headers }));
        if (vtt) fs.writeFileSync(path.join(dir, stem + '.vtt'), vtt, 'utf8');
      } catch (e) { /* subtitles are optional */ }
    }
  } catch (e) {
    if (job.cancelled || e.message === 'cancelled') {
      update(item, { status: 'cancelled', note: '' });
    } else {
      update(item, { status: 'failed', error: String(e.message || e), note: '' });
    }
  } finally {
    jobs.delete(item.key);
    running--;
    pump();
  }
}

const pending = new Map();                // key -> request
function pump() {
  while (running < maxParallel && queue.length) {
    const key = queue.shift();
    const item = downloads.find((d) => d.key === key);
    const req = pending.get(key);
    if (!item || !req) continue;
    pending.delete(key);
    running++;
    runDownload(item, req);
  }
}

// ------------------------------------------------------------------ embed window (last resort: play the provider's own page)
function openEmbed(url, title) {
  const part = 'embed-' + Date.now();
  const ses = session.fromPartition(part);
  const host = hostOf(url);
  ses.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*'] }, (d, cb) => cb({ cancel: isAdHost(hostOf(d.url)) }));
  const w = new BrowserWindow({
    width: 1100, height: 680, title: title || 'Web player', autoHideMenuBar: true, backgroundColor: '#000',
    webPreferences: { session: ses, sandbox: true, contextIsolation: true, nodeIntegration: false }
  });
  w.setMenuBarVisibility(false);
  w.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  w.webContents.on('will-navigate', (e, u) => { if (!sameSite(hostOf(u), host) || isAdHost(hostOf(u))) e.preventDefault(); });
  w.loadURL(url, { userAgent: UA }).catch(() => {});
}

// ------------------------------------------------------------------ IPC
function dirSize(p) {
  let t = 0;
  try {
    for (const f of fs.readdirSync(p, { withFileTypes: true })) {
      const fp = path.join(p, f.name);
      t += f.isDirectory() ? dirSize(fp) : fs.statSync(fp).size;
    }
  } catch (e) { /* ignore */ }
  return t;
}

function registerIpc() {
  ipcMain.on('store:load', (e) => { e.returnValue = readJson(storeFile(), null); });
  ipcMain.on('store:save', (e, obj) => { try { writeJson(storeFile(), obj); e.returnValue = true; } catch (err) { e.returnValue = false; } });

  ipcMain.handle('errlog:add', (e, where, text) => { logError(String(where || 'page'), String(text || '')); return true; });
  ipcMain.handle('errlog:get', () => { try { return fs.readFileSync(errFile(), 'utf8'); } catch (err) { return ''; } });
  ipcMain.handle('errlog:clear', () => { try { fs.rmSync(errFile(), { force: true }); } catch (err) { /* ignore */ } return true; });
  ipcMain.handle('app:info', () => ({
    version: app.getVersion(), platform: process.platform, userData: userData(),
    videos: path.join(app.getPath('videos'), 'Fountain Home'), ffmpeg: !!(ffmpegPath && fs.existsSync(ffmpegPath))
  }));

  ipcMain.handle('media:headers', (e, h) => {
    if (h && h.Referer) { MEDIA.referer = h.Referer; MEDIA.origin = h.Origin || new URL(h.Referer).origin; }
    else { MEDIA.referer = ''; MEDIA.origin = ''; }
    return true;
  });
  ipcMain.handle('stream:resolve', (e, url, timeoutMs) => resolveStream(url, timeoutMs || 15000));
  ipcMain.handle('subs:find', (e, p) => findSubtitle(p));
  ipcMain.handle('embed:open', (e, url, title) => { openEmbed(url, title); return true; });
  ipcMain.handle('shell:external', (e, url) => { if (/^https?:/i.test(url)) shell.openExternal(url); return true; });

  ipcMain.handle('subs:pick', async () => {
    const r = await dialog.showOpenDialog(win, { title: 'Choose a subtitle file', filters: [{ name: 'Subtitles', extensions: ['srt', 'vtt'] }], properties: ['openFile'] });
    if (r.canceled || !r.filePaths[0]) return null;
    return toVtt(decodeText(fs.readFileSync(r.filePaths[0])));
  });
  ipcMain.handle('subs:saveFor', (e, file, vtt) => {
    try { fs.writeFileSync(file.replace(/\.[^.\\/]+$/, '.vtt'), vtt, 'utf8'); return true; } catch (err) { return false; }
  });
  ipcMain.handle('subs:readFor', (e, file) => {
    try {
      const v = file.replace(/\.[^.\\/]+$/, '.vtt');
      if (fs.existsSync(v)) return fs.readFileSync(v, 'utf8');
      const s = file.replace(/\.[^.\\/]+$/, '.srt');
      if (fs.existsSync(s)) return toVtt(decodeText(fs.readFileSync(s)));
    } catch (err) { /* none */ }
    return null;
  });
  ipcMain.handle('subs:removeFor', (e, file) => {
    for (const ext of ['.vtt', '.srt']) { try { fs.unlinkSync(file.replace(/\.[^.\\/]+$/, ext)); } catch (err) { /* none */ } }
    return true;
  });

  ipcMain.handle('poster:save', async (e, url, name) => {
    try {
      const buf = await getBytes(url);
      const ext = /\.png(\?|$)/i.test(url) ? 'png' : 'jpg';
      const r = await dialog.showSaveDialog(win, { title: 'Save poster', defaultPath: path.join(app.getPath('pictures'), safe(name) + ' poster.' + ext), filters: [{ name: 'Image', extensions: [ext] }] });
      if (r.canceled || !r.filePath) return { ok: false, cancelled: true };
      fs.writeFileSync(r.filePath, buf);
      return { ok: true, file: r.filePath };
    } catch (err) { return { ok: false, error: String(err.message || err) }; }
  });

  ipcMain.handle('backup:export', async (e, obj) => {
    const r = await dialog.showSaveDialog(win, { title: 'Save backup', defaultPath: path.join(app.getPath('documents'), 'FountainHome-backup-' + new Date().toISOString().slice(0, 10) + '.json'), filters: [{ name: 'Backup', extensions: ['json'] }] });
    if (r.canceled || !r.filePath) return { ok: false, cancelled: true };
    fs.writeFileSync(r.filePath, JSON.stringify(obj, null, 2));
    return { ok: true, file: r.filePath };
  });
  ipcMain.handle('backup:import', async () => {
    const r = await dialog.showOpenDialog(win, { title: 'Choose a backup', filters: [{ name: 'Backup', extensions: ['json'] }], properties: ['openFile'] });
    if (r.canceled || !r.filePaths[0]) return { ok: false, cancelled: true };
    try { return { ok: true, data: JSON.parse(fs.readFileSync(r.filePaths[0], 'utf8')) }; } catch (err) { return { ok: false, error: 'That file is not a valid backup.' }; }
  });
  ipcMain.handle('dir:pick', async () => {
    const r = await dialog.showOpenDialog(win, { title: 'Choose a folder', properties: ['openDirectory', 'createDirectory'] });
    return r.canceled || !r.filePaths[0] ? null : r.filePaths[0];
  });


  let awakeId = null;
  ipcMain.handle('power:keepAwake', (e, on) => {
    if (on && awakeId == null) awakeId = powerSaveBlocker.start('prevent-display-sleep');
    else if (!on && awakeId != null) { powerSaveBlocker.stop(awakeId); awakeId = null; }
    return true;
  });
  ipcMain.handle('app:notify', (e, title, body) => { try { if (Notification.isSupported()) new Notification({ title, body }).show(); } catch (err) { /* ignore */ } return true; });
  ipcMain.handle('app:clearCache', async () => { try { await session.defaultSession.clearCache(); fs.rmSync(path.join(userData(), 'anime_eps'), { recursive: true, force: true }); } catch (err) { /* ignore */ } return true; });

  // anime sites (ported from the Android app)
  const counting = new Map();
  ipcMain.handle('anime:sites', () => lookup.SITE_NAMES);
  ipcMain.handle('anime:series', async (e, pref, ref, skip) => {
    try { return { ok: true, series: await lookup.series(pref, ref, skip) }; } catch (err) { return { ok: false, error: String(err.message || err) }; }
  });
  ipcMain.handle('anime:stream', async (e, ref, episode, dub, opts) => {
    try {
      const r = await lookup.stream(ref, episode, dub, opts);
      return { ok: true, url: r.stream.url, headers: r.stream.headers || {}, subs: r.stream.subs || [], site: r.site, serverLabel: r.serverLabel, dub: r.dub, skipped: r.skipped, note: r.note };
    } catch (err) { return { ok: false, error: String(err.message || err), skipped: err.skipped || [] }; }
  });
  ipcMain.handle('anime:labels', (e, ref, episode, dub, pref) => lookup.labels(ref, episode, dub, pref).catch(() => ({ site: '', labels: [] })));
  ipcMain.handle('anime:sitesFor', (e, ref, episode, pref) => lookup.sitesFor(ref, episode, pref).catch(() => []));
  ipcMain.handle('anime:forget', (e, id) => { lookup.forget(id); return true; });
  ipcMain.handle('anime:countCached', (e, id) => lookup.cachedCount(id));
  ipcMain.handle('anime:countStart', (e, pref, ref) => {
    const id = ref.id;
    const tok = { stop: false };
    counting.set(id, tok);
    lookup.countLanguages(pref, ref, (c) => send('anime:count', Object.assign({ id }, c)), () => tok.stop)
      .catch(() => send('anime:count', { id, error: true }))
      .finally(() => { if (counting.get(id) === tok) counting.delete(id); });
    return true;
  });
  ipcMain.handle('anime:countStop', (e, id) => { const t = counting.get(id); if (t) t.stop = true; return true; });
  ipcMain.handle('adult:latest', async (e, page) => { try { return { ok: true, items: (await adult.latest(page)).filter((x) => !adult.blocked(x.title)) }; } catch (err) { return { ok: false, error: String(err.message || err) }; } });
  ipcMain.handle('adult:search', async (e, q) => { try { return { ok: true, items: (await adult.search(q)).filter((x) => !adult.blocked(x.title)) }; } catch (err) { return { ok: false, error: String(err.message || err) }; } });
  ipcMain.handle('adult:recall', (e, id, title) => adult.recall(id, title));

  // downloads
  ipcMain.handle('dl:list', () => downloads);
  ipcMain.handle('dl:start', (e, req) => {
    maxParallel = Math.max(1, Math.min(4, req.parallel || 2));
    const key = req.key;
    let item = downloads.find((d) => d.key === key);
    if (item && (item.status === 'downloading' || item.status === 'resolving' || item.status === 'queued')) return item;
    if (!item) {
      item = { key, type: req.type, id: req.id, title: req.title, poster: req.poster, season: req.season, episode: req.episode, epTitle: req.epTitle, status: 'queued', progress: 0, file: null, size: 0, added: Date.now() };
      downloads.unshift(item);
    } else {
      Object.assign(item, { status: 'queued', progress: 0, error: null, file: null, size: 0 });
    }
    pending.set(key, req);
    queue.push(key);
    saveDownloads();
    send('dl:update', item);
    pump();
    return item;
  });
  ipcMain.handle('dl:cancel', (e, key) => {
    const j = jobs.get(key);
    if (j) { j.cancelled = true; try { j.proc && j.proc.kill(); } catch (err) { /* gone */ } }
    const qi = queue.indexOf(key);
    if (qi >= 0) { queue.splice(qi, 1); pending.delete(key); const it = downloads.find((d) => d.key === key); if (it) update(it, { status: 'cancelled' }); }
    return true;
  });
  ipcMain.handle('dl:remove', (e, key, deleteFile) => {
    const i = downloads.findIndex((d) => d.key === key);
    if (i < 0) return true;
    const it = downloads[i];
    if (deleteFile && it.file) {
      for (const ext of ['', '.vtt', '.srt']) { try { fs.unlinkSync(ext ? it.file.replace(/\.[^.\\/]+$/, ext) : it.file); } catch (err) { /* gone */ } }
      try { const d = path.dirname(it.file); if (!fs.readdirSync(d).length) fs.rmdirSync(d); } catch (err) { /* not empty */ }
    }
    downloads.splice(i, 1);
    saveDownloads();
    return true;
  });
  ipcMain.handle('dl:show', (e, file) => { if (file && fs.existsSync(file)) shell.showItemInFolder(file); return true; });
  ipcMain.handle('dl:exists', (e, file) => !!file && fs.existsSync(file));
  ipcMain.handle('fs:dirsize', (e, p) => dirSize(p));
  // ---- offline copies of pages (details, seasons, lists). Titles the person saved are pinned and never evicted.
  const offDir = () => { const d = path.join(userData(), 'offline'); try { fs.mkdirSync(d, { recursive: true }); } catch (e) { /* exists */ } return d; };
  const offName = (k) => require('crypto').createHash('sha1').update(String(k)).digest('hex');
  const pinsFile = () => path.join(offDir(), 'pins.json');
  const readPins = () => new Set(readJson(pinsFile(), []));
  ipcMain.handle('offline:get', (e, k) => { try { return fs.readFileSync(path.join(offDir(), offName(k) + '.json'), 'utf8'); } catch (err) { return null; } });
  ipcMain.handle('offline:set', (e, k, text) => {
    try {
      fs.writeFileSync(path.join(offDir(), offName(k) + '.json'), String(text));
      const files = fs.readdirSync(offDir()).filter((f) => f.endsWith('.json') && f !== 'pins.json');
      if (files.length > 500) {                        // keep the newest 500 and everything pinned
        const pins = readPins();
        files.filter((f) => !pins.has(f.slice(0, -5)))
          .map((f) => ({ f, t: fs.statSync(path.join(offDir(), f)).mtimeMs })).sort((a, b) => a.t - b.t)
          .slice(0, files.length - 500).forEach((x) => { try { fs.unlinkSync(path.join(offDir(), x.f)); } catch (err) { /* gone */ } });
      }
      return true;
    } catch (err) { return false; }
  });
  ipcMain.handle('offline:pin', (e, keys, on) => {
    const pins = readPins();
    for (const k of keys || []) { if (on === false) pins.delete(offName(k)); else pins.add(offName(k)); }
    fs.writeFileSync(pinsFile(), JSON.stringify(Array.from(pins)));
    return true;
  });
  ipcMain.handle('offline:clear', () => { try { for (const f of fs.readdirSync(offDir())) fs.unlinkSync(path.join(offDir(), f)); } catch (err) { /* ignore */ } return true; });
  ipcMain.handle('offline:size', () => { try { return dirSize(offDir()); } catch (err) { return 0; } });
  ipcMain.handle('fs:open', (e, p) => { if (p) shell.openPath(p); return true; });

  let updating = false, updateFile = null;
  // step 1: download the installer (progress is sent to the page); nothing is run yet
  ipcMain.handle('update:download', async (e, url) => {
    if (!/^https:\/\/(github\.com|objects\.githubusercontent\.com|release-assets\.githubusercontent\.com)\//.test(String(url))) return { ok: false, error: 'Unexpected download address' };
    if (process.env.PORTABLE_EXECUTABLE_FILE) return { ok: false, portable: true };   // a portable copy cannot replace itself
    if (updating) return { ok: false, error: 'The update is already downloading' };
    updating = true;
    const file = path.join(app.getPath('temp'), 'FountainHome-Update.exe');
    try {
      const r = await fetch(url, { headers: { 'User-Agent': 'FountainHome' }, redirect: 'follow' });
      if (!r.ok || !r.body) throw new Error('The server answered ' + r.status);
      const total = Number(r.headers.get('content-length')) || 0;
      const ws = fs.createWriteStream(file + '.part');
      const reader = r.body.getReader();
      let got = 0, last = 0;
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        await new Promise((res, rej) => ws.write(Buffer.from(value), (er) => (er ? rej(er) : res())));
        got += value.length;
        if (Date.now() - last > 150) { last = Date.now(); send('update:progress', { got, total }); }
      }
      await new Promise((res) => ws.end(res));
      if (total && got !== total) throw new Error('The download was cut short');
      fs.rmSync(file, { force: true });
      fs.renameSync(file + '.part', file);
      updateFile = file;
      send('update:progress', { got, total, done: true });
      return { ok: true };
    } catch (err) { try { fs.rmSync(file + '.part', { force: true }); } catch (x) { /* ignore */ } return { ok: false, error: String((err && err.message) || err) }; } finally { updating = false; }
  });
  // step 2: install what was downloaded, then the app restarts by itself
  ipcMain.handle('update:run', () => {
    if (!updateFile || !fs.existsSync(updateFile)) return { ok: false, error: 'The update file is missing. Download it again.' };
    // the same flags the auto-updater uses: install quietly, then start the new version
    spawn(updateFile, ['--updated', '/S'], { detached: true, stdio: 'ignore' }).unref();
    setTimeout(() => app.quit(), 600);
    return { ok: true };
  });

  ipcMain.handle('update:check', async () => {
    try {
      const r = await fetch('https://api.github.com/repos/' + REPO + '/releases/latest', { headers: { 'User-Agent': 'FountainHome', Accept: 'application/vnd.github+json' } });
      if (!r.ok) return { ok: false, error: 'Could not check (' + r.status + ')' };
      const j = await r.json();
      const setup = (j.assets || []).find((a) => /Setup.*\.exe$/i.test(a.name));
      return { ok: true, tag: j.tag_name, name: j.name, notes: j.body || '', url: setup ? setup.browser_download_url : j.html_url, page: j.html_url };
    } catch (err) { return { ok: false, error: 'No internet connection' }; }
  });
}

// ------------------------------------------------------------------ start
app.commandLine.appendSwitch('disk-cache-size', String(1024 * 1024 * 1024));    // keep viewed pictures for offline use
const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(() => {
    // AdGuard DNS (over HTTPS) blocks advertising and tracking hosts for everything the app loads; 'automatic' falls back to the normal DNS if it cannot be reached
    try {
      const st = readJson(storeFile(), null);
      const off = st && st.settings && st.settings.general && st.settings.general.adguardDns === false;
      if (!off) app.configureHostResolver({ secureDnsMode: 'automatic', secureDnsServers: ['https://dns.adguard-dns.com/dns-query'] });
    } catch (e) { logError('dns', e); }
    downloads = readJson(dlFile(), []);
    for (const d of downloads) if (d.status === 'downloading' || d.status === 'resolving' || d.status === 'queued') { d.status = 'failed'; d.error = 'Interrupted when the app closed'; }
    saveDownloads();
    lookup.init({ cacheDir: path.join(userData(), 'anime_eps') });
    animeNet.setWebResolver(resolveStream);
    const ch = challenge.create({ BrowserWindow, session, Menu, parent: () => win });
    animeNet.setChallenge((u) => { try { send('toast', 'A check window opened. Complete it once and the app continues.'); } catch (e) { /* ignore */ } return ch.solve(u); }, ch.fetch, ch.hasCookies);
    setupSession();
    registerIpc();
    createWindow();
    app.on('activate', () => { if (!BrowserWindow.getAllWindows().length) createWindow(); });
  });
  app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
  app.on('before-quit', () => { for (const j of jobs.values()) { j.cancelled = true; try { j.proc && j.proc.kill(); } catch (e) { /* gone */ } } });
}
