'use strict';
/* The pages: Home, Movies, TV, Anime, Search, Details, Library, Downloads. */

// ------------------------------------------------------------------ navigation
const stack = [];
let renderToken = 0;
let heroTimer = null;

function go(name, args, opts) {
  const cur = stack[stack.length - 1];
  if (cur) cur.scroll = $('#view').scrollTop;
  if (!(opts && opts.replace)) stack.push({ name, args: args || {}, scroll: 0 });
  else stack[stack.length - 1] = { name, args: args || {}, scroll: 0 };
  paint(0);
}
function back() {
  if (stack.length <= 1) return;
  stack.pop();
  paint(stack[stack.length - 1].scroll || 0);
}
const root = (name, args) => { stack.length = 0; go(name, args); };

const PAGES = {};
async function paint(scrollTo) {
  const cur = stack[stack.length - 1];
  const tok = ++renderToken;
  clearInterval(heroTimer);
  const v = $('#view');
  const top = ['home', 'movies', 'tv', 'anime', 'library', 'downloads', 'more'];
  const base = top.includes(cur.name) ? cur.name : (cur.name === 'details' || cur.name === 'search' ? (cur.args.from || null) : (cur.name.startsWith('set-') || ['stats', 'storage', 'backup', 'about', 'help', 'terms', 'errorlog'].includes(cur.name) ? 'more' : null));
  $$('.nav').forEach((n) => n.classList.toggle('on', n.dataset.go === base));
  $('#backBtn').style.visibility = stack.length > 1 ? 'visible' : 'hidden';
  v.innerHTML = '<div class="empty">Loading…</div>';
  try {
    const fn = PAGES[cur.name];
    const html = await fn(cur.args, () => tok === renderToken);
    if (tok !== renderToken) return;
    v.innerHTML = '';
    if (typeof html === 'string') v.innerHTML = html; else if (html) v.appendChild(html);
    if (PAGES[cur.name + ':after']) PAGES[cur.name + ':after'](v, cur.args, () => tok === renderToken);
    v.scrollTop = scrollTo || 0;
  } catch (e) {
    if (tok !== renderToken) return;
    v.innerHTML = '<div class="empty">Something went wrong: ' + esc(e.message || e) + '<br><br><button class="btn" id="retryBtn">Try again</button></div>';
    $('#retryBtn').onclick = () => paint(0);
  }
}

// ------------------------------------------------------------------ pieces
function card(it, opts) {
  opts = opts || {};
  const p = opts.progress;
  const meta = opts.meta || [it.year, it.type === 'movie' ? 'Movie' : it.type === 'tv' ? 'TV' : 'Anime'].filter(Boolean).join(' · ');
  return '<div class="card" data-open="' + esc(it.type + ':' + it.id) + '"><div class="pic" style="background-image:url(\'' + esc(it.poster) + '\')">' +
    (opts.tag ? '<span class="tag">' + esc(opts.tag) + '</span>' : '') +
    (it.rating ? '<span class="rate">★ ' + it.rating + '</span>' : '') +
    (p ? '<div class="bar"><i style="width:' + Math.round(p * 100) + '%"></i></div>' : '') +
    '</div><div class="t">' + esc(it.title) + '</div><div class="m">' + esc(meta) + '</div></div>';
}
function rowHtml(title, items, optsFn) {
  if (!items || !items.length) return '';
  return '<h2>' + esc(title) + '</h2><div class="rowwrap"><button class="rowbtn l">‹</button><div class="row">' + items.map((i) => card(i, optsFn ? optsFn(i) : null)).join('') + '</div><button class="rowbtn r">›</button></div>';
}
function gridHtml(items, optsFn) { return '<div class="grid' + (S.settings.general.gridCols > 0 ? ' cols' : '') + '">' + items.map((i) => card(i, optsFn ? optsFn(i) : null)).join('') + '</div>'; }

// remember what was shown so a click can find the full item
const SEEN = new Map();
function remember(items) { for (const i of items || []) SEEN.set(i.type + ':' + i.id, i); return items; }

document.addEventListener('click', (e) => {
  const rb = e.target.closest('.rowbtn');
  if (rb) { const r = rb.parentElement.querySelector('.row'); r.scrollBy({ left: (rb.classList.contains('l') ? -1 : 1) * r.clientWidth * 0.85 }); return; }
  const c = e.target.closest('[data-open]');
  if (c && !e.target.closest('button')) {
    const [type, id] = c.dataset.open.split(':');
    openItem(type, +id, c.dataset.from);
  }
});
/** The copy of a title kept in the list or history (a source title has no AniList page, so it must open from this). */
function savedItem(type, id) {
  const k = type + ':' + id;
  return S.list[k] || S.hist.find((h) => h.type === type && h.id === id) || null;
}
function openItem(type, id, from) {
  const cur = stack[stack.length - 1];
  go('details', { type, id, from: from || (cur && ['home', 'movies', 'tv', 'anime', 'library'].includes(cur.name) ? cur.name : null), seed: SEEN.get(type + ':' + id) || savedItem(type, id) });
}

// ------------------------------------------------------------------ Home
PAGES.home = async (args, alive) => {
  const [tr, pm, pt, tm, an] = await Promise.all([
    tmdbList('trending/all/week').catch(() => []),
    tmdbList('movie/popular', 'movie').catch(() => []),
    tmdbList('tv/popular', 'tv').catch(() => []),
    tmdbList('movie/top_rated', 'movie').catch(() => []),
    animeList('TRENDING_DESC').catch(() => [])
  ]);
  remember([].concat(tr, pm, pt, tm, an));
  const trend = visible(tr).filter((x) => x.backdrop);
  const heroes = trend.slice(0, 6);
  const cont = S.hist.filter((x) => !isPriv(x)).slice(0, 14);
  let html = '';
  if (heroes.length) {
    html += '<div class="hero" id="hero">' + '</div>';
  }
  const G = S.settings.general;
  if (cont.length && G.showContinue !== false) {
    remember(cont);
    html += rowHtml('Continue watching', cont, (i) => {
      const p = getProg(i, i.season, i.episode);
      return { progress: p && p.dur ? Math.min(1, p.pos / p.dur) : 0, meta: i.type === 'movie' ? 'Movie' : i.type === 'anime' ? 'Episode ' + i.episode : 'S' + i.season + ' E' + i.episode };
    });
  }
  const mine = Object.values(S.list).filter((x) => !isPriv(x)).sort((a, b) => b.t - a.t).slice(0, 14);
  if (mine.length && G.showMyList !== false) { remember(mine); html += rowHtml('My list', mine); }
  if (G.showTop10 !== false && trend.length) html += rowHtml('Top 10 this week', trend.slice(0, 10), (i) => ({ tag: '#' + (trend.indexOf(i) + 1) }));
  html += rowHtml('Trending anime', visible(an)) + rowHtml('Popular movies', visible(pm)) + rowHtml('Popular TV shows', visible(pt)) + rowHtml('Top rated movies', visible(tm));
  const wrap = document.createElement('div');
  wrap.innerHTML = html || '<div class="empty">Nothing to show. Check your internet connection.</div>';
  wrap._heroes = heroes;
  return wrap;
};
PAGES['home:after'] = (v) => {
  const wrap = v.firstChild;
  const heroes = (wrap && wrap._heroes) || [];
  const hero = $('#hero', v);
  if (!hero || !heroes.length) return;
  let i = 0;
  const show = (n) => {
    i = n;
    const it = heroes[i];
    hero.style.backgroundImage = "url('" + it.backdrop + "')";
    hero.innerHTML = '<div class="in"><h1>' + esc(it.title) + '</h1><div class="meta">' + esc([it.type === 'movie' ? 'Movie' : 'TV', it.year, it.rating ? '★ ' + it.rating : ''].filter(Boolean).join(' · ') + '') + '</div><p>' + esc(it.overview) + '</p>' +
      '<div class="acts"><button class="btn primary" data-hplay>▶ Play</button><button class="btn" data-hinfo>ⓘ Details</button><button class="btn" data-hlist>' + (inList(it) ? '✓ In my list' : '+ My list') + '</button></div></div>' +
      '<div class="dots">' + heroes.map((x, k) => '<i class="' + (k === i ? 'on' : '') + '" data-d="' + k + '"></i>').join('') + '</div>';
    $('[data-hplay]', hero).onclick = () => { if (it.type === 'movie') startPlay(it, 1, 1); else openItem(it.type, it.id); };
    $('[data-hinfo]', hero).onclick = () => openItem(it.type, it.id);
    $('[data-hlist]', hero).onclick = () => { toggleList(it); show(i); };
    $$('[data-d]', hero).forEach((d) => { d.onclick = () => { show(+d.dataset.d); restart(); }; });
  };
  const restart = () => { clearInterval(heroTimer); heroTimer = setInterval(() => show((i + 1) % heroes.length), 7000); };
  show(0);
  restart();
};

