'use strict';
/*
 * Backups that work on both Android and Windows.
 * A file holds a "portable" part (what both apps understand: lists, history, progress, watched episodes, status,
 * watch time and the shared settings) plus the app's own full copy, which only the same kind of app restores exactly.
 * Format: { app:'fountain-home', version:2, platform:'windows'|'android', created, portable:{...}, native... }
 */

const TMDB_IMG = /^https:\/\/image\.tmdb\.org\/t\/p\/[a-z0-9]+(\/.*)$/i;
const toPath = (u) => { if (!u) return ''; const m = TMDB_IMG.exec(u); return m ? m[1] : u; };
const toUrl = (p, size) => (!p ? '' : /^https?:/i.test(p) ? p : 'https://image.tmdb.org/t/p/' + (size || 'w342') + p);

const pItem = (x) => ({ type: x.type, id: x.id, title: x.title || '', poster: toPath(x.posterFull || x.poster), backdrop: toPath(x.backdrop), rating: x.rating || 0, year: x.year || '' });
const wItem = (x) => ({ type: x.type, id: x.id, title: x.title || '', poster: toUrl(x.poster, 'w342'), posterFull: toUrl(x.poster, 'w500'), backdrop: toUrl(x.backdrop, 'w780'), rating: x.rating || 0, year: x.year || '', idMal: 0 });

const START_FROM = { 0: 'home', 1: 'movies', 2: 'tv', 3: 'anime' };       // Android start tab number to Windows name
const START_TO = { home: 0, movies: 1, tv: 2, anime: 3 };
const THEME_TO = { auto: 'system', dark: 'dark', light: 'light', amoled: 'amoled' };
const THEME_FROM = { system: 'auto', dark: 'dark', light: 'light', amoled: 'amoled' };

/** What this app knows, in the shared shape. Private titles are never included. */
function portableOut() {
  const pub = (x) => !isPriv(x);
  const lists = { watchlist: [], favorites: [], continue: [] };
  for (const x of Object.values(S.list)) if (pub(x)) { lists.watchlist.push(pItem(x)); if (x.fav) lists.favorites.push(pItem(x)); }
  const history = S.hist.filter(pub).map((h) => Object.assign(pItem(h), { season: h.season || 1, episode: h.episode || 1, plays: h.plays || 1, time: h.t || 0 }));
  for (const h of history.slice(0, 60)) {
    const p = S.prog[h.type + ':' + h.id + ':' + h.season + ':' + h.episode];
    if (p && !p.watched && p.pos > 5) lists.continue.push(Object.assign({}, h, { posMs: Math.round(p.pos * 1000), durMs: Math.round((p.dur || 0) * 1000) }));
  }
  const progress = [];
  for (const k of Object.keys(S.prog)) {
    const [type, id, season, episode] = k.split(':');
    if (!type || isPriv(type + ':' + id)) continue;
    const p = S.prog[k];
    if (p.watched || p.pos > 5) progress.push({ type, id: +id, season: +season || 1, episode: +episode || 1, posMs: Math.round((p.pos || 0) * 1000), durMs: Math.round((p.dur || 0) * 1000), watched: !!p.watched });
  }
  const status = Object.keys(S.status || {}).filter((k) => !isPriv(k)).map((k) => ({ type: k.split(':')[0], id: +k.split(':')[1], status: S.status[k] }));
  const st = S.settings;
  return {
    lists, history, progress, status,
    stats: { totalMs: S.stats.total || 0, days: Object.assign({}, S.stats.days) },
    settings: {
      theme: THEME_TO[st.theme.mode] || 'system', startTab: START_TO[st.general.startTab] == null ? 0 : START_TO[st.general.startTab], gridCols: st.general.gridCols || 0,
      showRating: st.general.showRating !== false, showContinue: st.general.showContinue !== false, showTop10: st.general.showTop10 !== false, showMyList: st.general.showMyList !== false,
      animeLang: st.stream.animeLang, animeSite: st.stream.animeSite, streamQuality: st.stream.quality || 'best', serverWait: st.stream.timeoutSec,
      dlQuality: /^\d+$/.test(String(st.dl.quality)) ? st.dl.quality + 'p' : (st.dl.quality || 'best'), parallel: st.dl.parallel, dlSubs: !!st.dl.subs, notifyEpisodes: st.dl.notifyNew !== false, autoDownloadNew: !!st.dl.autoNew,
      subLang: st.sub.lang, wyzieKey: st.sub.wyzieKey || '',
      skipIntro: st.play.skipIntro, skipOutro: st.play.skipOutro, showSkip: st.play.showSkip !== false, autoSkipIntro: !!st.play.autoSkipIntro,
      autoNext: !!st.play.autoNext, resume: !!st.play.resume, speed: st.play.speed || 1, hold: st.play.hold || 2, autoplay: st.play.autoplay !== false, keepAwake: st.play.keepAwake !== false,
      adultEnabled: !!st.adult.enabled
    }
  };
}

