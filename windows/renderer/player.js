'use strict';
/* The video player: finds a stream (like the Android app), plays it with hls.js, remembers where you stopped. */

let P = null;                 // the open player, or null
let playToken = 0;

async function fullItem(it) {
  if (it.type === 'anime') { if (it.idMal) return it; try { return Object.assign({}, it, await animeById(it.id)); } catch (e) { return it; } }
  if (it.imdbId !== undefined) return it;
  try { return Object.assign({}, it, it.type === 'movie' ? await movieDetail(it.id) : await tvDetail(it.id)); } catch (e) { return it; }
}

async function nextEpisode(it, s, e) {
  if (it.type === 'movie') return null;
  if (it.type === 'anime') {
    try {
      const r = await window.fh.anime.series(S.settings.stream.animeSite, animeRef(it));
      if (r && r.ok) { const nx = r.series.episodes.map((x) => x.number).filter((n) => n > e).sort((a, b) => a - b)[0]; return nx != null ? { s: 1, e: nx, title: 'Episode ' + nx } : null; }
    } catch (err) { /* count instead */ }
    const d = it.episodes ? it : await fullItem(it);
    const n = animeEpCount(d);
    return e < n ? { s: 1, e: e + 1, title: 'Episode ' + (e + 1) } : null;
  }
  try {
    const eps = await seasonDetail(it.id, s);
    const i = eps.findIndex((x) => x.number === e);
    if (i >= 0 && eps[i + 1]) return { s, e: eps[i + 1].number, title: eps[i + 1].title };
    const d = await tvDetail(it.id);
    const ns = (d.seasons || []).map((x) => x.season_number).filter((x) => x > s).sort((a, b) => a - b)[0];
    if (ns != null) { const ne = await seasonDetail(it.id, ns); if (ne[0]) return { s: ns, e: ne[0].number, title: ne[0].title }; }
  } catch (err) { /* none */ }
  return null;
}
async function prevEpisode(it, s, e) {
  if (it.type === 'movie') return null;
  if (e > 1) return { s, e: e - 1, title: it.type === 'anime' ? 'Episode ' + (e - 1) : '' };
  return null;
}

function titleLine(it, s, e, epTitle) {
  if (it.type === 'movie') return it.title;
  return it.title + ' · ' + (it.type === 'anime' ? 'Episode ' + e : 'S' + s + ' E' + e) + (epTitle && it.type === 'tv' ? ' · ' + epTitle : '');
}