// ------------------------------------------------------------------ Movies / TV / Anime
const CATS = {
  movie: [['Trending', 'trending/movie/week'], ['Popular', 'movie/popular'], ['Top rated', 'movie/top_rated'], ['In theatres', 'movie/now_playing']],
  tv: [['Trending', 'trending/tv/week'], ['Popular', 'tv/popular'], ['Top rated', 'tv/top_rated'], ['On air', 'tv/on_the_air']]
};
PAGES.movies = (a) => browse('movie', a);
PAGES.tv = (a) => browse('tv', a);
async function browse(kind, args) {
  const cats = CATS[kind];
  const cat = args.cat || 0;
  const page = args.page || 1;
  const items = visible(remember(await tmdbList(cats[cat][1], kind, { page })));
  const wrap = document.createElement('div');
  wrap.innerHTML = '<h1>' + (kind === 'movie' ? 'Movies' : 'TV Shows') + '</h1><div class="chips">' + cats.map((c, i) => '<button class="chip ' + (i === cat ? 'on' : '') + '" data-cat="' + i + '">' + c[0] + '</button>').join('') + '</div>' + gridHtml(items) +
    '<div style="text-align:center;margin-top:24px">' + (page > 1 ? '<button class="btn" data-pg="' + (page - 1) + '">‹ Previous</button> ' : '') + '<button class="btn" data-pg="' + (page + 1) + '">Next page ›</button></div>';
  $$('[data-cat]', wrap).forEach((b) => { b.onclick = () => go(kind === 'movie' ? 'movies' : 'tv', { cat: +b.dataset.cat }, { replace: true }); });
  $$('[data-pg]', wrap).forEach((b) => { b.onclick = () => go(kind === 'movie' ? 'movies' : 'tv', { cat, page: +b.dataset.pg }, { replace: true }); });
  return wrap;
}

const ANIME_CATS = [['Trending', 'TRENDING_DESC', ''], ['Popular', 'POPULARITY_DESC', ''], ['Top rated', 'SCORE_DESC', ''], ['This season', 'POPULARITY_DESC', null], ['Airing now', 'POPULARITY_DESC', ',status:RELEASING']];
async function adultPage(args) {
  const q = args.q || '';
  const page = args.page || 1;
  const wrap = document.createElement('div');
  wrap.innerHTML = '<div style="display:flex;align-items:center;gap:12px;margin-bottom:10px"><h1 style="margin:0;flex:1">Anime 18+</h1><button class="btn small" id="adultOff">Back to anime</button></div>' +
    '<form id="adultForm" class="animebar"><input id="adultQ" class="field" style="flex:1;max-width:420px" placeholder="Search 18+ anime" value="' + esc(q) + '"><button class="btn small">Search</button></form><div id="adultBody"><div class="empty">Loading…</div></div>';
  $('#adultOff', wrap).onclick = () => { S.settings.adult.mode = false; save(); go('anime', {}, { replace: true }); };
  $('#adultForm', wrap).onsubmit = (e) => { e.preventDefault(); go('anime', { q: $('#adultQ', wrap).value.trim() }, { replace: true }); };
  const r = q ? await window.fh.adult.search(q) : await window.fh.adult.latest(page);
  const body = $('#adultBody', wrap);
  if (!r.ok) body.innerHTML = '<div class="empty">Could not load: ' + esc(r.error || '') + '</div>';
  else if (!r.items.length) body.innerHTML = '<div class="empty">Nothing found.</div>';
  else {
    remember(r.items);
    body.innerHTML = gridHtml(r.items, (i) => ({ meta: i.format || '' })) + (q ? '' : '<div style="text-align:center;margin-top:24px">' + (page > 1 ? '<button class="btn" data-pg="' + (page - 1) + '">‹ Previous</button> ' : '') + '<button class="btn" data-pg="' + (page + 1) + '">Next page ›</button></div>');
    $$('[data-pg]', body).forEach((b) => { b.onclick = () => go('anime', { page: +b.dataset.pg }, { replace: true }); });
  }
  return wrap;
}
PAGES.anime = async (args) => {
  if (S.settings.adult.enabled && S.settings.adult.mode) return adultPage(args);
  const cat = args.cat || 0, page = args.page || 1;
  let extra = ANIME_CATS[cat][2];
  if (extra === null) { const s = animeSeason(); extra = ',season:' + s.season + ',seasonYear:' + s.year; }
  const items = visible(remember(await animeList(ANIME_CATS[cat][1], page, extra)));
  const wrap = document.createElement('div');
  wrap.innerHTML = '<h1>Anime</h1><div class="chips">' + ANIME_CATS.map((c, i) => '<button class="chip ' + (i === cat ? 'on' : '') + '" data-cat="' + i + '">' + c[0] + '</button>').join('') + (S.settings.adult.enabled ? '<button class="chip" id="adultOn">18+</button>' : '') + '</div>' + gridHtml(items, (i) => ({ meta: i.episodes ? i.episodes + ' episodes' : (i.status === 'RELEASING' ? 'Airing' : '') })) +
    '<div style="text-align:center;margin-top:24px">' + (page > 1 ? '<button class="btn" data-pg="' + (page - 1) + '">‹ Previous</button> ' : '') + '<button class="btn" data-pg="' + (page + 1) + '">Next page ›</button></div>';
  const ao = $('#adultOn', wrap);
  if (ao) ao.onclick = () => { S.settings.adult.mode = true; save(); go('anime', {}, { replace: true }); };
  $$('[data-cat]', wrap).forEach((b) => { b.onclick = () => go('anime', { cat: +b.dataset.cat }, { replace: true }); });
  $$('[data-pg]', wrap).forEach((b) => { b.onclick = () => go('anime', { cat, page: +b.dataset.pg }, { replace: true }); });
  return wrap;
};