/** Reads an Android backup made before the shared part existed: its settings files are turned into the shared shape. */
function portableFromAndroidPrefs(prefs) {
  const val = (file, key) => { const f = prefs[file]; return f && f[key] ? f[key].v : undefined; };
  const jsonArr = (file, key) => { try { const a = JSON.parse(val(file, key) || '[]'); return Array.isArray(a) ? a : []; } catch (e) { return []; } };
  const aItem = (x) => ({ type: x.mediaType, id: x.id, title: x.title || x.name || '', poster: x.posterPath || '', backdrop: x.backdropPath || '', rating: x.rating || 0, year: (x.releaseDate || '').slice(0, 4) });
  const ok = (x) => x && x.id && (x.mediaType === 'movie' || x.mediaType === 'tv' || x.mediaType === 'anime');
  const lists = {
    watchlist: jsonArr('fh_library', 'watchlist').filter(ok).map(aItem),
    favorites: jsonArr('fh_library', 'favorites').filter(ok).map(aItem),
    continue: jsonArr('fh_library', 'continue').filter(ok).map((x) => Object.assign(aItem(x), { season: x.lastSeason || 1, episode: x.lastEpisode || 1, posMs: x.lastPositionMs || 0, durMs: x.durationMs || 0 }))
  };
  const history = jsonArr('fh_history', 'log').filter((h) => h && h.id && h.type).map((h) => ({ type: h.type, id: h.id, title: h.title || '', poster: h.poster || '', backdrop: h.backdrop || '', rating: h.rating || 0, year: '', season: h.season || 1, episode: h.episode || 1, plays: h.plays || 1, time: h.time || 0 }));
  const progress = [];
  const pr = prefs.fh_progress || {};
  for (const k of Object.keys(pr)) {
    const m = /^(movie|tv|anime)_(\d+)_s(\d+)_e(\d+)$/.exec(k);
    if (m && pr[k].v > 5000) progress.push({ type: m[1], id: +m[2], season: +m[3], episode: +m[4], posMs: Number(pr[k].v), durMs: 0, watched: false });
  }
  const tr = prefs.fh_tracker || {};
  for (const k of Object.keys(tr)) {
    const m = /^w_(movie|tv|anime)_(\d+)$/.exec(k);
    if (!m || !tr[k] || !Array.isArray(tr[k].v)) continue;
    for (const e of tr[k].v) { const [s, ep] = String(e).split(':'); progress.push({ type: m[1], id: +m[2], season: +s || 1, episode: +ep || 1, posMs: 0, durMs: 0, watched: true }); }
  }
  const status = [];
  const ap = prefs.fh_prefs || {};
  for (const k of Object.keys(ap)) {
    const m = /^status_(movie|tv|anime)_(\d+)$/.exec(k);
    if (m && ap[k].v && ap[k].v !== 'none') status.push({ type: m[1], id: +m[2], status: ap[k].v });
  }
  const days = {};
  const sp = prefs.fh_stats || {};
  let total = 0;
  for (const k of Object.keys(sp)) {
    let m = /^day_(\d+)_(\d+)$/.exec(k);
    if (m) { const d = new Date(+m[1], 0, 1); d.setDate(+m[2]); days[dayKey(d.getTime())] = Number(sp[k].v); }
    if (/^ms_/.test(k)) total += Number(sp[k].v);
  }
  const g = (k, d) => (ap[k] && ap[k].v !== undefined ? ap[k].v : d);
  return {
    lists, history, progress, status, stats: { totalMs: total, days },
    settings: { theme: g('theme_mode', 'system'), startTab: g('start_tab', 0), gridCols: g('grid_cols', 0), animeLang: g('dub_sub', 'sub'), animeSite: g('anime_site', 'Auto'), dlQuality: g('dl_quality', 'best'), parallel: g('parallel', 2) }
  };
}