async function startPlay(it, s, e, epTitle, opts) {
  opts = opts || {};
  if (P) closePlayer(true);
  s = s || 1; e = e || 1;
  const token = ++playToken;
  const el = $('#player');
  el.hidden = false;
  el.className = '';
  el.innerHTML = '<video id="pv" playsinline></video><div class="pload" id="pload"><div class="spin"></div><div id="pstat" style="font-size:17px">Getting ready…</div><div class="small" id="psub"></div><div id="pfail" class="acts" style="justify-content:center"></div><button class="btn" id="pcancel">Cancel</button></div>';
  P = { it, s, e, epTitle: epTitle || '', token, video: $('#pv'), hls: null, exclude: opts.exclude || [], ready: false, lastSave: 0, lastT: 0, ctlTimer: null, menu: null, subs: [], skipShown: false };
  $('#pcancel').onclick = () => closePlayer();
  document.addEventListener('keydown', onPlayerKey, true);
  recordHistory(it, s, e);

  const file = dlFile(it, s, e);
  if (file) {
    const exists = await window.fh.dl.exists(file);
    if (token !== playToken) return;
    if (exists && S.settings.play.external === 'external') { window.fh.openPath(file); toast('Opened in your video app'); closePlayer(); return; }
    if (exists) { $('#pstat').textContent = 'Playing the downloaded file'; return begin({ kind: 'file', url: 'file:///' + file.replace(/\\/g, '/').replace(/^\/+/, '').split('/').map(encodeURIComponent).join('/').replace(/^([A-Za-z])%3A/, '$1:'), file }); }
  }
  const full = await fullItem(it);
  if (token !== playToken) return;
  P.full = full;
  let animeWhy = [];
  if (it.type === 'anime') {
    $('#pstat').textContent = 'Finding the episode…';
    $('#psub').textContent = (opts.only ? 'Trying ' + opts.only : 'Searching the anime sites') + (animeDub() ? ' · dubbed' : ' · subtitled');
    let r = null;
    try { r = await window.fh.anime.stream(animeRef(full), e, animeDub(), { pref: S.settings.stream.animeSite, exclude: P.exclude, only: opts.only, quality: P.quality || S.settings.stream.quality || 'best', label: opts.label }); } catch (err) { r = null; }
    if (token !== playToken) return;
    if (r && r.ok) {
      return begin({ kind: 'stream', anime: true, url: r.url, headers: r.headers || {}, subs: r.subs || [], site: r.site, note: r.note || '', skipped: r.skipped || [], failed: P.exclude.slice(), server: r.site + (r.serverLabel ? ' · ' + r.serverLabel : '') + (r.dub ? ' (Dub)' : ' (Sub)') });
    }
    animeWhy = (r && r.skipped) || [];
    if (opts.only) {                                     // the user chose one site by hand: do not wander off to others
      $('.spin', el).style.display = 'none';
      $('#pstat').textContent = opts.only + ' has no stream for this episode';
      $('#psub').textContent = (r && r.error) || '';
      $('#pfail').innerHTML = '<button class="btn primary" id="pretry">Back to automatic</button>';
      $('#pretry').onclick = () => startPlay(it, s, e, epTitle);
      return;
    }
  }
  const sources = it.type === 'anime' ? byHealth(sourcesFor(full, s, e)) : webOrder(sourcesFor(full, s, e), full);
  const sec = S.settings.stream.timeoutSec * 1000;
  const failedServers = [];
  for (let i = 0; i < sources.length; i++) {
    if (token !== playToken) return;
    $('#pstat').textContent = 'Finding a stream…';
    $('#psub').textContent = 'Trying ' + sources[i].label + ' (' + (i + 1) + ' of ' + sources.length + ')' + (failedServers.length ? ' · failed: ' + failedServers.join(', ') : '');
    let found = null;
    try { found = await window.fh.resolve(sources[i].url, sec); } catch (err) { found = null; }
    if (token !== playToken) return;
    if (!found || !found.url) { markServer(sources[i].url, true); if (!failedServers.includes(sources[i].label)) failedServers.push(sources[i].label); }
    if (found && found.url) {
      markServer(sources[i].url, false);
      S.settings.stream.last = sources[i].label; save();
      return begin({ kind: 'stream', url: found.url, headers: found.headers, subs: found.subs || [], server: sources[i].label, label: sources[i].label, skipped: animeWhy, failed: failedServers });
    }
  }
  // nothing worked
  $('.spin', el).style.display = 'none';
  $('#pstat').textContent = 'No working stream was found';
  $('#psub').textContent = (animeWhy.length ? 'Skipped: ' + animeWhy.join('; ') + '. ' : '') + 'The servers may be busy. Try again, or open a server’s own web player.';
  const f = $('#pfail');
  f.innerHTML = '<button class="btn primary" id="pretry">Try again</button><button class="btn" id="pweb">Web player…</button>';
  $('#pretry').onclick = () => startPlay(it, s, e, epTitle);
  $('#pweb').onclick = async () => { const i = await choose('Open a web player', sources.slice(0, 8).map((x) => x.label), 'The server’s own page opens in a separate window.'); if (i >= 0) window.fh.openEmbed(sources[i].url, it.title); };
}

