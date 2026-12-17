'use strict';
/* Data: TMDB (movies and TV), AniList (anime) and the list of video servers (same as the Android app). */

const TMDB_KEY = '8baba8ab6b8bbe247645bcae7df63d0d';
const cache = new Map();

let STALE = false;          // the last answer came from the saved copy
let COLLECT = null;         // while a page is being saved: the keys that were stored

/** Network first. Every good answer is kept on disk; when the network fails the kept copy (any age) is used instead. */
async function remote(key, fn) {
  try {
    const v = await fn();
    if (!/search/i.test(key)) {
      if (COLLECT) COLLECT.push(key);
      try { window.fh.offline.set(key, JSON.stringify(v)); } catch (e) { /* ignore */ }
    }
    return v;
  } catch (err) {
    let kept = null;
    try { kept = await window.fh.offline.get(key); } catch (e) { kept = null; }
    if (kept) { try { const v = JSON.parse(kept); STALE = true; return v; } catch (e) { /* unreadable */ } }
    throw err;
  }
}

async function cached(key, ttlMs, fn) {
  const hit = cache.get(key);
  if (hit && Date.now() - hit.t < ttlMs) return hit.v;
  STALE = false;
  const v = await remote(key, fn);
  if (!STALE) cache.set(key, { t: Date.now(), v });
  return v;
}

async function tmdb(p, params) {
  const u = new URL('https://api.themoviedb.org/3/' + p);
  u.searchParams.set('api_key', TMDB_KEY);
  u.searchParams.set('language', 'en-US');
  for (const k in (params || {})) u.searchParams.set(k, params[k]);
  const key = u.toString();
  return cached(key, 10 * 60 * 1000, async () => {
    const r = await fetch(key);
    if (!r.ok) throw new Error('TMDB ' + r.status);
    return r.json();
  });
}

function img(p, size) {
  if (!p) return '';
  if (p.startsWith('http')) return p;
  return 'https://image.tmdb.org/t/p/' + (size || 'w342') + p;
}

function normTmdb(r, forced) {
  const type = forced || (r.media_type === 'tv' || r.first_air_date !== undefined || r.name ? 'tv' : 'movie');
  if (r.media_type === 'person') return null;
  const date = r.release_date || r.first_air_date || '';
  return {
    type, id: r.id,
    title: r.title || r.name || 'Untitled',
    poster: r.poster_path ? img(r.poster_path, 'w342') : '',
    posterFull: r.poster_path ? img(r.poster_path, 'original') : '',
    backdrop: r.backdrop_path ? img(r.backdrop_path, 'w1280') : '',
    rating: r.vote_average ? Math.round(r.vote_average * 10) / 10 : 0,
    year: date.slice(0, 4), date,
    overview: r.overview || ''
  };
}

async function tmdbList(p, forced, params) {
  const d = await tmdb(p, params);
  return (d.results || []).map((r) => normTmdb(r, forced)).filter((x) => x && x.poster);
}

// ---- AniList
const ANI_FIELDS = 'id idMal format synonyms title{english romaji native} coverImage{large extraLarge} bannerImage description episodes status seasonYear averageScore genres nextAiringEpisode{episode airingAt}';

async function gql(query, variables) {
  const key = 'ani:' + query + JSON.stringify(variables || {});
  return cached(key, 10 * 60 * 1000, async () => {
    const r = await fetch('https://graphql.anilist.co', {
      method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ query, variables: variables || {} })
    });
    if (!r.ok) throw new Error('AniList ' + r.status);
    const j = await r.json();
    if (j.errors) throw new Error(j.errors[0].message);
    return j.data;
  });
}

