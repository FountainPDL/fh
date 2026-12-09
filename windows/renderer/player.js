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

async function startPlay(it, s, e, epTitle) {
  if (P) closePlayer(true);
  s = s || 1; e = e || 1;
  const token = ++playToken;
  const el = $('#player');
  el.hidden = false;
  el.className = '';
  el.innerHTML = '<video id="pv" playsinline></video><div class="pload" id="pload"><div class="spin"></div><div id="pstat" style="font-size:17px">Getting ready…</div><div class="small" id="psub"></div><div id="pfail" class="acts" style="justify-content:center"></div><button class="btn" id="pcancel">Cancel</button></div>';
  P = { it, s, e, epTitle: epTitle || '', token, video: $('#pv'), hls: null, ready: false, lastSave: 0, lastT: 0, ctlTimer: null, menu: null, subs: [], skipShown: false };
  $('#pcancel').onclick = () => closePlayer();
  document.addEventListener('keydown', onPlayerKey, true);
  recordHistory(it, s, e);

  const file = dlFile(it, s, e);
  if (file) {
    const exists = await window.fh.dl.exists(file);
    if (token !== playToken) return;
    if (exists) { $('#pstat').textContent = 'Playing the downloaded file'; return begin({ kind: 'file', url: 'file:///' + file.replace(/\\/g, '/').replace(/^\/+/, '').split('/').map(encodeURIComponent).join('/').replace(/^([A-Za-z])%3A/, '$1:'), file }); }
  }
  const full = await fullItem(it);
  if (token !== playToken) return;
  P.full = full;
  const sources = byHealth(sourcesFor(full, s, e));
  const sec = S.settings.stream.timeoutSec * 1000;
  for (let i = 0; i < sources.length; i++) {
    if (token !== playToken) return;
    $('#pstat').textContent = 'Finding a stream…';
    $('#psub').textContent = 'Trying ' + sources[i].label + ' (' + (i + 1) + ' of ' + sources.length + ')';
    let found = null;
    try { found = await window.fh.resolve(sources[i].url, sec); } catch (err) { found = null; }
    if (token !== playToken) return;
    if (!found || !found.url) markServer(sources[i].url, true);
    if (found && found.url) {
      markServer(sources[i].url, false);
      S.settings.stream.last = sources[i].label; save();
      return begin({ kind: 'stream', url: found.url, headers: found.headers, subs: found.subs || [], server: sources[i].label });
    }
  }
  // nothing worked
  $('.spin', el).style.display = 'none';
  $('#pstat').textContent = 'No working stream was found';
  $('#psub').textContent = 'The servers may be busy. Try again, or open a server’s own web player.';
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
    '<div class="ctl" id="ctl"><div class="tb"><button id="pBack" title="Back (Esc)">‹</button><div class="ttl">' + esc(titleLine(it, P.s, P.e, P.epTitle)) + '</div><button id="pServer" title="Other servers" ' + (src.kind === 'stream' ? '' : 'hidden') + '>⇄</button></div>' +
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
    $('#pload').innerHTML = '<div id="pstat" style="font-size:17px">' + esc(msg) + '</div><div class="acts" style="justify-content:center"><button class="btn primary" id="pretry">Try again</button><button class="btn" id="pclose">Close</button></div>';
    $('#pretry').onclick = () => startPlay(it, P.s, P.e, P.epTitle);
    $('#pclose').onclick = () => closePlayer();
  };
  v.addEventListener('error', () => { if (!P.ready) fail(src.kind === 'file' ? 'This file could not be played.' : 'The stream could not be played.'); });
  v.addEventListener('loadedmetadata', () => { P.ready = true; $('#pload') && $('#pload').remove(); if (startPos) v.currentTime = startPos; v.play().catch(() => {}); showCtl(); });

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
  tr.addEventListener('load', () => { tr.track.mode = S.settings.sub.auto ? 'showing' : 'disabled'; });
  P0.hasSubs = true;
  paintCC();
}
function paintCC() { const b = $('#pCC'); if (b && P) b.style.opacity = P.hasSubs ? '1' : '.4'; if (b && P && P.track) b.style.color = P.track.track.mode === 'showing' ? 'var(--accent)' : ''; }

function wirePlayer() {
  const v = P.video;
  const el = $('#player');
  const q = (id) => $(id, el);
  q('#pBack').onclick = () => closePlayer();
  const toggle = () => { if (v.paused) v.play().catch(() => {}); else v.pause(); };
  q('#pPlay').onclick = toggle; q('#pPlay2').onclick = toggle;
  v.addEventListener('click', toggle);
  v.addEventListener('dblclick', () => toggleFs());
  q('#pBk').onclick = () => seekBy(-10); q('#pFw').onclick = () => seekBy(10);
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
function openMenu(items) {
  closeMenu();
  const m = h('<div class="pmenu">' + items.map((x, i) => x.head ? '<div class="small" style="padding:6px 12px">' + esc(x.head) + '</div>' : '<button data-i="' + i + '" class="' + (x.on ? 'on' : '') + '">' + esc(x.label) + '</button>').join('') + '</div>');
  $('#player').appendChild(m);
  P.menu = m;
  $$('[data-i]', m).forEach((b) => { b.onclick = (e) => { e.stopPropagation(); const x = items[+b.dataset.i]; closeMenu(); x.run(); }; });
  setTimeout(() => { const off = (e) => { if (!m.contains(e.target)) { closeMenu(); document.removeEventListener('mousedown', off, true); } }; document.addEventListener('mousedown', off, true); }, 0);
}
function settingsMenu() {
  const v = P.video;
  const items = [{ head: 'Speed' }];
  [0.5, 0.75, 1, 1.25, 1.5, 2].forEach((s) => items.push({ label: s + '×', on: v.playbackRate === s, run: () => { v.playbackRate = s; } }));
  if (P.hls && P.hls.levels && P.hls.levels.length > 1) {
    items.push({ head: 'Quality' });
    items.push({ label: 'Auto', on: P.hls.currentLevel === -1, run: () => { P.hls.currentLevel = -1; } });
    P.hls.levels.map((l, i) => ({ h: l.height || 0, i })).sort((a, b) => b.h - a.h).forEach((l) => items.push({ label: l.h ? l.h + 'p' : 'Level ' + l.i, on: P.hls.currentLevel === l.i, run: () => { P.hls.currentLevel = l.i; } }));
  }
  items.push({ head: 'Subtitles' });
  items.push({ label: 'Choose a subtitle file…', run: async () => { const vtt = await window.fh.pickSubs(); if (vtt) addSubtitleText(vtt); else toast('That file could not be read'); } });
  openMenu(items);
}
function addSubtitleText(vtt) {
  if (P.track) P.track.remove();
  const tr = document.createElement('track');
  tr.kind = 'subtitles'; tr.label = 'Subtitles'; tr.src = URL.createObjectURL(new Blob([vtt], { type: 'text/vtt' }));
  P.video.appendChild(tr);
  P.track = tr; P.hasSubs = true;
  tr.track.mode = 'showing';
  paintCC();
}
async function serverMenu() {
  const full = P.full || P.it;
  const src = sourcesFor(full, P.s, P.e);
  const i = await choose('Try another server', src.map((x) => x.label), 'The player restarts on the server you choose.');
  if (i < 0) return;
  const it = P.it, s = P.s, e = P.e, ep = P.epTitle;
  S.settings.stream.last = src[i].label; save();
  startPlay(it, s, e, ep);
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
  else if (k === 'j') seekBy(-10); else if (k === 'l') seekBy(10);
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