// ------------------------------------------------------------------ playback
async function begin(src) {
  const token = P.token;
  const el = $('#player');
  const it = P.it;
  P.src = src;
  const hasPrev = it.type !== 'movie' && P.e > 1;
  el.innerHTML = '<video id="pv" playsinline></video>' +
    '<div class="ctl" id="ctl"><div class="tb"><button id="pBack" title="Back (Esc)">‹</button><div class="ttl"><div>' + esc(titleLine(it, P.s, P.e, P.epTitle)) + '</div><div class="srcline" id="pSrc">' + esc(sourceLine(src)) + '</div></div><button id="pServer" title="Other servers" ' + (src.kind === 'stream' ? '' : 'hidden') + '>⇄</button></div>' +
    '<div class="mid"><button id="pPrev" ' + (hasPrev ? '' : 'hidden') + ' title="Previous episode">⏮</button><button id="pBk" title="Back 10 s">⟲</button><button class="big" id="pPlay">⏸</button><button id="pFw" title="Forward 10 s">⟳</button><button id="pNext" ' + (it.type === 'movie' ? 'hidden' : '') + ' title="Next episode (N)">⏭</button></div>' +
    '<div class="bb"><button class="skip" id="pSkip" hidden></button><div class="seek" id="seek"><div class="trk"></div><div class="buf" id="sBuf"></div><div class="cur" id="sCur"></div><div class="tip" id="sTip"></div></div>' +
    '<div class="bbrow"><button id="pPlay2">⏸</button><button id="pMute" title="Mute (M)">🔊</button><input type="range" id="pVol" min="0" max="1" step="0.05" value="1"><span class="time" id="pTime">0:00 / 0:00</span><span class="grow" style="flex:1"></span><button id="pCC" title="Subtitles (C)">CC</button><button id="pSet" title="Speed and quality">⚙</button><button id="pPip" title="Picture in picture">⧉</button><button id="pFs" title="Full screen (F)">⛶</button></div></div></div>' +
    '<div class="pload" id="pload"><div class="spin"></div><div id="pstat" style="font-size:17px">Starting…</div><button class="btn" id="pcancel">Cancel</button></div>';
  const v = $('#pv');
  P.video = v;
  $('#pcancel').onclick = () => closePlayer();
  v.volume = P.vol != null ? P.vol : 1;
  wirePlayer();

  if (src.kind === 'stream') await window.fh.setMediaHeaders(src.headers || {});
  const isHls = /\.m3u8/i.test(src.url);
  const startPos = (() => { const p = getProg(it, P.s, P.e); return S.settings.play.resume && p && p.pos > 10 && p.dur && p.pos < p.dur - 30 ? p.pos : 0; })();
  P.startPos = startPos;
  v.playbackRate = S.settings.play.speed || 1;
  const fail = (msg) => {
    if (token !== playToken) return;
    if (src.anime && src.site && !P.exclude.includes(src.site) && P.exclude.length < 6) {
      toast(src.site + ' did not play, trying the next site');
      return startPlay(it, P.s, P.e, P.epTitle, { exclude: P.exclude.concat(src.site) });
    }
    $('#pload').innerHTML = '<div id="pstat" style="font-size:17px">' + esc(msg) + '</div><div class="acts" style="justify-content:center"><button class="btn primary" id="pretry">Try again</button><button class="btn" id="pclose">Close</button></div>';
    $('#pretry').onclick = () => startPlay(it, P.s, P.e, P.epTitle);
    $('#pclose').onclick = () => closePlayer();
  };
  v.addEventListener('error', () => { if (!P.ready) fail(src.kind === 'file' ? 'This file could not be played.' : 'The stream could not be played.'); });
  v.addEventListener('loadedmetadata', () => { P.ready = true; $('#pload') && $('#pload').remove(); if (startPos) v.currentTime = startPos; else if (S.settings.play.autoSkipIntro && it.type !== 'movie' && S.settings.play.skipIntro > 0 && v.duration > 600) v.currentTime = S.settings.play.skipIntro; if (S.settings.play.autoplay !== false) v.play().catch(() => {}); showCtl(); });
  v.style.objectFit = ({ fit: 'contain', stretch: 'fill', crop: 'cover' })[S.settings.play.resize] || 'contain';
  if (S.settings.play.keepAwake !== false) window.fh.keepAwake(true);

  if (isHls && window.Hls && window.Hls.isSupported()) {
    const hls = new window.Hls({ enableWorker: false, maxBufferLength: 40, startLevel: -1 });
    P.hls = hls;
    hls.on(window.Hls.Events.ERROR, (ev, data) => {
      if (token !== playToken) return;
      if (data.fatal) {
        if (data.type === window.Hls.ErrorTypes.NETWORK_ERROR && P.netRetry < 2) { P.netRetry++; hls.startLoad(); }
        else if (data.type === window.Hls.ErrorTypes.MEDIA_ERROR && P.mediaRetry < 2) { P.mediaRetry++; hls.recoverMediaError(); }
        else fail('The stream stopped working.');
      }
    });
    P.netRetry = 0; P.mediaRetry = 0;
    hls.loadSource(src.url);
    hls.attachMedia(v);
  } else {
    v.src = src.url;
  }
  loadSubtitles();
}