function normAnime(m) {
  return {
    type: 'anime', id: m.id, idMal: m.idMal || 0,
    title: (m.title && (m.title.english || m.title.romaji)) || 'Untitled',
    titleAlt: (m.title && m.title.romaji) || '',
    english: (m.title && m.title.english) || '', romaji: (m.title && m.title.romaji) || '',
    format: m.format || '',
    alts: (() => { const shown = (m.title && (m.title.english || m.title.romaji)) || ''; const o = []; for (const n of [m.title && m.title.english, m.title && m.title.romaji, m.title && m.title.native].concat(m.synonyms || [])) { const t = (n || '').trim(); if (t && t !== shown && !o.includes(t)) o.push(t); } return o; })(),
    poster: (m.coverImage && m.coverImage.large) || '',
    posterFull: (m.coverImage && (m.coverImage.extraLarge || m.coverImage.large)) || '',
    backdrop: m.bannerImage || '',
    rating: m.averageScore ? Math.round(m.averageScore) / 10 : 0,
    year: m.seasonYear ? String(m.seasonYear) : '',
    overview: (m.description || '').replace(/<[^>]+>/g, ''),
    episodes: m.episodes || 0,
    status: m.status || '',
    genres: m.genres || [],
    next: m.nextAiringEpisode ? { episode: m.nextAiringEpisode.episode, at: m.nextAiringEpisode.airingAt * 1000 } : null
  };
}

async function animeList(sort, page, extra) {
  const q = 'query($p:Int){Page(page:$p,perPage:24){media(sort:' + sort + ',type:ANIME,isAdult:false' + (extra || '') + '){' + ANI_FIELDS + '}}}';
  const d = await gql(q, { p: page || 1 });
  return d.Page.media.map(normAnime).filter((x) => x.poster);
}
async function animeSearch(text) {
  const q = 'query($s:String){Page(page:1,perPage:24){media(search:$s,type:ANIME,isAdult:false){' + ANI_FIELDS + '}}}';
  return (await gql(q, { s: text })).Page.media.map(normAnime).filter((x) => x.poster);
}
async function animeSearchPage(text, page) {
  const q = 'query($s:String,$p:Int){Page(page:$p,perPage:24){pageInfo{hasNextPage}media(search:$s,type:ANIME,isAdult:false){' + ANI_FIELDS + '}}}';
  const d = (await gql(q, { s: text, p: page })).Page;
  return { items: d.media.map(normAnime).filter((x) => x.poster && x.format !== 'MUSIC' && !isPart(x.title, false)), more: !!(d.pageInfo && d.pageInfo.hasNextPage) };
}
async function animeById(id) {
  const q = 'query($id:Int){Media(id:$id,type:ANIME){' + ANI_FIELDS + '}}';
  return normAnime((await gql(q, { id })).Media);
}
function animeSeason() {
  const d = new Date(); const m = d.getMonth();
  return { season: m < 3 ? 'WINTER' : m < 6 ? 'SPRING' : m < 9 ? 'SUMMER' : 'FALL', year: d.getFullYear() };
}

// ---- details
async function movieDetail(id) {
  const d = await tmdb('movie/' + id, { append_to_response: 'external_ids,credits,similar' });
  const it = normTmdb(d, 'movie');
  it.imdbId = d.imdb_id || (d.external_ids && d.external_ids.imdb_id) || '';
  it.runtime = d.runtime || 0;
  it.genres = (d.genres || []).map((g) => g.name);
  it.tagline = d.tagline || '';
  it.cast = ((d.credits && d.credits.cast) || []).slice(0, 12).map((c) => c.name);
  it.similar = ((d.similar && d.similar.results) || []).map((r) => normTmdb(r, 'movie')).filter((x) => x && x.poster).slice(0, 14);
  return it;
}
async function tvDetail(id) {
  const d = await tmdb('tv/' + id, { append_to_response: 'external_ids,credits,similar' });
  const it = normTmdb(d, 'tv');
  it.imdbId = (d.external_ids && d.external_ids.imdb_id) || '';
  it.genres = (d.genres || []).map((g) => g.name);
  it.seasons = (d.seasons || []).filter((s) => s.season_number > 0 || (d.seasons.length === 1));
  it.cast = ((d.credits && d.credits.cast) || []).slice(0, 12).map((c) => c.name);
  it.similar = ((d.similar && d.similar.results) || []).map((r) => normTmdb(r, 'tv')).filter((x) => x && x.poster).slice(0, 14);
  it.last = d.last_episode_to_air ? { season: d.last_episode_to_air.season_number, episode: d.last_episode_to_air.episode_number } : null;
  it.next = d.next_episode_to_air ? { season: d.next_episode_to_air.season_number, episode: d.next_episode_to_air.episode_number, at: Date.parse(d.next_episode_to_air.air_date) || 0 } : null;
  return it;
}
async function seasonDetail(id, n) {
  const d = await tmdb('tv/' + id + '/season/' + n);
  return (d.episodes || []).map((e) => ({
    number: e.episode_number, title: e.name || ('Episode ' + e.episode_number), overview: e.overview || '',
    still: e.still_path ? img(e.still_path, 'w300') : '', runtime: e.runtime || 0, air: e.air_date || ''
  }));
}