PAGES.search = async (args, alive) => {
  const q = args.q;
  const wrap = document.createElement('div');
  wrap.innerHTML = '<h1>Results for “' + esc(q) + '”</h1><div class="grid" id="sGrid"></div><div class="empty" id="sNote">Searching…</div>';
  const grid = wrap.querySelector('#sGrid'), note = wrap.querySelector('#sNote');
  const seen = new Set();
  let page = 0, tmdbMore = true, animeMore = true, busy = false, total = 0;
  const scroller = $('#view');
  async function more() {
    if (busy || !(tmdbMore || animeMore)) return;
    busy = true;
    const p = page + 1;
    const [m, a] = await Promise.all([
      tmdbMore ? tmdb('search/multi', { query: q, page: p }).then((d) => { tmdbMore = p < (d.total_pages || 1); return (d.results || []).map((r) => normTmdb(r)).filter((x) => x && x.poster && !isPart(x.title, true)); }).catch(() => { tmdbMore = false; return []; }) : [],
      animeMore ? animeSearchPage(q, p).then((r) => { animeMore = r.more; return r.items; }).catch(() => { animeMore = false; return []; }) : []
    ]);
    if (!alive()) { busy = false; return; }
    page = p;
    const fresh = [].concat(m, a).filter((i) => { const k = i.type + ':' + i.id; if (seen.has(k)) return false; seen.add(k); return true; });
    remember(fresh);
    const vis = visible(fresh);
    total += vis.length;
    grid.insertAdjacentHTML('beforeend', vis.map((i) => card(i, null)).join(''));
    busy = false;
    note.textContent = total ? (tmdbMore || animeMore ? 'Loading more…' : 'End of results') : (tmdbMore || animeMore ? 'Searching…' : 'Nothing found.');
    if (!(tmdbMore || animeMore)) note.classList.add('small');
    check();
  }
  function check() {
    if (!scroller.contains(wrap)) return;
    if (!(tmdbMore || animeMore)) return;
    if (scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 700) more();
  }
  const onScroll = () => { if (!scroller.contains(wrap)) { scroller.removeEventListener('scroll', onScroll); return; } check(); };
  scroller.addEventListener('scroll', onScroll);
  setTimeout(more, 0);
  return wrap;
};

// ------------------------------------------------------------------ Downloads state
const DL = new Map();
const dlKey = (it, s, e) => it.type + ':' + it.id + ':' + (it.type === 'movie' ? 0 : s) + ':' + (it.type === 'movie' ? 0 : e);
function dlFor(it, s, e) { return DL.get(dlKey(it, s, e)) || null; }
function dlFile(it, s, e) { const d = dlFor(it, s, e); return d && d.status === 'done' && d.file ? d.file : null; }

async function startDownload(it, s, e, epTitle, qualityOverride) {
  if (!it.type) return;
  let detail = it;
  if (it.type !== 'anime' && it.imdbId === undefined) {
    try { detail = it.type === 'movie' ? await movieDetail(it.id) : await tvDetail(it.id); } catch (err) { detail = it; }
  }
  if (it.type === 'anime' && !it.idMal && !it.pinSource) { try { detail = Object.assign({}, it, await animeById(it.id)); } catch (err) { detail = it; } }
  if (it.type === 'anime' && it.pinSource) detail = Object.assign({}, detail, { pinSource: it.pinSource, pinUrl: it.pinUrl });
  const info = await window.fh.info();
  let q = qualityOverride || S.settings.dl.quality;
  if (q === 'ask') {
    const opts = [['best', 'Best available'], ['1080', '1080p'], ['720', '720p'], ['480', '480p'], ['360', '360p']];
    const i = await choose('Download quality', opts.map((x) => x[1]), 'Picks the closest quality the server offers (some servers offer only one).');
    if (i < 0) return null;
    q = opts[i][0];
  }
  const req = {
    key: dlKey(it, s, e), type: it.type, id: it.id, title: it.title, poster: it.poster, season: it.type === 'movie' ? 0 : s, episode: it.type === 'movie' ? 0 : e, epTitle: epTitle || '',
    dir: S.settings.dl.dir || info.videos,
    maxHeight: q === 'best' ? 0 : parseInt(q, 10) || 0, parallel: S.settings.dl.parallel,
    subs: { on: S.settings.dl.subs, type: it.type, tmdbId: it.id, imdbId: detail.imdbId || '', title: it.title, season: s, episode: e, lang: S.settings.sub.lang, wyzieKey: S.settings.sub.wyzieKey || '' }
  };
  if (it.type === 'anime') {
    req.anime = { ref: animeRef(detail), episode: e, dub: animeDub(), pref: S.settings.stream.animeSite };
    req.embedUrls = [];
  } else req.embedUrls = webOrder(sourcesFor(detail, s, e), detail);
  const d = await window.fh.dl.start(req);
  DL.set(d.key, d);
  updateDlBadge();
  toast('Download started: ' + it.title + (it.type === 'movie' ? '' : ' ' + (it.type === 'anime' ? 'E' + e : 'S' + s + 'E' + e)));
  return d;
}

function sourcesFor(it, s, e) {
  if (it.type === 'movie') return movieSources(it.imdbId, it.id);
  if (it.type === 'tv') return tvSources(it.imdbId, it.id, s, e);
  // anime: the embed servers are only the last resort after every anime site
  const l = animeSources(it.id, it.idMal || 0, 1, e);
  const dub = animeDub();
  const pref = l.filter((x) => (dub ? /Dub/i : /^(?!.*Dub)/i).test(x.label));
  return pref.concat(l.filter((x) => !pref.includes(x)));
}

function updateDlBadge() {
  const n = Array.from(DL.values()).filter((d) => ['queued', 'resolving', 'downloading'].includes(d.status)).length;
  const b = $('#dlBadge');
  b.hidden = !n; b.textContent = n;
}