async function loadSubtitles() {
  const P0 = P, it = P.it;
  if (!P0) return;
  let vtt = null;
  try {
    if (P0.src.kind === 'file') vtt = await window.fh.readSubsFor(P0.src.file);
    else {
      const full = P0.full || it;
      vtt = await window.fh.findSubs({ type: it.type, tmdbId: it.id, imdbId: full.imdbId || '', title: it.title, season: P0.s, episode: P0.e, lang: S.settings.sub.lang, pageTracks: P0.src.subs || [], headers: P0.src.headers || {} });
    }
  } catch (e) { vtt = null; }
  if (!P || P !== P0 || !vtt) return;
  const tr = document.createElement('track');
  tr.kind = 'subtitles'; tr.label = 'Subtitles'; tr.srclang = S.settings.sub.lang;
  tr.src = URL.createObjectURL(new Blob([vtt], { type: 'text/vtt' }));
  P0.video.appendChild(tr);
  P0.track = tr;
  tr.track.mode = S.settings.sub.auto ? 'showing' : 'disabled';
  tr.addEventListener('load', () => { tr.track.mode = S.settings.sub.auto ? 'showing' : 'disabled'; placeCues(tr); });
  P0.hasSubs = true;
  paintCC();
}
function placeCues(tr) {
  try {
    const bottom = S.settings.sub.bottom == null ? 8 : S.settings.sub.bottom;
    const cues = tr.track.cues;
    if (!cues) return;
    for (const c of cues) { c.snapToLines = false; c.line = 100 - bottom - 4; }
  } catch (e) { /* ignore */ }
}
function paintCC() { const b = $('#pCC'); if (b && P) b.style.opacity = P.hasSubs ? '1' : '.4'; if (b && P && P.track) b.style.color = P.track.track.mode === 'showing' ? 'var(--accent)' : ''; }

function wirePlayer() {
  const v = P.video;
  const el = $('#player');
  const q = (id) => $(id, el);
  q('#pBack').onclick = () => closePlayer();
  const toggle = () => { if (v.paused) v.play().catch(() => {}); else v.pause(); };
  q('#pPlay').onclick = toggle; q('#pPlay2').onclick = toggle;
  let holdT = null, held = false, prevRate = 1;
  v.addEventListener('mousedown', () => { held = false; clearTimeout(holdT); holdT = setTimeout(() => { held = true; prevRate = v.playbackRate; v.playbackRate = S.settings.play.hold || 2; toast((S.settings.play.hold || 2) + '×'); }, 450); });
  const endHold = () => { clearTimeout(holdT); if (held) v.playbackRate = prevRate; };
  v.addEventListener('mouseup', endHold); v.addEventListener('mouseleave', endHold);
  v.addEventListener('click', () => { if (held) { held = false; return; } toggle(); });
  v.addEventListener('dblclick', () => toggleFs());
  q('#pBk').onclick = () => seekBy(-(S.settings.play.seek || 10)); q('#pFw').onclick = () => seekBy(S.settings.play.seek || 10);
  q('#pNext').onclick = () => playNext(); q('#pPrev').onclick = () => playPrev();
  q('#pFs').onclick = () => toggleFs();
  q('#pMute').onclick = () => { v.muted = !v.muted; q('#pMute').textContent = v.muted ? '🔇' : '🔊'; };
  q('#pVol').oninput = (e) => { v.volume = +e.target.value; P.vol = v.volume; v.muted = false; q('#pMute').textContent = v.volume === 0 ? '🔇' : '🔊'; };
  q('#pPip').onclick = () => { if (document.pictureInPictureElement) document.exitPictureInPicture(); else v.requestPictureInPicture().catch(() => toast('Picture in picture is not available')); };
  q('#pCC').onclick = () => toggleCC();
  q('#pSet').onclick = () => settingsMenu();
  q('#pServer').onclick = () => serverMenu();
  q('#pSkip').onclick = () => { seekBy(skipSeconds2()); };
  v.addEventListener('play', () => { q('#pPlay').textContent = '⏸'; q('#pPlay2').textContent = '⏸'; });
  v.addEventListener('pause', () => { q('#pPlay').textContent = '▶'; q('#pPlay2').textContent = '▶'; showCtl(true); saveProgress(true); });
  v.addEventListener('waiting', () => { if (P && P.ready) { /* buffering */ } });
  v.addEventListener('timeupdate', onTime);
  v.addEventListener('ended', onEnded);
  // seek bar
  const seek = q('#seek');
  const frac = (e) => { const r = seek.getBoundingClientRect(); return Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)); };
  seek.onclick = (e) => { if (v.duration) v.currentTime = frac(e) * v.duration; };
  seek.onmousemove = (e) => { const tip = q('#sTip'); const f = frac(e); tip.style.left = (f * 100) + '%'; tip.textContent = fmtTime(f * (v.duration || 0)); };
  el.onmousemove = () => showCtl();
  el.onmouseleave = () => hideCtlSoon();
}