/** Folds the shared part into this app. merge: keep what is here and add; otherwise start from empty lists. */
function portableIn(p, merge) {
  if (!merge) { S.list = {}; S.hist = []; S.prog = {}; S.status = {}; S.stats = { total: 0, days: {} }; }
  const L = (p.lists || {});
  for (const x of (L.watchlist || [])) { if (!x.id) continue; const k = x.type + ':' + x.id; if (!S.list[k]) S.list[k] = Object.assign(wItem(x), { fav: false, t: Date.now() }); }
  for (const x of (L.favorites || [])) { if (!x.id) continue; const k = x.type + ':' + x.id; if (!S.list[k]) S.list[k] = Object.assign(wItem(x), { fav: true, t: Date.now() }); else S.list[k].fav = true; }
  const have = new Map(S.hist.map((h) => [h.type + ':' + h.id, h]));
  for (const h of (p.history || [])) {
    const k = h.type + ':' + h.id;
    const cur = have.get(k);
    if (cur && (cur.t || 0) >= (h.time || 0)) continue;
    if (cur) S.hist.splice(S.hist.indexOf(cur), 1);
    S.hist.push(Object.assign(wItem(h), { season: h.season || 1, episode: h.episode || 1, plays: h.plays || 1, t: h.time || 0 }));
  }
  S.hist.sort((a, b) => (b.t || 0) - (a.t || 0));
  if (S.hist.length > 300) S.hist.length = 300;
  for (const q of (p.progress || [])) {
    const k = q.type + ':' + q.id + ':' + q.season + ':' + q.episode;
    const cur = S.prog[k] || {};
    const pos = (q.posMs || 0) / 1000, dur = (q.durMs || 0) / 1000;
    S.prog[k] = Object.assign(cur, { pos: Math.max(cur.pos || 0, pos), dur: dur || cur.dur || 0, watched: !!(cur.watched || q.watched), t: cur.t || Date.now() });
  }
  S.status = S.status || {};
  for (const x of (p.status || [])) if (x.status && x.status !== 'none' && (!merge || !S.status[x.type + ':' + x.id])) S.status[x.type + ':' + x.id] = x.status;
  const st = p.stats || {};
  S.stats = S.stats || { total: 0, days: {} };
  for (const d of Object.keys(st.days || {})) S.stats.days[d] = Math.max(S.stats.days[d] || 0, st.days[d]);
  S.stats.total = Math.max(S.stats.total || 0, st.totalMs || 0);
  const o = p.settings || {};
  const set = S.settings;
  if (o.theme && THEME_FROM[o.theme]) set.theme.mode = THEME_FROM[o.theme];
  if (START_FROM[o.startTab]) set.general.startTab = START_FROM[o.startTab];
  const num = (v, d) => (typeof v === 'number' && !isNaN(v) ? v : d);
  if (o.gridCols != null) set.general.gridCols = [0, 3, 4, 5, 6, 8].includes(+o.gridCols) ? +o.gridCols : 0;
  for (const [a, b] of [['showRating', 'showRating'], ['showContinue', 'showContinue'], ['showTop10', 'showTop10'], ['showMyList', 'showMyList']]) if (typeof o[a] === 'boolean') set.general[b] = o[a];
  if (o.animeLang === 'sub' || o.animeLang === 'dub') set.stream.animeLang = o.animeLang;
  if (o.animeSite) set.stream.animeSite = o.animeSite;
  if (o.streamQuality) set.stream.quality = o.streamQuality;
  if (o.serverWait) set.stream.timeoutSec = Math.min(40, Math.max(8, num(o.serverWait, 15)));
  if (o.dlQuality && o.dlQuality !== 'ask') set.dl.quality = String(o.dlQuality).replace(/p$/, '');
  else if (o.dlQuality === 'ask') set.dl.quality = 'best';
  if (o.parallel) set.dl.parallel = Math.min(5, Math.max(1, num(o.parallel, 2)));
  for (const [a, b, g] of [['dlSubs', 'subs', 'dl'], ['notifyEpisodes', 'notifyNew', 'dl'], ['autoDownloadNew', 'autoNew', 'dl'], ['showSkip', 'showSkip', 'play'], ['autoSkipIntro', 'autoSkipIntro', 'play'], ['autoNext', 'autoNext', 'play'], ['resume', 'resume', 'play'], ['autoplay', 'autoplay', 'play'], ['keepAwake', 'keepAwake', 'play']]) if (typeof o[a] === 'boolean') set[g][b] = o[a];
  if (o.subLang) set.sub.lang = o.subLang;
  if (typeof o.wyzieKey === 'string') set.sub.wyzieKey = o.wyzieKey;
  if (o.skipIntro) set.play.skipIntro = num(o.skipIntro, 85);
  if (o.skipOutro) set.play.skipOutro = num(o.skipOutro, 85);
  if (o.speed) set.play.speed = num(o.speed, 1);
  if (o.hold) set.play.hold = num(o.hold, 2);
  if (typeof o.adultEnabled === 'boolean') set.adult.enabled = o.adultEnabled;
}

/** The whole backup file as an object. */
async function buildBackup() {
  const info = await window.fh.info();
  return { app: 'fountain-home', version: 2, platform: 'windows', appVersion: info.version, created: Date.now(), portable: portableOut(), native: S };
}

/** Works out what a chosen file holds. Returns { kind: 'windows'|'portable'|'android-old', portable, native } or null. */
function readBackup(data) {
  if (!data || typeof data !== 'object') return null;
  if (data.app === 'fountain-home') {
    if (data.portable) return { kind: data.platform === 'windows' && data.native ? 'windows' : 'portable', portable: data.portable, native: data.native, from: data.platform || 'android' };
    if (data.prefs) return { kind: 'android-old', portable: portableFromAndroidPrefs(data.prefs), from: 'android' };
  }
  if (data.app === 'FountainHome-Windows' && data.data && data.data.settings) return { kind: 'windows', portable: null, native: data.data, from: 'windows' };   // the first Windows backup format
  if (data.settings && data.list) return { kind: 'windows', portable: null, native: data, from: 'windows' };
  return null;
}