// ------------------------------------------------------------------ Details
PAGES.details = async (args, alive) => {
  const { type, id } = args;
  let it;
  if (type === 'movie') it = await movieDetail(id);
  else if (type === 'tv') it = await tvDetail(id);
  else if ((args.seed && args.seed.pinSource) || (savedItem(type, id) && savedItem(type, id).pinSource)) it = (args.seed && args.seed.pinSource) ? args.seed : savedItem(type, id);
  else {
    try { it = await animeById(id); }
    catch (err) {
      const kept = args.seed || savedItem(type, id);
      if (!kept) throw err;                      // nothing saved to fall back on
      it = Object.assign({ overview: '', alts: [] }, kept);
    }
  }
  if (args.seed && args.seed.posterFull && !it.posterFull) it.posterFull = args.seed.posterFull;
  SEEN.set(type + ':' + id, it);
  const wrap = document.createElement('div');
  wrap._it = it;
  const key = keyOf(it);
  const prog = type === 'movie' ? getProg(it, 1, 1) : null;
  wrap.innerHTML = '<div class="dhead" style="background-image:url(\'' + esc(it.backdrop || it.poster) + '\')"><div class="dposter" id="dposter" title="Click to see it full size" style="background-image:url(\'' + esc(it.poster) + '\')"></div><div class="dinfo">' +
    '<h1>' + esc(it.title) + '</h1>' + (it.alts && it.alts.length ? '<div class="small" style="margin-bottom:6px">Also known as: ' + esc(it.alts.slice(0, 4).join(' · ')) + '</div>' : '') + '<div class="meta">' + esc([it.year, type === 'movie' ? 'Movie' : type === 'tv' ? 'TV' : 'Anime', it.runtime ? it.runtime + ' min' : '', it.episodes ? it.episodes + ' episodes' : '', it.rating ? '★ ' + it.rating : '', (it.genres || []).slice(0, 3).join(', ')].filter(Boolean).join(' · ')) + '</div>' +
    (it.tagline ? '<div class="sub" style="font-style:italic;margin-bottom:8px">' + esc(it.tagline) + '</div>' : '') +
    '<p>' + esc(it.overview || 'No description yet.') + '</p><div class="acts" id="dacts"></div>' +
    (it.cast && it.cast.length ? '<div class="small">Cast: ' + esc(it.cast.slice(0, 8).join(', ')) + '</div>' : '') +
    (it.next ? '<div class="small" style="margin-top:6px">Next episode: ' + (it.type === 'anime' ? 'Episode ' + it.next.episode : 'S' + it.next.season + ' E' + it.next.episode) + ' on ' + new Date(it.next.at).toLocaleDateString() + '</div>' : '') +
    '</div></div><div id="dbody"></div>';
  void key; void prog; void alive;
  return wrap;
};
PAGES['details:after'] = (v, args, alive) => {
  const wrap = v.firstChild;
  const it = wrap._it;
  if (!it) return;
  $('#dposter', v).onclick = () => posterViewer(it);
  const acts = $('#dacts', v);
  const drawActs = () => {
    const last = S.hist.find((h) => keyOf(h) === keyOf(it));
    let resume = '';
    if (it.type === 'movie' && futureRelease(it.date)) {
      resume = '';
    } else if (it.type === 'movie') {
      const p = getProg(it, 1, 1);
      resume = '<button class="btn primary" data-play>▶ ' + (p && p.pos > 10 && !p.watched ? 'Resume' : 'Play') + '</button>' +
        '';
    } else if (last) {
      resume = '<button class="btn primary" data-cont>▶ Continue ' + (it.type === 'anime' ? 'E' + last.episode : 'S' + last.season + ' E' + last.episode) + '</button>';
    }
    acts.innerHTML = resume + '<button class="btn" data-list>' + (inList(it) ? '✓ In my list' : '+ My list') + '</button>' +
      '<button class="btn" data-fav>' + (isFav(it) ? '♥ Favourite' : '♡ Favourite') + '</button>' +
      '<button class="btn" data-status>' + (getStatus(it) ? 'Status: ' + esc((STATUSES.find((x) => x[0] === getStatus(it)) || ['', ''])[1]) : 'Set status') + '</button>' +
      '<button class="btn" data-save>' + (isSavedPage(it) ? '✓ Saved for offline' : '⇩ Save page') + '</button>' +
      '<button class="btn" data-share>Share</button>' +
      (S.pin ? '<button class="btn" data-priv>' + (isPriv(it) ? '🔓 Remove from private' : '🔒 Move to private') + '</button>' : '');
    const q = (s) => $(s, acts);
    if (q('[data-play]')) q('[data-play]').onclick = () => startPlay(it, 1, 1);
    if (q('[data-dl]')) q('[data-dl]').onclick = () => startDownload(it, 1, 1, '');
    if (q('[data-cont]')) q('[data-cont]').onclick = () => { const l = S.hist.find((h) => keyOf(h) === keyOf(it)); startPlay(it, l.season, l.episode); };
    q('[data-list]').onclick = () => { toggleList(it); drawActs(); };
    q('[data-status]').onclick = async () => { const i = await choose('Set status', STATUSES.map((x) => x[1]).concat(['Remove status'])); if (i < 0) return; setStatus(it, i < STATUSES.length ? STATUSES[i][0] : ''); drawActs(); };
    q('[data-share]').onclick = () => { const url = it.type === 'anime' ? 'https://anilist.co/anime/' + it.id : 'https://www.themoviedb.org/' + (it.type === 'movie' ? 'movie/' : 'tv/') + it.id; navigator.clipboard.writeText(it.title + ' — Fountain Home\n' + url).then(() => toast('Link copied'), () => toast(url)); };
    q('[data-save]').onclick = async () => {
      if (isSavedPage(it)) { if (await ask('Remove the saved page?', 'The details and episode list are no longer kept for offline use.', 'Remove')) { await removeSavedPage(it); drawActs(); toast('Removed'); } return; }
      const btn = q('[data-save]'); btn.textContent = 'Saving…'; btn.disabled = true;
      try { await savePageOffline(it); toast('Saved. This page now opens without internet'); } catch (e) { toast('Could not save the page (no internet?)'); }
      drawActs();
    };
    q('[data-fav]').onclick = () => { toggleFav(it); drawActs(); };
    if (q('[data-priv]')) q('[data-priv]').onclick = () => {
      const k = keyOf(it);
      if (isPriv(it)) S.priv = S.priv.filter((x) => x !== k);
      else { S.priv.push(k); S.hist = S.hist.filter((h) => keyOf(h) !== k); }
      save(); drawActs(); toast(isPriv(it) ? 'Moved to the private library' : 'Removed from the private library');
    };
  };
  drawActs();
  const body = $('#dbody', v);
  if (it.type === 'tv') drawTv(body, it, alive);
  else if (it.type === 'movie') drawMovie(body, it);
  else if (it.type === 'anime') drawAnime(body, it);
  if (it.similar && it.similar.length) { remember(it.similar); body.insertAdjacentHTML('beforeend', rowHtml('More like this', visible(it.similar))); }
};

function epToolsHtml(it, s, e, title) {
  const p = getProg(it, s, e);
  const d = dlFor(it, s, e);
  const file = d && d.status === 'done' && d.file;
  let dlBtn;
  if (file) dlBtn = '<button class="on" data-act="subs" title="Subtitles">CC</button>';
  else if (d && ['queued', 'resolving', 'downloading'].includes(d.status)) dlBtn = '<button class="on" data-act="dlcancel" title="Cancel download">' + (d.status === 'downloading' ? d.progress + '%' : '…') + '</button>';
  else dlBtn = '<button data-act="dl" title="Download">⇩</button>';
  void title;
  return '<button data-act="play" title="' + (file ? 'Play the downloaded file' : 'Play') + '">▶</button>' + dlBtn +
    '<button class="' + (p && p.watched ? 'on' : '') + '" data-act="seen" title="Mark watched / not watched">✓</button>';
}
function paintEp(row, it, s, e, title) {
  const p = getProg(it, s, e);
  row.classList.toggle('watched', !!(p && p.watched));
  $('.tools', row).innerHTML = epToolsHtml(it, s, e, title);
  const bar = $('.bar > i', row);
  if (bar) bar.style.width = (p && p.dur && !p.watched ? Math.min(100, Math.round(p.pos / p.dur * 100)) : 0) + '%';
}
function wireEp(row, it, s, e, title) {
  row.dataset.dkey = dlKey(it, s, e);
  row.onclick = async (ev) => {
    const b = ev.target.closest('button[data-act]');
    if (!b) return;
    const act = b.dataset.act;
    if (act === 'play') startPlay(it, s, e, title);
    else if (act === 'dl') { await startDownload(it, s, e, title); paintEp(row, it, s, e, title); }
    else if (act === 'dlcancel') { await window.fh.dl.cancel(dlKey(it, s, e)); }
    else if (act === 'seen') { const p = getProg(it, s, e); setWatched(it, s, e, !(p && p.watched)); paintEp(row, it, s, e, title); }
    else if (act === 'subs') subtitleMenu(it, s, e);
  };
  paintEp(row, it, s, e, title);
}