function skipSeconds2() {
  const v = P.video, d = v.duration || 0, p = v.currentTime || 0;
  return d > 0 && d - p < 300 && p > 300 ? S.settings.play.skipOutro : S.settings.play.skipIntro;
}
function seekBy(sec) {
  const v = P.video;
  if (!v.duration) return;
  v.currentTime = Math.max(0, Math.min(v.duration - 0.5, v.currentTime + sec));
  showCtl();
}
function onTime() {
  const v = P.video;
  if (!v.duration || !isFinite(v.duration)) return;
  const now = performance.now();
  if (P.lastT && !v.paused) { const dt = now - P.lastT; if (dt > 0 && dt < 2000) addWatchTime(dt * (v.playbackRate || 1) > 5000 ? dt : dt); }
  P.lastT = now;
  const cur = $('#sCur'), buf = $('#sBuf'), tm = $('#pTime');
  if (!cur) return;
  cur.style.width = (v.currentTime / v.duration * 100) + '%';
  if (v.buffered.length) buf.style.width = (v.buffered.end(v.buffered.length - 1) / v.duration * 100) + '%';
  tm.textContent = fmtTime(v.currentTime) + ' / ' + fmtTime(v.duration);
  // one skip button, shown with the other buttons
  const sk = $('#pSkip');
  if (sk) {
    const pos = v.currentTime, dur = v.duration;
    const what = pos < 300 ? 'Skip intro' : (dur - pos < 300 ? 'Skip outro' : 'Skip');
    sk.textContent = what + ' · ' + skipSeconds2() + ' s';
    sk.hidden = !S.settings.play.showSkip;
  }
  if (now - P.lastSave > 5000) saveProgress();
  // autoplay card near the end
  if (S.settings.play.autoNext && P.it.type !== 'movie' && dur_left(v) < 12 && !P.nextShown && !v.paused) showNextCard();
}
const dur_left = (v) => v.duration - v.currentTime;
function saveProgress(force) {
  if (!P || !P.video || !P.video.duration || !isFinite(P.video.duration)) return;
  P.lastSave = performance.now();
  setProg(P.it, P.s, P.e, P.video.currentTime, P.video.duration);
  void force;
}

async function showNextCard() {
  P.nextShown = true;
  const nx = await nextEpisode(P.it, P.s, P.e);
  if (!P || !nx) return;
  P.next = nx;
  const c = h('<div class="nextcard"><div><div class="small">Up next</div><div style="font-weight:700">' + esc(titleLine(P.it, nx.s, nx.e, nx.title)) + '</div></div><button class="btn primary small" id="nxGo">Play now</button><button class="btn small" id="nxNo">✕</button></div>');
  $('#player').appendChild(c);
  $('#nxGo', c).onclick = () => playNext();
  $('#nxNo', c).onclick = () => { c.remove(); P.nextOff = true; };
}
async function onEnded() {
  if (!P) return;
  setWatched(P.it, P.s, P.e, true);
  if (S.settings.play.autoNext && !P.nextOff) { const nx = P.next || await nextEpisode(P.it, P.s, P.e); if (nx && P) return startPlay(P.it, nx.s, nx.e, nx.title); }
  closePlayer();
}
async function playNext() {
  const nx = P.next || await nextEpisode(P.it, P.s, P.e);
  if (!nx) return toast('That was the last episode');
  saveProgress(); startPlay(P.it, nx.s, nx.e, nx.title);
}
async function playPrev() {
  const pv = await prevEpisode(P.it, P.s, P.e);
  if (!pv) return;
  saveProgress(); startPlay(P.it, pv.s, pv.e, pv.title);
}

function toggleFs() { if (document.fullscreenElement) document.exitFullscreen(); else document.documentElement.requestFullscreen().catch(() => {}); }
function toggleCC() {
  if (!P.track) return toast('No subtitles for this video');
  P.track.track.mode = P.track.track.mode === 'showing' ? 'disabled' : 'showing';
  paintCC();
}