// ---- video servers (same list as the Android app)
function movieSources(imdb, id) {
  const l = [
    ['VidSrc', 'https://vidsrc.sh/embed/movie/' + id], ['VidLink', 'https://vidlink.pro/movie/' + id], ['VidCore', 'https://vidcore.net/movie/' + id + '?autoPlay=true'],
    ['VidRock', 'https://vidrock.net/movie/' + id], ['VidRock', 'https://vidrock.ru/movie/' + id], ['VIDEASY', 'https://player.videasy.net/movie/' + id],
    ['VidFast', 'https://vidfast.vc/movie/' + id], ['VidKing', 'https://www.vidking.net/embed/movie/' + id + '?autoPlay=true'],
    ['111Movies', 'https://111movies.net/movie/' + id], ['Peachify', 'https://peachify.pro/embed/movie/' + id], ['Peachify', 'https://peachify.top/embed/movie/' + id],
    ['SuperFlix', 'https://superflixapi.pro/filme/' + id], ['VidNest', 'https://vidnest.fun/movie/' + id],
    ['2Embed', 'https://www.2embed.online/embed/movie/' + id], ['AutoEmbed', 'https://autoembed.cc/movie/tmdb/' + id], ['AutoEmbed', 'https://autoembed.me/movie/tmdb/' + id],
    ['SuperEmbed VIP', 'https://multiembed.mov/directstream.php?video_id=' + id + '&tmdb=1'],
    ['SuperEmbed', 'https://multiembed.mov/?video_id=' + id + '&tmdb=1']
  ];
  if (imdb) {
    l.push(['AutoEmbed(I)', 'https://autoembed.cc/movie/imdb/' + imdb]);
    l.push(['SuperEmbed VIP(I)', 'https://multiembed.mov/directstream.php?video_id=' + imdb]);
  }
  return l.map((x) => ({ label: x[0], url: x[1] }));
}
function tvSources(imdb, id, s, e) {
  const t = '/' + id + '/' + s + '/' + e;
  const l = [
    ['VidSrc', 'https://vidsrc.sh/embed/tv/' + id + '/' + s + '/' + e], ['VidLink', 'https://vidlink.pro/tv' + t], ['VidCore', 'https://vidcore.net/tv' + t + '?autoPlay=true'],
    ['VidRock', 'https://vidrock.net/tv' + t], ['VidRock', 'https://vidrock.ru/tv' + t], ['VIDEASY', 'https://player.videasy.net/tv' + t],
    ['VidFast', 'https://vidfast.vc/tv' + t], ['VidKing', 'https://www.vidking.net/embed/tv' + t + '?autoPlay=true'],
    ['111Movies', 'https://111movies.net/tv' + t], ['Peachify', 'https://peachify.pro/embed/tv' + t], ['Peachify', 'https://peachify.top/embed/tv' + t],
    ['SuperFlix', 'https://superflixapi.pro/serie' + t], ['VidNest', 'https://vidnest.fun/tv' + t],
    ['2Embed', 'https://www.2embed.online/embed/tv' + t], ['AutoEmbed', 'https://autoembed.cc/tv/tmdb' + t], ['AutoEmbed', 'https://autoembed.me/tv/tmdb/' + id + '-' + s + '-' + e],
    ['SuperEmbed VIP', 'https://multiembed.mov/directstream.php?video_id=' + id + '&tmdb=1&s=' + s + '&e=' + e],
    ['SuperEmbed', 'https://multiembed.mov/?video_id=' + id + '&tmdb=1&s=' + s + '&e=' + e]
  ];
  if (imdb) {
    l.push(['AutoEmbed(I)', 'https://autoembed.cc/tv/imdb/' + imdb + '/' + s + '/' + e]);
    l.push(['SuperEmbed VIP(I)', 'https://multiembed.mov/directstream.php?video_id=' + imdb + '&s=' + s + '&e=' + e]);
  }
  return l.map((x) => ({ label: x[0], url: x[1] }));
}
function animeSources(anilistId, idMal, season, ep) {
  const l = [];
  if (idMal > 0) {
    l.push(['VidLink Sub', 'https://vidlink.pro/anime/' + idMal + '/' + ep + '/sub']);
    l.push(['VidLink Dub', 'https://vidlink.pro/anime/' + idMal + '/' + ep + '/dub?fallback=true']);
  }
  l.push(['VIDEASY', 'https://player.videasy.net/anime/' + anilistId + '/' + ep]);
  l.push(['SuperFlix', 'https://superflixapi.pro/serie/' + anilistId + '/' + (season || 1) + '/' + ep]);
  l.push(['AutoEmbed Sub', 'https://autoembed.cc/anime/anilist/' + anilistId + '/' + ep]);
  l.push(['AutoEmbed Dub', 'https://autoembed.cc/anime/anilist/' + anilistId + '/' + ep + '?dubbed=1']);
  l.push(['2Anime', 'https://2anime.xyz/embed/' + anilistId + '/' + ep]);
  l.push(['Yugen', 'https://yugen.to/embed/' + anilistId + '/' + ep]);
  return l.map((x) => ({ label: x[0], url: x[1] }));
}