/** Movie / TV: which server is tried first, and the servers that were marked as showing the wrong video. */
function serverBarHtml(it) {
  const cur = S.settings.stream.server || '';
  const wrong = wrongLabels(it);
  return '<div class="animebar"><span class="small">Server</span><select id="srvSel" class="field"><option value="">Automatic</option>' +
    DEFAULT_SERVERS.map((n) => '<option value="' + esc(n) + '"' + (n === cur ? ' selected' : '') + '>' + esc(n) + '</option>').join('') + '</select>' +
    (wrong.length ? '<span class="small">Skipped for this title: ' + esc(wrong.join(', ')) + '</span><button class="btn small" id="srvReset">Use them again</button>' : '') + '</div>';
}
function wireServerBar(body, it) {
  const sel = $('#srvSel', body);
  if (sel) sel.onchange = () => { S.settings.stream.server = sel.value; save(); toast(sel.value ? sel.value + ' is tried first' : 'Servers are tried automatically'); };
  const r = $('#srvReset', body);
  if (r) r.onclick = () => { clearWrong(it); toast('All servers can be used for this title again'); go('details', { type: it.type, id: it.id }, { replace: true }); };
}

function drawMovie(body, it) {
  if (futureRelease(it.date)) {
    body.insertAdjacentHTML('afterbegin', '<h2>Movie</h2><div class="empty" style="padding:30px 0;text-align:left">Not released yet · Releases ' + esc(new Date(it.date + 'T12:00:00').toLocaleDateString(undefined, { year: 'numeric', month: 'long', day: 'numeric' })) + '</div>');
    return;
  }
  body.insertAdjacentHTML('afterbegin', '<h2>Movie</h2>' + serverBarHtml(it) + '<div class="eps" id="eps"></div>');
  wireServerBar(body, it);
  const row = h('<div class="ep"><div class="num">▶</div><div class="still" style="background-image:url(\'' + esc(it.backdrop || it.poster) + '\')"><div class="bar" style="position:absolute;left:0;right:0;bottom:0"><i style="width:0"></i></div></div><div class="body"><div class="t">' + esc(it.title) + '</div><div class="small">' + esc([it.year, it.runtime ? it.runtime + ' min' : ''].filter(Boolean).join(' · ')) + '</div></div><div class="tools"></div></div>');
  $('#eps', body).appendChild(row);
  wireEp(row, it, 1, 1, '');
}

async function drawTv(body, it, alive) {
  const seasons = it.seasons || [];
  const last = S.hist.find((h) => keyOf(h) === keyOf(it));
  let cur = last ? last.season : (seasons[0] ? seasons[0].season_number : 1);
  body.insertAdjacentHTML('afterbegin', serverBarHtml(it) + '<h2>Episodes</h2><div class="chips" style="align-items:center"><select id="seasonSel" class="field">' + seasons.map((s) => '<option value="' + s.season_number + '"' + (s.season_number === cur ? ' selected' : '') + '>' + esc(s.name || 'Season ' + s.season_number) + '</option>').join('') + '</select><button class="btn small" id="dlSeason">⇩ Download…</button></div><div class="eps" id="eps"></div>');
  const load = async () => {
    const box = $('#eps', body);
    box.innerHTML = '<div class="empty">Loading episodes…</div>';
    let eps = [];
    try { eps = await seasonDetail(it.id, cur); } catch (e) { box.innerHTML = '<div class="empty">Could not load the episodes.</div>'; return; }
    if (!alive()) return;
    box.innerHTML = '';
    for (const ep of eps.filter((x) => !futureRelease(x.air))) {
      const row = h('<div class="ep"><div class="num">' + ep.number + '</div><div class="still" style="background-image:url(\'' + esc(ep.still) + '\')"><div class="bar" style="position:absolute;left:0;right:0;bottom:0"><i style="width:0"></i></div></div><div class="body"><div class="t">' + esc(ep.title) + '</div><div class="o">' + esc(ep.overview) + '</div><div class="small">' + esc([ep.air, ep.runtime ? ep.runtime + ' min' : ''].filter(Boolean).join(' · ')) + '</div></div><div class="tools"></div></div>');
      box.appendChild(row);
      wireEp(row, it, cur, ep.number, ep.title);
    }
    $('#dlSeason', body).onclick = () => downloadMany(it, cur, eps.map((e) => ({ s: cur, e: e.number, title: e.title })));
  };
  wireServerBar(body, it);
  $('#seasonSel', body).onchange = (e) => { cur = +e.target.value; load(); };
  load();
}

function animeEpCount(it) {
  if (it.episodes) return it.episodes;
  if (it.next) return Math.max(1, it.next.episode - 1);
  return 12;
}
let animeCountCb = null;
if (window.fh && window.fh.anime) window.fh.anime.onCount((c) => { if (animeCountCb) animeCountCb(c); });