// ---- controls hide like every other button, after a few seconds
function showCtl() {
  const c = $('#ctl'); if (!c || !P) return;
  c.classList.remove('off');
  $('#player').classList.remove('hideCursor');
  clearTimeout(P.ctlTimer);
  hideCtlSoon();
}
function hideCtlSoon() {
  if (!P) return;
  clearTimeout(P.ctlTimer);
  P.ctlTimer = setTimeout(() => {
    if (!P || !P.video || P.video.paused || P.menu) return;
    const c = $('#ctl'); if (c) c.classList.add('off');
    $('#player').classList.add('hideCursor');
  }, (S.settings.play.hideAfter || 4) * 1000);
}

// ---- menus
function closeMenu() { if (P && P.menu) { P.menu.remove(); P.menu = null; } }
/** The player menu as pages inside one card: a list of sections, each opening its own page with a back arrow. */
function openMenu(pages, start) {
  closeMenu();
  const m = h('<div class="pmenu"></div>');
  $('#player').appendChild(m);
  P.menu = m;
  const show = (id) => {
    const pg = pages[id];
    const items = pg.items;
    m.innerHTML = '<div class="phd">' + (id === 'root' ? '' : '<button data-back title="Back">‹</button>') + '<span>' + esc(pg.title) + '</span></div>'
      + items.map((x, i) => '<button data-i="' + i + '" class="' + (x.on ? 'on' : '') + '"><span>' + esc(x.label) + '</span>' + (x.page ? '<span class="v">' + esc(x.value || '') + ' ›</span>' : (x.on ? '<span class="v">✓</span>' : '')) + '</button>').join('');
    const back = $('[data-back]', m);
    if (back) back.onclick = (e) => { e.stopPropagation(); show('root'); };
    $$('[data-i]', m).forEach((b) => {
      b.onclick = (e) => {
        e.stopPropagation();
        const x = items[+b.dataset.i];
        if (x.page) show(x.page); else { closeMenu(); x.run(); }
      };
    });
  };
  show(start || 'root');
  setTimeout(() => { const off = (e) => { if (!m.contains(e.target)) { closeMenu(); document.removeEventListener('mousedown', off, true); } }; document.addEventListener('mousedown', off, true); }, 0);
}
function settingsMenu() {
  const v = P.video;
  const pages = {};
  const root = [];
  const section = (id, title, value, items) => { pages[id] = { title, items }; root.push({ label: title, page: id, value }); };

  section('speed', 'Speed', v.playbackRate + '×', [0.5, 0.75, 1, 1.25, 1.5, 2, 3].map((x) => ({ label: x + '×', on: v.playbackRate === x, run: () => { v.playbackRate = x; } })));

  if (P.hls && P.hls.levels && P.hls.levels.length > 1) {
    const lv = P.hls.currentLevel;
    const items = [{ label: 'Auto', on: lv === -1, run: () => { P.hls.currentLevel = -1; } }];
    P.hls.levels.map((l, i) => ({ h: l.height || 0, i })).sort((a, b) => b.h - a.h).forEach((l) => items.push({ label: l.h ? l.h + 'p' : 'Level ' + l.i, on: lv === l.i, run: () => { P.hls.currentLevel = l.i; } }));
    const cur = lv === -1 ? 'Auto' : ((P.hls.levels[lv] && P.hls.levels[lv].height) ? P.hls.levels[lv].height + 'p' : 'Level ' + lv);
    section('quality', 'Video quality', cur, items);
  }
  if (P.hls && P.hls.audioTracks && P.hls.audioTracks.length > 1) {
    const items = P.hls.audioTracks.map((t, i) => ({ label: t.name || t.lang || ('Track ' + (i + 1)), on: P.hls.audioTrack === i, run: () => { P.hls.audioTrack = i; } }));
    const at = P.hls.audioTracks[P.hls.audioTrack];
    section('audio', 'Audio track', at ? (at.name || at.lang || '') : '', items);
  }
  const sizeName = ({ fit: 'Fit', stretch: 'Stretch', crop: 'Crop' })[S.settings.play.resize] || 'Fit';
  section('size', 'Picture size', sizeName, [['fit', 'Fit'], ['stretch', 'Stretch'], ['crop', 'Crop']].map((x) => ({ label: x[1], on: S.settings.play.resize === x[0], run: () => { S.settings.play.resize = x[0]; v.style.objectFit = ({ fit: 'contain', stretch: 'fill', crop: 'cover' })[x[0]]; save(); } })));

  section('subs', 'Subtitles', '', [
    { label: 'Choose a subtitle file…', run: async () => { const vtt = await window.fh.pickSubs(); if (vtt) addSubtitleText(vtt); else toast('That file could not be read'); } },
    { label: 'Search subtitles in another language…', run: () => searchSubsMenu() },
    { label: 'Turn subtitles off', run: () => { if (P.track) { P.track.track.mode = 'disabled'; paintCC(); } } }
  ]);

  const more = [
    { label: P.loop ? 'Loop: on (click to turn off)' : 'Loop this video', run: () => { P.loop = !P.loop; v.loop = P.loop; toast(P.loop ? 'Loop on' : 'Loop off'); } },
    { label: 'Sleep timer…', run: () => sleepMenu() }
  ];
  if (P.src && P.src.kind === 'stream') {
    more.push({ label: 'Choose a server…', run: () => serverMenu() });
    if (P.it.type === 'anime') more.push({ label: 'Anime quality…', run: () => animeQualityMenu() });
    if (P.src.label && P.it.type !== 'anime') more.push({ label: 'Wrong video? Try another server', run: () => wrongVideo() });
  }
  if (P.src && P.src.kind === 'file') {
    more.push({ label: 'Play in another app', run: () => { window.fh.openPath(P.src.file); toast('Opened in your default video app'); } });
    more.push({ label: 'File info', run: () => fileInfo() });
  }
  section('more', 'More', '', more);
  pages.root = { title: 'Player settings', items: root };
  openMenu(pages, 'root');
}
async function sleepMenu() {
  const opts = ['5 min', '10 min', '15 min', '30 min', '1 hour', 'Cancel timer'];
  const ms = [5, 10, 15, 30, 60, 0];
  const i = await choose('Sleep timer', opts);
  if (i < 0) return;
  clearTimeout(P.sleep);
  if (ms[i]) { const pp = P; P.sleep = setTimeout(() => { if (P === pp && P.video) P.video.pause(); }, ms[i] * 60000); toast('Pausing in ' + opts[i]); } else toast('Timer cancelled');
}
async function searchSubsMenu() {
  const langs = [['en', 'English'], ['es', 'Spanish'], ['fr', 'French'], ['de', 'German'], ['pt', 'Portuguese'], ['it', 'Italian'], ['ar', 'Arabic'], ['ru', 'Russian'], ['tr', 'Turkish'], ['id', 'Indonesian'], ['hi', 'Hindi'], ['ja', 'Japanese'], ['ko', 'Korean'], ['zh', 'Chinese']];
  const k = await choose('Subtitle language', langs.map((l) => l[1]));
  if (k < 0 || !P) return;
  const pp = P;
  toast('Looking for ' + langs[k][1] + ' subtitles…');
  const full = P.full || P.it;
  let vtt = null;
  try { vtt = await window.fh.findSubs({ type: P.it.type, tmdbId: P.it.id, imdbId: full.imdbId || '', title: P.it.title, season: P.s, episode: P.e, lang: langs[k][0], wyzieKey: S.settings.sub.wyzieKey || '', pageTracks: (P.src && P.src.subs) || [], headers: (P.src && P.src.headers) || {} }); } catch (err) { vtt = null; }
  if (P !== pp) return;
  if (vtt) { addSubtitleText(vtt); toast(langs[k][1] + ' subtitles loaded'); } else toast('No ' + langs[k][1] + ' subtitles found');
}
async function fileInfo() {
  const f = P.src.file;
  const v = P.video;
  const d = DL.get(dlKey(P.it, P.s, P.e));
  await ask('File info', f + '\n' + (v.videoWidth ? v.videoWidth + '×' + v.videoHeight + ' · ' : '') + fmtTime(v.duration || 0) + (d && d.size ? ' · ' + fmtSize(d.size) : '') + (d && d.source ? '\nDownloaded from ' + d.source : ''), 'OK', 'Close');
}
/** The server played another show: never use it for this title again, and start over. */
function wrongVideo() {
  const it = P.it, s = P.s, e = P.e, ep = P.epTitle, label = P.src.label;
  markWrong(it, label);
  toast(label + ' won’t be used for this title again', 4500);
  startPlay(it, s, e, ep);
}
async function animeQualityMenu() {
  const it = P.it, s = P.s, e = P.e, ep = P.epTitle;
  toast('Looking at what the site offers…');
  let r = null;
  try { r = await window.fh.anime.labels(animeRef(P.full || it), e, animeDub(), S.settings.stream.animeSite); } catch (err) { r = null; }
  if (!r || !r.labels || !r.labels.length) return toast('The site did not list any qualities');
  const i = await choose('Quality on ' + r.site, r.labels, 'The episode restarts in the quality you choose.');
  if (i < 0) return;
  P.quality = (/(\d{3,4})p/.exec(r.labels[i]) || [])[0] || 'best';
  return startPlay(it, s, e, ep, { only: r.site, label: r.labels[i] });
}
async function serverMenu() {
  const full = P.full || P.it;
  const it = P.it, s = P.s, e = P.e, ep = P.epTitle;
  if (it.type === 'anime') {
    const names = ANIME_SITES.filter((x) => x !== 'Auto');
    const i = await choose('Choose an anime site', ['Automatic (the next one that works)'].concat(names), 'The episode restarts on the site you choose. Others are skipped.');
    if (i < 0) return;
    if (i === 0) return startPlay(it, s, e, ep, { exclude: P.exclude.concat(P.src.site ? [P.src.site] : []) });
    return startPlay(it, s, e, ep, { only: names[i - 1] });
  }
  const src = webOrder(sourcesFor(full, s, e), full);
  const i = await choose('Try another server', src.map((x) => x.label + (wrongLabels(it).includes(x.label) ? ' (marked wrong)' : '')), 'The player restarts on the server you choose.');
  if (i < 0) return;
  S.settings.stream.last = src[i].label; save();
  // remove it from the wrong list so a deliberate pick is honoured, and put it first
  const w = wrongLabels(it); const k = w.indexOf(src[i].label); if (k >= 0) { w.splice(k, 1); save(); }
  const old = S.settings.stream.server; S.settings.stream.server = src[i].label;
  try { await startPlay(it, s, e, ep); } finally { S.settings.stream.server = old; }
}