// ---- single episodes and seasons that appear as their own search results (no video of their own)
const EP_RE = /(\bS\d{1,2}\s?E\d{1,3}\b|\bepisode\s*\d+\b|\bep\.?\s*\d+\b|\bE\d{1,3}\s*[:\-]|\b\d+x\d{1,3}\b)/i;
const SEASON_RE = /[:\-\u2013(]\s*(season|series|saison|staffel|temporada|stagione)\s*\d+\b|\b(season|saison|staffel|temporada)\s*\d+\s*(episode|ep)\b|\b(S\d{1,2})\s*$/i;
function isPart(title, checkSeasons) {
  if (!title) return false;
  return EP_RE.test(title) || (checkSeasons && SEASON_RE.test(title));
}

/** A release date in the future (movies not out yet). */
function futureRelease(date) {
  if (!date) return false;
  const t = Date.parse(date);
  return !isNaN(t) && t > Date.now();
}

// ---- saved pages (offline)
/** Stores a title's page data (details, every season, similar titles) and its pictures, and pins it so it is never cleaned up. */
async function savePageOffline(it) {
  cache.clear();
  COLLECT = [];
  const pics = [it.poster, it.posterFull, it.backdrop];
  try {
    if (it.pinSource) { /* a source title has no database page; its details are kept in the list itself */ }
    else if (it.type === 'movie') { const d = await movieDetail(it.id); (d.similar || []).forEach((x) => pics.push(x.poster)); pics.push(d.backdrop); }
    else if (it.type === 'tv') {
      const d = await tvDetail(it.id);
      (d.similar || []).forEach((x) => pics.push(x.poster)); pics.push(d.backdrop);
      for (const s of d.seasons || []) { pics.push(s.poster_path ? img(s.poster_path, 'w185') : ''); (await seasonDetail(it.id, s.season_number)).forEach((e) => pics.push(e.still)); }
    } else { const d = await animeById(it.id); pics.push(d.backdrop, d.poster, d.posterFull); }
    if (it.type === 'anime') { try { await window.fh.anime.series(S.settings.stream.animeSite, animeRef(it)); } catch (e) { /* episodes list is optional */ } }
    const keys = COLLECT.slice();
    await window.fh.offline.pin(keys, true);
    pics.filter(Boolean).forEach((u) => { const i = new Image(); i.src = u; });        // fills the picture cache
    S.saved = S.saved || {};
    S.saved[keyOf(it)] = Object.assign(slim(it), { t: Date.now(), keys });
    save();
    return true;
  } finally { COLLECT = null; }
}
async function removeSavedPage(it) {
  const s = (S.saved || {})[keyOf(it)];
  if (s && s.keys) await window.fh.offline.pin(s.keys, false);
  if (S.saved) delete S.saved[keyOf(it)];
  save();
}
const isSavedPage = (it) => !!(S.saved && S.saved[keyOf(it)]);