function drawAnime(body, it) {
  const n = animeEpCount(it);
  const siteOpts = ANIME_SITES.map((x) => '<option value="' + esc(x) + '"' + (x === S.settings.stream.animeSite ? ' selected' : '') + '>' + esc(x) + '</option>').join('');
  body.insertAdjacentHTML('afterbegin',
    (it.pinSource ? '' : '<div class="animebar"><span class="small">Site</span><select id="siteSel" class="field">' + siteOpts + '</select>' +
      '<button class="chip" id="subChip">Subbed</button><button class="chip" id="dubChip">Dubbed</button></div>' +
      '<div class="small click" id="subdub" style="margin:2px 0 12px;cursor:pointer">Subbed / dubbed episodes — click to check</div>') +
    '<h2>Episodes</h2><div class="chips" style="align-items:center"><button class="btn small" id="dlSeason">⇩ Download…</button>' +
    '<input id="jumpEp" class="field" type="number" min="1" placeholder="Go to episode" style="width:140px"><span class="small" id="epNote">' + (it.status === 'RELEASING' && !it.episodes ? 'Still airing' : '') + '</span></div><div class="eps" id="eps"></div>');
  const box = $('#eps', body);
  let list = [];
  const paintList = (eps) => {
    list = eps;
    box.innerHTML = '';
    for (const x of eps) {
      const row = h('<div class="ep" data-epn="' + x.e + '"><div class="num">' + esc(String(x.e)) + '</div><div class="body"><div class="t">' + esc(x.title) + '</div><div class="bar" style="margin-top:6px;max-width:260px"><i style="width:0"></i></div></div><div class="tools"></div></div>');
      box.appendChild(row);
      wireEp(row, it, 1, x.e, x.title);
    }
  };
  const plain = [];
  for (let e = 1; e <= n; e++) plain.push({ s: 1, e, title: 'Episode ' + e });
  paintList(plain);
  $('#dlSeason', body).onclick = () => downloadMany(it, 1, list);
  $('#jumpEp', body).onkeydown = (ev) => {
    if (ev.key !== 'Enter') return;
    const row = box.querySelector('[data-epn="' + ev.target.value.trim() + '"]');
    if (row) { row.scrollIntoView({ block: 'center' }); row.classList.add('flash'); setTimeout(() => row.classList.remove('flash'), 1500); } else toast('No episode ' + ev.target.value);
  };

  // what the chosen site really has (airing shows, unknown counts, odd numbering)
  const load = async () => {
    const note = $('#epNote', body);
    if (it.pinSource) note.textContent = 'Loading the episodes…';
    const r = await window.fh.anime.series(S.settings.stream.animeSite, animeRef(it));
    if (!$('#eps')) return;
    if (r && r.ok && r.series.episodes && r.series.episodes.length) {
      const real = r.series.episodes.map((x) => ({ s: 1, e: x.number, title: x.name && !/^\d+$/.test(x.name) && x.name !== 'Episode ' + x.number ? x.name : 'Episode ' + x.number }));
      if (real.length !== plain.length || it.pinSource || real.some((x, i) => x.e !== plain[i].e)) paintList(real);
      note.textContent = 'Episodes from ' + (ANIME_SITES.find((z) => z.toLowerCase() === (r.series.sourceId || '').toLowerCase()) || r.series.sourceId);
    } else if (it.pinSource) note.textContent = (r && r.error) || 'No episodes found';
    else note.textContent = (it.status === 'RELEASING' && !it.episodes ? 'Still airing' : '');
  };
  load();

  if (it.pinSource) return;
  // site, sub / dub
  const styleLang = () => { const d = animeDub(); $('#subChip', body).classList.toggle('on', !d); $('#dubChip', body).classList.toggle('on', d); };
  $('#subChip', body).onclick = () => { S.settings.stream.animeLang = 'sub'; save(); styleLang(); };
  $('#dubChip', body).onclick = () => { S.settings.stream.animeLang = 'dub'; save(); styleLang(); };
  styleLang();
  $('#siteSel', body).onchange = async (ev) => {
    S.settings.stream.animeSite = ev.target.value; save();
    await window.fh.anime.forget(it.id);
    toast(ev.target.value === 'Auto' ? 'Sites are tried automatically' : ev.target.value + ' is tried first');
    paintList(plain);
    load();
  };
  // subbed / dubbed counts (asks the site about every episode, so only when clicked)
  const sd = $('#subdub', body);
  const show = (c, running) => { sd.textContent = 'Subbed ' + c.sub + '  ·  Dubbed ' + c.dub + (running ? '  — checking ' + c.checked + '/' + c.total : '  (of ' + c.total + ')'); };
  window.fh.anime.countCached(it.id).then((c) => { if (c && $('#subdub')) show(c, false); });
  sd.onclick = () => {
    sd.textContent = 'Checking…';
    animeCountCb = (c) => { if (c.id !== it.id || !$('#subdub')) return; if (c.error) { sd.textContent = 'Couldn’t check — click to retry'; return; } show(c, !c.done); };
    window.fh.anime.countStart(S.settings.stream.animeSite, animeRef(it));
  };
}

async function downloadMany(it, season, eps) {
  const unseen = eps.filter((x) => { const p = getProg(it, x.s, x.e); return !(p && p.watched); });
  const last = S.hist.find((h) => keyOf(h) === keyOf(it));
  const next = last ? eps.filter((x) => x.e > last.episode || x.s > last.season) : eps;
  const i = await choose('Download episodes', ['Next episode', 'Next 5', 'Next 10', 'All unwatched (' + unseen.length + ')', 'Whole list (' + eps.length + ')'], 'Episodes already downloaded are skipped.');
  if (i < 0) return;
  let pick = [];
  if (i === 0) pick = next.slice(0, 1); else if (i === 1) pick = next.slice(0, 5); else if (i === 2) pick = next.slice(0, 10);
  else if (i === 3) pick = unseen; else pick = eps;
  pick = pick.filter((x) => !dlFor(it, x.s, x.e) || ['failed', 'cancelled'].includes(dlFor(it, x.s, x.e).status));
  if (!pick.length) return toast('Nothing new to download');
  if (pick.length > 12 && !(await ask('Download ' + pick.length + ' episodes?', 'This uses a lot of space and data.', 'Download'))) return;
  for (const x of pick) await startDownload(it, x.s, x.e, x.title);
}

async function subtitleMenu(it, s, e) {
  const d = dlFor(it, s, e);
  if (!d || !d.file) return;
  const cur = await window.fh.readSubsFor(d.file);
  const i = await choose('Subtitles', ['Download subtitles (choose a language)', 'Choose a subtitle file from this computer', 'Remove subtitles'], cur ? 'This video has subtitles now.' : 'This video has no subtitles yet.');
  if (i === 0) {
    const langs = [['en', 'English'], ['es', 'Spanish'], ['fr', 'French'], ['de', 'German'], ['pt', 'Portuguese'], ['it', 'Italian'], ['ar', 'Arabic'], ['ru', 'Russian'], ['tr', 'Turkish'], ['id', 'Indonesian'], ['hi', 'Hindi'], ['ja', 'Japanese'], ['ko', 'Korean'], ['zh', 'Chinese']];
    const k = await choose('Language', langs.map((l) => l[1]));
    if (k < 0) return;
    toast('Looking for ' + langs[k][1] + ' subtitles…');
    let imdb = it.imdbId || '';
    if (!imdb && it.type !== 'anime') { try { const dd = it.type === 'movie' ? await movieDetail(it.id) : await tvDetail(it.id); imdb = dd.imdbId; } catch (err) { /* none */ } }
    const vtt = await window.fh.findSubs({ type: it.type, tmdbId: it.id, imdbId: imdb, title: it.title, season: s, episode: e, lang: langs[k][0] });
    if (vtt) { await window.fh.saveSubsFor(d.file, vtt); toast(langs[k][1] + ' subtitles saved'); } else toast('No ' + langs[k][1] + ' subtitles found. You can choose a file instead.');
  } else if (i === 1) {
    const vtt = await window.fh.pickSubs();
    if (vtt) { await window.fh.saveSubsFor(d.file, vtt); toast('Subtitles added'); } else toast('That file could not be read');
  } else if (i === 2) { await window.fh.removeSubsFor(d.file); toast('Subtitles removed'); }
}