// ---- keyboard
function onPlayerKey(e) {
  if (!P || !$('#modal').hidden) return;
  const v = P.video;
  const k = e.key;
  if (k === 'Escape') { if (P.menu) closeMenu(); else if (document.fullscreenElement) document.exitFullscreen(); else closePlayer(); e.preventDefault(); return; }
  if (!v || !P.ready) return;
  if (k === ' ' || k === 'k') { v.paused ? v.play() : v.pause(); }
  else if (k === 'ArrowLeft') seekBy(-5); else if (k === 'ArrowRight') seekBy(5);
  else if (k === 'j') seekBy(-(S.settings.play.seek || 10)); else if (k === 'l') seekBy(S.settings.play.seek || 10);
  else if (k === 'ArrowUp') { v.volume = Math.min(1, v.volume + 0.05); P.vol = v.volume; }
  else if (k === 'ArrowDown') { v.volume = Math.max(0, v.volume - 0.05); P.vol = v.volume; }
  else if (k === 'f') toggleFs();
  else if (k === 'm') { v.muted = !v.muted; }
  else if (k === 'c') toggleCC();
  else if (k === 'n') playNext();
  else return;
  e.preventDefault(); showCtl();
}

function closePlayer(silent) {
  if (!P) return;
  saveProgress();
  playToken++;
  clearTimeout(P.ctlTimer);
  try { if (P.hls) P.hls.destroy(); } catch (e) { /* ignore */ }
  try { P.video.pause(); P.video.removeAttribute('src'); P.video.load(); } catch (e) { /* ignore */ }
  document.removeEventListener('keydown', onPlayerKey, true);
  window.fh.setMediaHeaders({});
  window.fh.keepAwake(false);
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {});
  const el = $('#player');
  el.hidden = true; el.innerHTML = '';
  P = null;
  if (!silent) { const cur = stack[stack.length - 1]; if (cur) paint(cur.scroll || 0); }
}


/* Servers that failed recently are tried last, so a dead one costs one wait, not one per play. */
function hostOf(u) { try { return new URL(u).host; } catch (e) { return u; } }
function markServer(url, bad) {
  const h = S.settings.stream.bad = S.settings.stream.bad || {};
  if (bad) h[hostOf(url)] = Date.now(); else delete h[hostOf(url)];
  save();
}
function byHealth(list) {
  const h = (S.settings.stream && S.settings.stream.bad) || {};
  const isBad = (x) => Date.now() - (h[hostOf(x.url)] || 0) < 3 * 3600 * 1000;
  return list.filter((x) => !isBad(x)).concat(list.filter(isBad));
}