// ------------------------------------------------------------------ Library view options
const LIB_SORTS = [['added', 'Recently added'], ['title', 'Title A to Z'], ['titleDesc', 'Title Z to A'], ['rating', 'Rating'], ['year', 'Newest year']];
function libView() {
  const v = S.settings.library || (S.settings.library = {});
  return Object.assign({ layout: 'grid', sort: 'added', titles: true, badges: true, progress: true, rating: true, cols: 0, size: 0 }, v);
}
function libSet(k, val) { (S.settings.library || (S.settings.library = {}))[k] = val; save(); go('library', { tab: 'library' }, { replace: true }); }
function sortLib(items, how) {
  const a = items.slice();
  if (how === 'title') a.sort((x, y) => String(x.title).localeCompare(String(y.title)));
  else if (how === 'titleDesc') a.sort((x, y) => String(y.title).localeCompare(String(x.title)));
  else if (how === 'rating') a.sort((x, y) => (+y.rating || 0) - (+x.rating || 0));
  else if (how === 'year') a.sort((x, y) => (+y.year || 0) - (+x.year || 0));
  return a;
}
async function libViewMenu() {
  const v = libView();
  const on = (b) => (b ? 'On' : 'Off');
  const i = await choose('Library view', [
    'Layout: ' + (v.layout === 'list' ? 'List' : 'Grid'),
    'Columns: ' + (v.cols ? v.cols : 'Same as the poster grid'),
    'Poster size: ' + ['Same as the poster setting', 'Small', 'Medium', 'Large'][v.size || 0],
    'Sort: ' + (LIB_SORTS.find((s) => s[0] === v.sort) || LIB_SORTS[0])[1],
    'Titles under posters: ' + on(v.titles),
    'Type badge: ' + on(v.badges),
    'Progress: ' + on(v.progress),
    'Rating badge: ' + on(v.rating)
  ]);
  if (i < 0) return;
  if (i === 0) { const k = await choose('Layout', ['Grid', 'List']); if (k >= 0) libSet('layout', ['grid', 'list'][k]); }
  else if (i === 1) { const k = await choose('Columns', ['Same as the poster grid', '3', '4', '5', '6', '8']); if (k >= 0) libSet('cols', [0, 3, 4, 5, 6, 8][k]); }
  else if (i === 2) { const k = await choose('Poster size', ['Same as the poster setting', 'Small', 'Medium', 'Large']); if (k >= 0) libSet('size', k); }
  else if (i === 3) { const k = await choose('Sort', LIB_SORTS.map((s) => s[1])); if (k >= 0) libSet('sort', LIB_SORTS[k][0]); }
  else if (i === 4) libSet('titles', !v.titles);
  else if (i === 5) libSet('badges', !v.badges);
  else if (i === 6) libSet('progress', !v.progress);
  else if (i === 7) libSet('rating', !v.rating);
}
function libGridHtml(items, metaOf, lv) {
  const cols = lv.cols || S.settings.general.gridCols || 0;
  const style = (lv.size ? '--cw:' + [0, 120, 160, 200][lv.size] + 'px;' : '') + (lv.cols ? '--cols:' + lv.cols : '');
  return '<div class="grid' + (cols > 0 ? ' cols' : '') + (lv.titles ? '' : ' notitle') + (lv.rating ? '' : ' norate2') + '" style="' + style + '">' + items.map((i) => card(i, { meta: metaOf(i) })).join('') + '</div>';
}
function libListHtml(items, metaOf, lv) {
  return '<div class="panel">' + items.map((i) => '<div class="line click" data-open="' + esc(i.type + ':' + i.id) + '"><div class="lpic" style="background-image:url(\'' + esc(i.poster) + '\')"></div><div class="grow"><div class="lt">' + esc(i.title) + '</div><div class="ls">' + esc([metaOf(i), lv.rating && i.rating ? '★ ' + i.rating : ''].filter(Boolean).join(' · ')) + '</div></div></div>').join('') + '</div>';
}

// ------------------------------------------------------------------ Library
let libTab = 'library', libChip = 'All', privView = false;
PAGES.library = async (args) => {
  if (args && args.tab) libTab = args.tab;
  const wrap = document.createElement('div');
  const inPriv = privView && privOpen();
  if (privView && !inPriv) privView = false;
  wrap.innerHTML = '<div style="display:flex;align-items:center;margin-bottom:6px"><h1 style="margin:0;flex:1">' + (inPriv ? '🔒 Private library' : 'Library') + '</h1>' +
    (inPriv ? '<button class="btn small" data-lock>Lock and leave</button>' : (S.pin ? '<button class="btn small" data-private>🔒 Private</button>' : '')) + '</div>' +
    '<div class="tabs">' + (inPriv ? ['library:Titles', 'downloaded:Downloaded'] : ['library:Library', 'saved:Saved pages', 'history:History', 'upcoming:Upcoming']).map((t) => { const [k, l] = t.split(':'); return '<button class="tab ' + (libTab === k ? 'on' : '') + '" data-tab="' + k + '">' + l + '</button>'; }).join('') + '</div><div id="libBody"></div>';
  $$('[data-tab]', wrap).forEach((b) => { b.onclick = () => { if (libTab === b.dataset.tab) return; libTab = b.dataset.tab; go('library', { tab: libTab }, { replace: true }); }; });
  const pb = $('[data-private]', wrap);
  if (pb) pb.onclick = async () => {
    if (!privOpen()) {
      const pin = await pinPad('Private library', 'Enter your PIN');
      if (!pin) return;
      if ((await sha(pin)) !== S.pin) return toast('Wrong PIN');
      privUnlockedUntil = Date.now() + 3 * 60 * 1000;
    }
    privView = true; libTab = 'library'; go('library', { tab: 'library' }, { replace: true });
  };
  const lk = $('[data-lock]', wrap);
  if (lk) lk.onclick = () => { privView = false; privUnlockedUntil = 0; libTab = 'library'; go('library', { tab: 'library' }, { replace: true }); };
  const body = $('#libBody', wrap);
  const mine = (arr) => arr.filter((x) => isPriv(x) === inPriv);

  if (libTab === 'history') {
    const hist = mine(S.hist);
    if (!hist.length) body.innerHTML = '<div class="empty">Nothing watched yet.</div>';
    else {
      remember(hist);
      body.innerHTML = '<div style="text-align:right;margin-bottom:10px"><button class="btn small danger" data-clear>Clear history</button></div>' + gridHtml(hist, (i) => ({
        meta: (i.type === 'movie' ? 'Movie' : 'Last: ' + (i.type === 'anime' ? 'Episode ' + i.episode : 'S' + i.season + ' E' + i.episode)) + ' · ' + new Date(i.t).toLocaleDateString(),
        progress: (() => { const p = getProg(i, i.season, i.episode); return p && p.dur && !p.watched ? p.pos / p.dur : 0; })()
      }));
      $('[data-clear]', body).onclick = async () => { if (await ask('Clear history?', 'Your progress stays; only the list is cleared.', 'Clear')) { S.hist = S.hist.filter((h) => isPriv(h) !== inPriv); save(); go('library', { tab: 'history' }, { replace: true }); } };
    }
  } else if (libTab === 'saved') {
    const items = Object.values(S.saved || {}).filter((x) => !isPriv(x)).sort((a, b) => b.t - a.t);
    remember(items);
    body.innerHTML = items.length
      ? '<div class="small" style="margin:0 0 10px">These pages open without internet. Open one and tap “Saved for offline” to remove it.</div>' + gridHtml(items, (i) => ({ meta: i.type === 'movie' ? 'Movie' : i.type === 'anime' ? 'Anime' : 'TV' }))
      : '<div class="empty">No saved pages. Open a title and tap “⇩ Save page”.</div>';
  } else if (libTab === 'upcoming') {
    const items = Object.values(S.list).filter((x) => !isPriv(x) && x.type !== 'movie' && !x.pinSource).slice(0, 40);
    body.innerHTML = '<div class="empty">Checking release dates…</div>';
    (async () => {
      const out = [];
      await Promise.all(items.map(async (x) => {
        try {
          const d = x.type === 'anime' ? await animeById(x.id) : await tvDetail(x.id);
          if (d.next && d.next.at) out.push({ it: Object.assign(x, { poster: d.poster || x.poster }), next: d.next });
        } catch (e) { /* skip */ }
      }));
      out.sort((a, b) => a.next.at - b.next.at);
      body.innerHTML = out.length ? '<div class="panel">' + out.map((o, i) => '<div class="line click" data-i="' + i + '"><div class="grow"><div class="lt">' + esc(o.it.title) + '</div><div class="ls">' + (o.it.type === 'anime' ? 'Episode ' + o.next.episode : 'S' + o.next.season + ' E' + o.next.episode) + '</div></div><div class="small">' + new Date(o.next.at).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' }) + '</div></div>').join('') + '</div>' : '<div class="empty">Nothing coming up for the titles in your list.</div>';
      $$('[data-i]', body).forEach((l) => { l.onclick = () => openItem(out[+l.dataset.i].it.type, out[+l.dataset.i].it.id, 'library'); });
    })();
  } else if (libTab === 'downloaded') {
    body.innerHTML = downloadsListHtml(inPriv);
    wireDownloads(body);
  } else {
    const chips = ['All', 'Watching', 'Planning', 'Watched', 'Dropped', 'Favourites', 'Anime', 'Movies', 'TV'];
    let items = mine(Object.values(S.list)).sort((a, b) => b.t - a.t);
    const watching = mine(S.hist).map(keyOf);
    if (libChip === 'Watching') items = mine(S.hist).slice();
    else if (libChip === 'Favourites') items = items.filter((x) => x.fav);
    else if (['Planning', 'Watched', 'Dropped'].includes(libChip)) items = items.filter((x) => getStatus(x) === ({ Planning: 'planning', Watched: 'watched', Dropped: 'dropped' })[libChip]);
    else if (libChip === 'Anime') items = items.filter((x) => x.type === 'anime');
    else if (libChip === 'Movies') items = items.filter((x) => x.type === 'movie');
    else if (libChip === 'TV') items = items.filter((x) => x.type === 'tv');
    void watching;
    const lv = libView();
    items = sortLib(items, lv.sort);
    remember(items);
    const metaOf = (i) => (lv.badges ? (i.type === 'movie' ? 'Movie' : i.type === 'anime' ? 'Anime' : 'TV') : '') + (lv.progress && i.type !== 'movie' ? (lv.badges ? ' · ' : '') + watchedCount(i) + ' watched' : '');
    body.innerHTML = '<div class="chips">' + chips.map((c) => '<button class="chip ' + (c === libChip ? 'on' : '') + '" data-chip="' + c + '">' + c + '</button>').join('') + '</div>' +
      '<div style="display:flex;align-items:center;margin:-6px 0 12px"><div class="small" style="flex:1">' + items.length + (items.length === 1 ? ' title' : ' titles') + '</div><button class="btn small" data-view>View ▾</button></div>' +
      (items.length ? (lv.layout === 'list' ? libListHtml(items, metaOf, lv) : libGridHtml(items, metaOf, lv)) : '<div class="empty">' + (inPriv ? 'The private library is empty. Use “Move to private” on a title page.' : 'Nothing here yet. Add titles with “+ My list”.') + '</div>');
    $('[data-view]', body).onclick = () => libViewMenu();
    $$('[data-chip]', body).forEach((c) => { c.onclick = () => { if (libChip === c.dataset.chip) return; libChip = c.dataset.chip; go('library', { tab: 'library' }, { replace: true }); }; });
  }
  return wrap;
};

// ------------------------------------------------------------------ Downloads page
function downloadsListHtml(privOnly) {
  const items = Array.from(DL.values()).filter((d) => isPriv(d.type + ':' + d.id) === !!privOnly).sort((a, b) => b.added - a.added);
  if (!items.length) return '<div class="empty">No downloads yet. Use the ⇩ button on a title page.</div>';
  return items.map((d) => {
    const label = d.type === 'movie' ? 'Movie' : d.type === 'anime' ? 'Episode ' + d.episode : 'S' + d.season + ' E' + d.episode;
    const active = ['queued', 'resolving', 'downloading'].includes(d.status);
    const status = d.status === 'done' ? fmtSize(d.size || 0) : d.status === 'failed' ? 'Failed: ' + esc(d.error || '') : d.status === 'cancelled' ? 'Cancelled' : d.status === 'queued' ? 'Waiting…' : d.status === 'resolving' ? esc(d.note || 'Finding a stream…') : d.progress + '%' + (d.sizeNow ? ' · ' + fmtSize(d.sizeNow) + (d.progress >= 3 ? ' of about ' + fmtSize(Math.round(d.sizeNow * 100 / d.progress)) : '') : '');
    return '<div class="dl" data-k="' + esc(d.key) + '"><div class="pic" style="background-image:url(\'' + esc(d.poster) + '\')"></div><div class="grow"><div class="lt" style="font-weight:600">' + esc(d.title) + '</div><div class="small">' + esc(label) + (d.epTitle && d.type === 'tv' ? ' · ' + esc(d.epTitle) : '') + ' · ' + status + (d.source ? ' · from ' + esc(d.source) : '') + '</div>' +
      (active ? '<div class="bar"><i style="width:' + (d.progress || 0) + '%"></i></div>' : '') + '</div>' +
      (d.status === 'done' ? '<button class="btn small primary" data-a="play">▶ Play</button><button class="btn small" data-a="show">Folder</button><button class="btn small" data-a="subs">CC</button><button class="btn small danger" data-a="del">Delete</button>' : '') +
      (active ? '<button class="btn small" data-a="cancel">Cancel</button>' : '') +
      (d.status === 'failed' || d.status === 'cancelled' ? '<button class="btn small" data-a="retry">Retry</button><button class="btn small" data-a="rm">Remove</button>' : '') + '</div>';
  }).join('');
}
function wireDownloads(box) {
  $$('.dl', box).forEach((row) => {
    const d = DL.get(row.dataset.k);
    const it = (SEEN.get(d.type + ':' + d.id)) || { type: d.type, id: d.id, title: d.title, poster: d.poster };
    row.onclick = async (e) => {
      const b = e.target.closest('[data-a]');
      if (!b) return;
      const a = b.dataset.a;
      if (a === 'play') startPlay(it, d.season || 1, d.episode || 1, d.epTitle);
      else if (a === 'show') window.fh.dl.show(d.file);
      else if (a === 'subs') subtitleMenu(it, d.season || 1, d.episode || 1);
      else if (a === 'cancel') window.fh.dl.cancel(d.key);
      else if (a === 'rm') { await window.fh.dl.remove(d.key, false); DL.delete(d.key); refreshDownloadsPage(); }
      else if (a === 'retry') { await startDownload(it, d.season || 1, d.episode || 1, d.epTitle); }
      else if (a === 'del') { if (await ask('Delete this download?', 'The video file and its subtitles are removed from this computer.', 'Delete')) { await window.fh.dl.remove(d.key, true); DL.delete(d.key); updateDlBadge(); refreshDownloadsPage(); } }
    };
  });
}
function refreshDownloadsPage() {
  const cur = stack[stack.length - 1];
  if (!cur) return;
  if (cur.name === 'downloads' || (cur.name === 'library' && libTab === 'downloaded')) {
    const box = $('#dlList') || $('#libBody');
    if (box) { box.innerHTML = downloadsListHtml(cur.name === 'library' && privView); wireDownloads(box); }
  } else if (cur.name === 'details') {
    $$('.ep[data-dkey]').forEach((row) => {
      const k = row.dataset.dkey.split(':');
      const it = SEEN.get(k[0] + ':' + k[1]);
      if (it) paintEp(row, it, +k[2], +k[3]);
    });
  }
}
PAGES.downloads = async () => {
  const wrap = document.createElement('div');
  const info = await window.fh.info();
  wrap.innerHTML = '<h1>Downloads</h1><div class="small" style="margin-bottom:16px">Saved in: ' + esc(S.settings.dl.dir || info.videos) + (info.ffmpeg ? '' : ' · ⚠ the video tool is missing, downloads will not work') + '</div><div id="dlList">' + downloadsListHtml(false) + '</div>';
  wireDownloads(wrap);
  return wrap;
};
