'use strict';
/* More menu: settings (in sub pages), stats, storage manager, backup, about and help. */

// ---- tiny builder for settings rows
function line(o) {
  const el = h('<div class="line' + (o.click ? ' click' : '') + '"><div class="grow"><div class="lt">' + esc(o.title) + '</div>' + (o.sub ? '<div class="ls">' + esc(o.sub) + '</div>' : '') + '</div><div class="ctl2"></div></div>');
  const c = $('.ctl2', el);
  if (o.toggle) {
    const sw = h('<div class="switch' + (o.toggle.get() ? ' on' : '') + '"></div>');
    sw.onclick = (e) => { e.stopPropagation(); const v = !o.toggle.get(); o.toggle.set(v); sw.classList.toggle('on', v); };
    el.onclick = () => sw.click();
    el.classList.add('click');
    c.appendChild(sw);
  }
  if (o.select) {
    const s = h('<select>' + o.select.opts.map((x) => '<option value="' + esc(x[0]) + '"' + (String(x[0]) === String(o.select.get()) ? ' selected' : '') + '>' + esc(x[1]) + '</option>').join('') + '</select>');
    s.onchange = () => o.select.set(s.value);
    c.appendChild(s);
  }
  if (o.range) {
    const r = h('<input type="range" min="' + o.range.min + '" max="' + o.range.max + '" step="' + (o.range.step || 1) + '" value="' + o.range.get() + '">');
    const lab = h('<span class="small" style="min-width:48px;text-align:right">' + (o.range.fmt ? o.range.fmt(o.range.get()) : o.range.get()) + '</span>');
    r.oninput = () => { o.range.set(+r.value); lab.textContent = o.range.fmt ? o.range.fmt(+r.value) : r.value; };
    c.appendChild(r); c.appendChild(lab);
  }
  if (o.value) c.appendChild(h('<span class="small">' + esc(o.value) + '</span>'));
  if (o.click) { el.onclick = o.click; if (!o.value && !o.toggle) c.appendChild(h('<span class="sub" style="font-size:20px">›</span>')); }
  return el;
}
function panel(lines) { const p = h('<div class="panel"></div>'); lines.forEach((l) => p.appendChild(l)); return p; }
function page(title, ...parts) {
  const w = h('<div><h1>' + esc(title) + '</h1></div>');
  parts.forEach((p) => { if (typeof p === 'string') w.appendChild(h('<div class="small" style="margin:-8px 0 14px">' + esc(p) + '</div>')); else w.appendChild(p); });
  return w;
}
const setT = (k, v) => { S.settings.theme[k] = v; save(); applyTheme(); };

// ------------------------------------------------------------------ More
PAGES.more = async () => {
  const info = await window.fh.info();
  const rows = [
    ['set-appearance', 'Appearance', 'Theme, colours, text size, title animation'],
    ['set-home', 'Home and lists', 'Start screen, rows, grid size, ratings'],
    ['set-playback', 'Player', 'Skip button, autoplay next, resume, speed'],
    ['set-streaming', 'Streaming', 'Anime language, server wait time'],
    ['set-downloads', 'Downloads', 'Folder, quality, parallel downloads'],
    ['set-subtitles', 'Subtitles', 'Language and look'],
    ['set-newep', 'New episodes', 'Notifications and automatic downloads'],
    ['set-adult', 'Anime 18+', 'Adults only, off by default'],
    ['set-privacy', 'Private library', 'PIN for hidden titles'],
    ['stats', 'Stats', 'Watch time, streak, most watched'],
    ['storage', 'Storage manager', 'See what downloads use and clean up'],
    ['errorlog', 'Error log', 'Crashes and errors the app has run into'],
    ['backup', 'Backup and restore', 'Save or restore your library and settings'],
    ['set-data', 'Data and reset', ''],
    ['help', 'Help', 'How to use the app, step by step'],
    ['about', 'About', 'Version ' + info.version]
  ];
  return page('More', panel(rows.map((r) => line({ title: r[1], sub: r[2], click: () => go(r[0]) }))));
};

// ------------------------------------------------------------------ Appearance
PAGES['set-appearance'] = async () => {
  const t = S.settings.theme;
  const modes = [['dark', 'Dark'], ['light', 'Light'], ['amoled', 'Black (AMOLED)'], ['auto', 'Follow Windows']];
  const pal = h('<div class="line"><div class="grow"><div class="lt">Colour palette</div><div class="ls">Tap one, or use the colour wheel below for any colour</div><div class="swatches" style="margin-top:12px"></div></div></div>');
  const sw = $('.swatches', pal);
  const draw = () => {
    sw.innerHTML = PALETTES.map((p) => '<button class="sw ' + (t.hue === p[1] && t.sat === p[2] ? 'on' : '') + '" title="' + p[0] + '" data-h="' + p[1] + '" data-s="' + p[2] + '" style="background:hsl(' + p[1] + ' ' + p[2] + '% 55%)"></button>').join('');
    $$('.sw', sw).forEach((b) => { b.onclick = () => { setT('hue', +b.dataset.h); setT('sat', +b.dataset.s); draw(); hueRow.querySelector('input').value = t.hue; satRow.querySelector('input').value = t.sat; }; });
  };
  const hueRow = line({ title: 'Colour wheel', sub: 'Any colour, from red through purple and back', range: { min: 0, max: 359, get: () => t.hue, set: (v) => { setT('hue', v); draw(); }, fmt: (v) => v + '°' } });
  const satRow = line({ title: 'Colour strength', sub: 'Soft pastel to vivid', range: { min: 15, max: 100, get: () => t.sat, set: (v) => { setT('sat', v); draw(); }, fmt: (v) => v + '%' } });
  draw();
  return page('Appearance',
    panel([
      line({ title: 'Mode', select: { opts: modes, get: () => t.mode, set: (v) => setT('mode', v) } }),
      pal, hueRow, satRow,
      line({ title: 'Background tint', sub: 'Add a hint of colour to the background (0 = neutral)', range: { min: 0, max: 100, get: () => t.bgTint, set: (v) => setT('bgTint', v), fmt: (v) => v + '%' } }),
      line({ title: 'Background colour', sub: 'The hue of the tint', range: { min: 0, max: 359, get: () => t.bgHue, set: (v) => setT('bgHue', v), fmt: (v) => v + '°' } })
    ]),
    panel([
      line({ title: 'Text and picture size', sub: 'Makes the whole app bigger or smaller', range: { min: 80, max: 140, step: 5, get: () => t.scale, set: (v) => setT('scale', v), fmt: (v) => v + '%' } }),
      line({ title: 'Roundness of corners', range: { min: 0, max: 28, get: () => t.radius, set: (v) => setT('radius', v), fmt: (v) => v + ' px' } }),
      line({ title: 'Font', select: { opts: [['system', 'Windows default'], ['rounded', 'Rounded'], ['serif', 'Serif'], ['mono', 'Typewriter']], get: () => t.font, set: (v) => setT('font', v) } }),
      line({ title: 'Animated colour-changing title', sub: '“Fountain Home” keeps cycling through every colour', toggle: { get: () => t.animTitle, set: (v) => setT('animTitle', v) } })
    ]),
    panel([line({ title: 'Reset appearance', click: async () => { if (await ask('Reset appearance?', 'All colour and size choices go back to the standard look.', 'Reset')) { S.settings.theme = Object.assign({}, DEFAULTS.theme); save(); applyTheme(); go('set-appearance', {}, { replace: true }); } } })])
  );
};

PAGES['set-home'] = async () => {
  const g = S.settings.general;
  return page('Home and lists', panel([
    line({ title: 'Start screen', sub: 'What opens when you launch the app', select: { opts: [['home', 'Home'], ['movies', 'Movies'], ['tv', 'TV Shows'], ['anime', 'Anime'], ['library', 'Library']], get: () => g.startTab || 'home', set: (v) => { g.startTab = v; save(); } } }),
    line({ title: 'Poster grid columns', sub: 'Used in lists and search. Automatic fits the window.', select: { opts: [[0, 'Automatic'], [3, '3'], [4, '4'], [5, '5'], [6, '6'], [8, '8']], get: () => g.gridCols || 0, set: (v) => { g.gridCols = +v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Poster size', sub: 'How big posters are when the columns are automatic', select: { opts: [[0, 'Medium'], [1, 'Small'], [3, 'Large']], get: () => g.posterSize || 0, set: (v) => { g.posterSize = +v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Show ratings on posters', toggle: { get: () => g.showRating !== false, set: (v) => { g.showRating = v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Block ads with AdGuard DNS', sub: 'Web addresses are looked up through AdGuard, which blocks advertising and tracking hosts. Takes effect the next time the app starts', toggle: { get: () => g.adguardDns !== false, set: (v) => { g.adguardDns = v; save(); } } }),
    line({ title: 'Continue watching row', sub: 'Pick up where you left off', toggle: { get: () => g.showContinue !== false, set: (v) => { g.showContinue = v; save(); } } }),
    line({ title: 'Top 10 row', sub: 'The numbered trending row', toggle: { get: () => g.showTop10 !== false, set: (v) => { g.showTop10 = v; save(); } } }),
    line({ title: 'My list row', toggle: { get: () => g.showMyList !== false, set: (v) => { g.showMyList = v; save(); } } })
  ]));
};

PAGES['set-newep'] = async () => {
  const d = S.settings.dl;
  return page('New episodes', panel([
    line({ title: 'New episode notifications', sub: 'While the app is open, checks every few hours and tells you when a title in your list has a new episode', toggle: { get: () => d.notifyNew !== false, set: (v) => { d.notifyNew = v; save(); if (v) checkNewEpisodes(true); } } }),
    line({ title: 'Download new episodes automatically', sub: 'Downloads new episodes of titles you have started watching, using your quality and folder settings. Uses storage and data', toggle: { get: () => !!d.autoNew, set: (v) => { d.autoNew = v; save(); } } }),
    line({ title: 'Check now', click: () => checkNewEpisodes(true) })
  ]), 'The app has to be running to check. Leave it open in the background, or open it now and then.');
};

PAGES['set-adult'] = async () => {
  const a = S.settings.adult;
  return page('Anime 18+', panel([
    line({ title: 'Enable 18+ content', sub: 'Adds an 18+ button on the Anime page. Off by default. Adults only.', toggle: { get: () => a.enabled, set: async (v) => {
      if (v && !(await ask('Adults only', 'This turns on a section with adult (18+) anime. Only continue if you are 18 or older.', 'I am 18 or older'))) { go('set-adult', {}, { replace: true }); return; }
      a.enabled = v; if (!v) a.mode = false; save(); go('set-adult', {}, { replace: true });
    } } })
  ]), 'Titles that depict minors are always hidden.');
};

PAGES['set-playback'] = async () => {
  const p = S.settings.play;
  const sp = [0.5, 0.75, 1, 1.25, 1.5, 2, 3];
  return page('Player', panel([
    line({ title: 'Start playing as soon as it loads', toggle: { get: () => p.autoplay !== false, set: (v) => { p.autoplay = v; save(); } } }),
    line({ title: 'Continue where I stopped', toggle: { get: () => p.resume, set: (v) => { p.resume = v; save(); } } }),
    line({ title: 'Play the next episode by itself', toggle: { get: () => p.autoNext, set: (v) => { p.autoNext = v; save(); } } }),
    line({ title: 'Keep the screen on while watching', toggle: { get: () => p.keepAwake !== false, set: (v) => { p.keepAwake = v; save(); } } }),
    line({ title: 'Show the skip button', sub: 'One button: skips the intro near the start and the outro near the end', toggle: { get: () => p.showSkip, set: (v) => { p.showSkip = v; save(); } } }),
    line({ title: 'Skip the intro automatically', sub: 'Jumps ahead by the intro length when an episode starts', toggle: { get: () => !!p.autoSkipIntro, set: (v) => { p.autoSkipIntro = v; save(); } } }),
    line({ title: 'Skip intro length', range: { min: 5, max: 180, step: 5, get: () => p.skipIntro, set: (v) => { p.skipIntro = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Skip outro length', range: { min: 5, max: 180, step: 5, get: () => p.skipOutro, set: (v) => { p.skipOutro = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Jump buttons', sub: 'Seconds to jump with the ⟲ ⟳ buttons and the J and L keys', select: { opts: [5, 10, 15, 30].map((x) => [x, x + ' seconds']), get: () => p.seek || 10, set: (v) => { p.seek = +v; save(); } } }),
    line({ title: 'Default speed', select: { opts: sp.map((x) => [x, x + '×']), get: () => p.speed, set: (v) => { p.speed = +v; save(); } } }),
    line({ title: 'Hold to speed up', sub: 'Speed while you press and hold the picture', select: { opts: [[1.5, '1.5×'], [2, '2×'], [3, '3×']], get: () => p.hold || 2, set: (v) => { p.hold = +v; save(); } } }),
    line({ title: 'Play downloads in', sub: 'The built-in player, or the video app Windows uses for the file', select: { opts: [['builtin', 'Built-in player'], ['external', 'Default video app']], get: () => p.external || 'builtin', set: (v) => { p.external = v; save(); } } }),
    line({ title: 'Default picture size', sub: 'Fit shows everything, Crop fills the window', select: { opts: [['fit', 'Fit'], ['stretch', 'Stretch'], ['crop', 'Crop']], get: () => p.resize || 'fit', set: (v) => { p.resize = v; save(); } } }),
    line({ title: 'Hide the buttons after', range: { min: 2, max: 10, get: () => p.hideAfter, set: (v) => { p.hideAfter = v; save(); }, fmt: (v) => v + ' s' } })
  ]));
};

PAGES['set-streaming'] = async () => {
  const s = S.settings.stream;
  const wrongCount = Object.keys(s.wrong || {}).length;
  return page('Streaming', panel([
    line({ title: 'Anime language', sub: 'Subtitled or dubbed, where the site offers both', select: { opts: [['sub', 'Subbed'], ['dub', 'Dubbed']], get: () => s.animeLang, set: (v) => { s.animeLang = v; save(); } } }),
    line({ title: 'Anime site', sub: 'Which site is tried first for streaming and downloads', select: { opts: ANIME_SITES.map((x) => [x, x]), get: () => s.animeSite || 'Auto', set: (v) => { s.animeSite = v; save(); } } }),
    line({ title: 'Anime streaming quality', sub: 'Picks the closest quality the site offers. Change it for one episode from the player’s ⚙ menu', select: { opts: [['best', 'Best available'], ['1080p', '1080p'], ['720p', '720p'], ['480p', '480p'], ['360p', '360p']], get: () => s.quality || 'best', set: (v) => { s.quality = v; save(); } } }),
    line({ title: 'Default server (movies and TV)', sub: 'The server that is tried first', select: { opts: [['', 'Automatic']].concat(DEFAULT_SERVERS.map((x) => [x, x])), get: () => s.server || '', set: (v) => { s.server = v; save(); } } }),
    line({ title: 'Wait for each server', sub: 'How long to wait before trying the next server', range: { min: 8, max: 40, get: () => s.timeoutSec, set: (v) => { s.timeoutSec = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Forget the server that worked last', value: s.last || 'none', click: () => { s.last = ''; s.bad = {}; save(); toast('Done'); go('set-streaming', {}, { replace: true }); } }),
    line({ title: 'Forget “wrong video” marks', sub: 'Servers you marked as showing the wrong show', value: wrongCount ? wrongCount + ' title' + (wrongCount === 1 ? '' : 's') : 'none', click: () => { s.wrong = {}; save(); toast('Done'); go('set-streaming', {}, { replace: true }); } })
  ]), 'While watching, open the ⋯ menu to choose a site or server by hand, or tell the app a server showed the wrong video.');
};

PAGES['set-downloads'] = async () => {
  const d = S.settings.dl;
  const info = await window.fh.info();
  const used = await window.fh.dirSize(d.dir || info.videos).catch(() => 0);
  const count = Array.from(DL.values()).filter((x) => x.status === 'done').length;
  return page('Downloads', panel([
    line({ title: 'Download folder', sub: d.dir || info.videos, click: async () => { const p = await window.fh.pickDir(); if (p) { d.dir = p; save(); go('set-downloads', {}, { replace: true }); } } }),
    line({ title: 'Use the standard folder', sub: info.videos, click: () => { d.dir = ''; save(); go('set-downloads', {}, { replace: true }); } }),
    line({ title: 'Download quality', sub: 'Picks the closest quality the server offers (some servers offer only one)', select: { opts: [['ask', 'Ask every time'], ['best', 'Best available'], ['1080', '1080p'], ['720', '720p'], ['480', '480p'], ['360', '360p']], get: () => d.quality, set: (v) => { d.quality = v; save(); } } }),
    line({ title: 'Simultaneous downloads', sub: 'How many videos download at the same time', select: { opts: [1, 2, 3, 4, 5].map((x) => [x, String(x)]), get: () => d.parallel, set: (v) => { d.parallel = +v; save(); } } }),
    line({ title: 'Download subtitles', sub: 'Saved next to the video with the same name', toggle: { get: () => d.subs, set: (v) => { d.subs = v; save(); } } }),
    line({ title: 'Downloaded videos', sub: count + ' video' + (count === 1 ? '' : 's'), value: fmtSize(used) }),
    line({ title: 'Open the download folder', click: () => window.fh.openPath(d.dir || info.videos) }),
    line({ title: 'Delete all downloads', sub: 'Removes every downloaded video from this computer', click: async () => {
      if (!(await ask('Delete all downloads?', 'Every downloaded video and its subtitles are removed. This cannot be undone.', 'Delete'))) return;
      for (const x of Array.from(DL.values())) { await window.fh.dl.remove(x.key, true); DL.delete(x.key); }
      updateDlBadge(); toast('Deleted'); go('set-downloads', {}, { replace: true });
    } })
  ]), 'Videos are saved as MP4 files. A title page can play them straight from there.');
};

PAGES['set-subtitles'] = async () => {
  const s = S.settings.sub;
  const langs = [['en', 'English'], ['es', 'Spanish'], ['fr', 'French'], ['de', 'German'], ['pt', 'Portuguese'], ['it', 'Italian'], ['ar', 'Arabic'], ['ru', 'Russian'], ['tr', 'Turkish'], ['id', 'Indonesian'], ['hi', 'Hindi'], ['ja', 'Japanese'], ['ko', 'Korean'], ['zh', 'Chinese']];
  return page('Subtitles', panel([
    line({ title: 'Subtitle language', sub: 'Used for downloads and as the language the player turns on', select: { opts: langs, get: () => s.lang, set: (v) => { s.lang = v; save(); } } }),
    line({ title: 'Subtitle service key (optional)', sub: 'For more subtitle results. Free key from sub.wyzie.io/redeem', value: s.wyzieKey ? 'set' : 'none', click: async () => { const v = await prompt2('Subtitle service key', 'Paste your key (leave empty to remove it)', s.wyzieKey || ''); if (v == null) return; s.wyzieKey = v.trim(); save(); toast(s.wyzieKey ? 'Key saved' : 'Key removed'); go('set-subtitles', {}, { replace: true }); } }),
    line({ title: 'Turn on automatically', sub: 'When a subtitle is found for the video', toggle: { get: () => s.auto, set: (v) => { s.auto = v; save(); } } }),
    line({ title: 'Text size', range: { min: 60, max: 250, step: 10, get: () => s.size, set: (v) => { s.size = v; save(); applySubtitleStyle(); }, fmt: (v) => v + '%' } }),
    line({ title: 'Text colour', select: { opts: [['#ffffff', 'White'], ['#ffe14d', 'Yellow'], ['#6fe3ff', 'Cyan'], ['#7dff9a', 'Green']], get: () => s.color, set: (v) => { s.color = v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Background', sub: 'Box behind the text', select: { opts: [['none', 'None'], ['semi', 'Dark, see-through'], ['solid', 'Solid black']], get: () => s.bg, set: (v) => { s.bg = v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Text edge', select: { opts: [['none', 'None'], ['outline', 'Outline'], ['shadow', 'Shadow']], get: () => s.edge || 'outline', set: (v) => { s.edge = v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Position', sub: 'How high the subtitles sit', select: { opts: [[3, 'Lowest'], [8, 'Low'], [15, 'Higher'], [25, 'High']], get: () => s.bottom == null ? 8 : s.bottom, set: (v) => { s.bottom = +v; save(); } } })
  ]));
};

PAGES['set-privacy'] = async () => {
  const lines = [];
  lines.push(line({
    title: S.pin ? 'Change PIN' : 'Set a PIN', sub: 'Needed to open the private library. Four digits.', click: async () => {
      if (S.pin) { const old = await pinPad('Current PIN'); if (!old) return; if ((await sha(old)) !== S.pin) return toast('Wrong PIN'); }
      const a = await pinPad('New PIN', 'Choose four digits'); if (!a) return;
      const b = await pinPad('Repeat the PIN'); if (!b) return;
      if (a !== b) return toast('The two PINs did not match');
      S.pin = await sha(a); save(); toast('PIN saved'); go('set-privacy', {}, { replace: true });
    }
  }));
  if (S.pin) lines.push(line({
    title: 'Remove the PIN', sub: 'Private titles go back to the normal library', click: async () => {
      const old = await pinPad('Current PIN'); if (!old) return; if ((await sha(old)) !== S.pin) return toast('Wrong PIN');
      S.pin = ''; S.priv = []; save(); toast('PIN removed'); go('set-privacy', {}, { replace: true });
    }
  }));
  return page('Private library', panel(lines), 'Titles in the private library are hidden everywhere else in the app. Use “Move to private” on a title page. It locks again after 3 minutes.');
};

PAGES['set-data'] = async () => {
  const info = await window.fh.info();
  return page('Data and reset', panel([
    line({ title: 'Where the app keeps its data', sub: info.userData, click: () => window.fh.openPath(info.userData) }),
    line({ title: 'Delete all saved pages', sub: 'Titles saved for offline use. Downloads and the list stay.', click: async () => { const n = Object.keys(S.saved || {}).length; if (!n) return toast('No saved pages'); if (await ask('Delete ' + n + ' saved page' + (n === 1 ? '' : 's') + '?', 'They will need internet to open again.', 'Delete')) { for (const k of Object.keys(S.saved)) await window.fh.offline.pin(S.saved[k].keys || [], false); S.saved = {}; save(); toast('Deleted'); } } }),
    line({ title: 'Clear cache', sub: 'Frees saved pictures and the remembered anime episode lists', click: async () => { await window.fh.clearCache(); cache.clear(); toast('Cache cleared'); } }),
    line({ title: 'Clear history', sub: 'Empties Continue watching', click: async () => { if (await ask('Clear history?', 'Progress stays.', 'Clear')) { S.hist = []; save(); toast('Cleared'); } } }),
    line({ title: 'Clear watch progress', sub: 'Everything becomes unwatched', click: async () => { if (await ask('Clear all watch progress?', 'Watched marks and resume points are removed.', 'Clear')) { S.prog = {}; save(); toast('Cleared'); } } }),
    line({ title: 'Clear My list and favourites', click: async () => { if (await ask('Clear your list and favourites?', 'Titles saved with “+ My list” and ♡ are removed.', 'Clear')) { S.list = {}; save(); toast('Cleared'); } } }),
    line({ title: 'Reset all settings', sub: 'Puts every option back to its default. Your library stays.', click: async () => { if (await ask('Reset all settings?', 'Every option goes back to its default.', 'Reset')) { S.settings = merge(DEFAULTS, {}); save(); applyTheme(); toast('Settings reset'); } } }),
    line({ title: 'Reset everything', sub: 'Library, history, progress, settings and PIN. Downloaded videos are kept.', click: async () => { if (await ask('Reset everything?', 'This cannot be undone. Make a backup first if unsure.', 'Reset')) { window.fh.saveStore(null); location.reload(); } } })
  ]));
};

// ------------------------------------------------------------------ Stats
PAGES.stats = async () => {
  const days = S.stats.days;
  const out = [];
  for (let i = 6; i >= 0; i--) { const d = new Date(); d.setDate(d.getDate() - i); out.push({ k: dayKey(d.getTime()), n: i === 0 ? 'Today' : d.toLocaleDateString(undefined, { weekday: 'short' }) }); }
  const vals = out.map((o) => days[o.k] || 0);
  const mx = Math.max(1, ...vals);
  let streak = 0;
  for (let i = 0; i < 365; i++) { const d = new Date(); d.setDate(d.getDate() - i); if ((days[dayKey(d.getTime())] || 0) > 0 || (i === 0 && false)) streak++; else if (i === 0) continue; else break; }
  const top = S.hist.slice().sort((a, b) => (b.plays || 1) - (a.plays || 1)).slice(0, 5);
  const wk = vals.reduce((a, b) => a + b, 0);
  return page('Stats', h('<div class="statrow"><div class="stat"><b>' + fmtDur(S.stats.total) + '</b><span class="small">Total watch time</span></div><div class="stat"><b>' + fmtDur(wk) + '</b><span class="small">Last 7 days</span></div><div class="stat"><b>' + streak + ' day' + (streak === 1 ? '' : 's') + '</b><span class="small">Current streak</span></div><div class="stat"><b>' + Object.values(S.prog).filter((p) => p.watched).length + '</b><span class="small">Episodes and movies watched</span></div></div>'),
    h('<div class="week">' + out.map((o, i) => '<div><i style="height:' + Math.round(vals[i] / mx * 100) + '%"></i>' + esc(o.n) + '</div>').join('') + '</div>'),
    h('<h2>Most watched</h2>'),
    top.length ? panel(top.map((t) => line({ title: t.title, sub: (t.plays || 1) + ' episode' + ((t.plays || 1) === 1 ? '' : 's') + ' started', click: () => openItem(t.type, t.id) }))) : h('<div class="empty">Watch something first.</div>'));
};

// ------------------------------------------------------------------ Storage manager
PAGES.storage = async () => {
  const done = Array.from(DL.values()).filter((d) => d.status === 'done' && !isPriv(d.type + ':' + d.id));
  const groups = {};
  for (const d of done) { const k = d.type + ':' + d.id; (groups[k] = groups[k] || []).push(d); }
  const total = done.reduce((a, d) => a + (d.size || 0), 0);
  const watched = done.filter((d) => d.type !== 'movie' && (() => { const p = S.prog[d.type + ':' + d.id + ':' + d.season + ':' + d.episode]; return p && p.watched; })());
  const wBytes = watched.reduce((a, d) => a + (d.size || 0), 0);
  const parts = [h('<div class="statrow"><div class="stat"><b>' + done.length + '</b><span class="small">Downloaded videos</span></div><div class="stat"><b>' + fmtSize(total) + '</b><span class="small">Space used</span></div></div>')];
  if (watched.length) parts.push(panel([line({ title: 'Delete watched episodes', sub: watched.length + ' episodes · frees ' + fmtSize(wBytes), click: async () => { if (await ask('Delete ' + watched.length + ' watched episodes?', 'The files and subtitles are removed.', 'Delete')) { for (const d of watched) { await window.fh.dl.remove(d.key, true); DL.delete(d.key); } updateDlBadge(); go('storage', {}, { replace: true }); } } })]));
  const list = Object.values(groups).sort((a, b) => b.reduce((x, d) => x + d.size, 0) - a.reduce((x, d) => x + d.size, 0));
  parts.push(h('<h2>By title</h2>'));
  parts.push(list.length ? panel(list.map((g) => line({ title: g[0].title, sub: g.length + ' video' + (g.length === 1 ? '' : 's'), value: fmtSize(g.reduce((x, d) => x + d.size, 0)), click: async () => { if (await ask('Delete all downloads of ' + g[0].title + '?', 'The files and subtitles are removed.', 'Delete')) { for (const d of g) { await window.fh.dl.remove(d.key, true); DL.delete(d.key); } updateDlBadge(); go('storage', {}, { replace: true }); } } }))) : h('<div class="empty">Nothing is downloaded.</div>'));
  return page('Storage manager', ...parts);
};

// ------------------------------------------------------------------ Backup
PAGES.backup = async () => page('Backup and restore', panel([
  line({
    title: 'Save a backup file', sub: 'Library, history, progress, watched episodes, settings. Opens on Android and Windows', click: async () => {
      const r = await window.fh.exportBackup(await buildBackup());
      if (r.ok) toast('Backup saved: ' + r.file); else if (!r.cancelled) toast('Could not save the backup');
    }
  }),
  line({
    title: 'Restore from a backup file', sub: 'A backup from this app or from the Android app', click: async () => {
      const r = await window.fh.importBackup();
      if (!r.ok) { if (!r.cancelled) toast(r.error || 'Could not read that file'); return; }
      const b = readBackup(r.data);
      if (!b) return toast('That file is not a Fountain Home backup');
      const fromAndroid = b.from === 'android';
      const i = await choose('Restore this backup?', ['Add to what is here (keeps both)', 'Replace what is here'].concat(b.kind === 'windows' ? ['Replace everything exactly (also PIN and layout)'] : []),
        fromAndroid ? 'This is an Android backup: lists, history, progress, watched episodes and shared settings are brought over. The PIN and private titles stay on their own device.' : 'Choose how it should be restored.');
      if (i < 0) return;
      if (i === 2) { window.fh.saveStore(b.native); location.reload(); return; }
      if (b.portable) portableIn(b.portable, i === 0);
      else if (b.native) portableIn(portableFromNative(b.native), i === 0);
      save(); toast('Backup restored'); setTimeout(() => location.reload(), 400);
    }
  })
]), 'One backup file works on both apps. Downloaded videos are not part of it.');

/** The first Windows backup format has no shared part: build it from the old file. */
function portableFromNative(nat) {
  const keepS = S;
  try { S = nat; S.priv = S.priv || []; S.stats = S.stats || { total: 0, days: {} }; S.status = S.status || {}; S.settings = merge(DEFAULTS, nat.settings || {}); return portableOut(); }
  finally { S = keepS; }
}

// ------------------------------------------------------------------ About
PAGES.about = async () => {
  const info = await window.fh.info();
  return page('About', h('<div style="text-align:center;margin:10px 0 24px"><div class="brand chroma" style="font-size:34px">Fountain Home</div><div class="sub">Version ' + esc(info.version) + ' · Windows · by FountainPDL</div><div class="small" style="margin-top:8px">The Windows app and the Android app always share the same version number.</div></div>'),
    panel([
      line({ title: 'Help: how to use the app', click: () => go('help') }),
      line({
        title: 'Check for updates', click: async () => {
          const r = await window.fh.checkUpdate();
          if (!r.ok) return toast(r.error);
          if (newer(r.tag, info.version)) showUpdate(r, info.version); else toast('You have the latest version');
        }
      }),
      line({ title: 'Terms and conditions', click: () => go('terms') }),
      line({ title: 'Project page', sub: 'github.com/FountainPDL/fh', click: () => window.fh.openExternal('https://github.com/FountainPDL/fh') })
    ]),
    h('<div class="small" style="max-width:880px">Fountain Home does not host any media. It reads publicly available information and links from third-party sources; you are responsible for what you watch and download.</div>'));
};
function newer(tag, cur) {
  const n = (v) => String(v).replace(/^v/i, '').split('.').map((x) => parseInt(x, 10) || 0);
  const a = n(tag), b = n(cur);
  for (let i = 0; i < 3; i++) { if ((a[i] || 0) > (b[i] || 0)) return true; if ((a[i] || 0) < (b[i] || 0)) return false; }
  return false;
}

// ------------------------------------------------------------------ Help
const HELP = [
  ['The basics: what is this app?', 'Fountain Home lets you watch movies, TV series and anime on your computer. You do not need an account.\n\nThe bar on the left has the main pages:\n• Home: new and popular things to watch.\n• Movies, TV Shows and Anime: browse by kind.\n• Library: everything you saved and watched.\n• Downloads: videos saved on this computer.\n• More: settings, stats, backup and this help.\n\nThe box at the top searches movies, TV and anime. The ‹ button (or Alt + Left arrow) takes you one step back.'],
  ['How do I watch something?', '1. Click a poster on Home, or search for a name.\n2. A page with details opens.\n3. For a movie, click Play.\n4. For a series or anime, choose the season (if there is one), then click ▶ next to the episode.\n\nThe app looks for a working video by itself and tries other servers if one fails. This can take up to a minute. If nothing works, a “Web player” button opens the website’s own player.'],
  ['The video player', '• Move the mouse to show the buttons. They hide by themselves after a few seconds.\n• Space: play or pause. Left and right arrows: jump 5 seconds. J and L: jump 10 seconds.\n• F: full screen. M: mute. C: subtitles on or off. N: next episode. Esc: leave.\n• Click the line at the bottom to jump to another place.\n• The Skip button skips the intro near the start and the outro near the end. How many seconds it skips can be changed in More > Player.\n• CC chooses subtitles, ⚙ chooses speed and quality.'],
  ['Saving things to watch later', 'On a title page click “+ My list” to save it, or “♡ Favourite”. Everything you save is in the Library page. Use the chips (Watching, Favourites, Anime…) to filter.'],
  ['The Library page', '• Library: your saved titles.\n• History: titles you watched, newest first. Each title appears once, with the last episode you played.\n• Upcoming: when new episodes of your series come out.'],
  ['Downloading to watch without internet', 'On a title page click ⇩ next to an episode (or the Download button for a movie). Use “Download…” above the episode list to get several at once, for example the next 5 or all unwatched.\n\nSee progress in the Downloads page. When it finishes, click ▶ and the app plays the saved file, so no internet is used.\n\nChange the folder and quality in More > Downloads.'],
  ['Subtitles', 'Downloads try to bring subtitles by themselves. If there are none, or you want another language, click CC on a downloaded episode: you can search by language or choose a .srt or .vtt file from your computer.\n\nIn the player, the CC button turns subtitles on or off. Change their size and colour in More > Subtitles.'],
  ['Private library', 'Set a four digit PIN in More > Private library. Then use “Move to private” on a title page. Private titles disappear from every other page. Open the private library from the Library page with your PIN. It locks again after 3 minutes.\n\nDo not forget your PIN.'],
  ['Stats, Storage and Backup', '• Stats: watch time, streak, most watched.\n• Storage manager: how much space downloads use. Delete watched episodes in one click, or a whole title.\n• Backup: saves your library, progress and settings to a file. Use it before reinstalling Windows or moving to another computer, then restore it on the same page.'],
  ['Making the app look yours', 'More > Appearance has light, dark and black modes, 12 ready colours, a colour wheel for any colour, a background tint, text size, corner roundness and fonts. Changes happen right away.'],
  ['Updates', 'The Windows app and the Android app always share the same version number. In More > About you can check for a newer version and download the installer. A message also appears at the top when a new version is out.'],
  ['Something does not work', '• A video will not play: go back and try again, or use the Web player button.\n• Pictures or lists are empty: check your internet connection, then press the Try again button.\n• A download failed: open Downloads and click Retry.\n• Nothing helps: close the app completely and open it again.']
];
const TERMS_TEXT = `TERMS AND CONDITIONS

Last updated: December 2026

1. What Fountain Home is
Fountain Home is a free app that helps you find movies, TV series and anime and open them from third-party websites. It is made by FountainPDL (Fountain Home, a ministry brand). It has no accounts and no servers of its own for video.

2. We do not host media
Fountain Home does not store, upload or distribute any video, audio or subtitle files. It reads publicly available information (for example from TMDB and AniList) and links or streams that other websites provide. Those websites are not owned or controlled by us, can change or disappear at any time, and may show content that is protected by copyright in your country.

3. Your responsibility
You are responsible for what you watch and download and for following the laws of the place where you live. Use the app only for content you are allowed to view. If you are a rights holder and believe a link points to your work, please contact the owner of the website that hosts it, or write to us through the project page and we will look into removing the source from the app.

4. Anime 18+
The 18+ section is switched off by default and is meant for adults only. By switching it on you confirm that you are at least 18 years old (or the age of majority where you live) and that viewing such material is legal where you are.

5. Privacy
Your library, history, progress, settings and downloads stay on your device. A backup file is only created when you ask for one. To work, the app sends requests to third-party services such as TMDB, AniList, the streaming and subtitle sites it uses, and GitHub (to check for new versions). Those services can see your network address as any website would. The app has no advertising and no analytics. The private library PIN is stored on your device only.

6. Downloads
Downloaded files are saved on your device for your own offline use. Do not share or sell them.

7. No warranty
The app is provided as it is, without any promise that it will work, be available, be free of mistakes, or that every source will play. We are not responsible for any loss or damage that comes from using it, including from third-party websites it opens.

8. Updates and changes
New versions are published on the project page and the app can tell you when one is out. We may change the app, its sources or these terms at any time. Continuing to use the app after a change means you accept the new terms.

9. Contact
Project page: github.com/FountainPDL/fh
`;
PAGES.errorlog = async () => {
  const text = await window.fh.errlog.get();
  const box = h('<div class="panel" style="padding:14px 18px;white-space:pre-wrap;font-family:Consolas,monospace;font-size:12px;line-height:1.5;max-width:980px;max-height:62vh;overflow:auto;user-select:text"></div>');
  box.textContent = text || 'No errors have been recorded.';
  setTimeout(() => { box.scrollTop = box.scrollHeight; }, 0);
  const bar = h('<div style="display:flex;gap:10px;margin:0 0 14px"></div>');
  const btn = (label, fn) => { const b = h('<button class="btn">' + esc(label) + '</button>'); b.onclick = fn; bar.appendChild(b); };
  btn('Copy', async () => { if (!text) return toast('Nothing to copy'); try { await navigator.clipboard.writeText(text); toast('Copied'); } catch (e) { toast('Could not copy'); } });
  btn('Clear', async () => { if (!text) return; if (await ask('Clear the error log?', 'The recorded errors are removed.', 'Clear')) { await window.fh.errlog.clear(); go('errorlog', {}, { replace: true }); } });
  return page('Error log', bar, box);
};
PAGES.terms = async () => page('Terms and conditions', h('<div class="panel" style="padding:18px 22px;white-space:pre-wrap;line-height:1.6;max-width:880px">' + esc(TERMS_TEXT.replace(/^TERMS AND CONDITIONS\n\n/, '')) + '</div>'));
PAGES.help = async () => {
  const w = page('Help', h('<div class="small" style="margin:-8px 0 14px">Click a question to open the answer.</div>'));
  const p = h('<div class="panel"></div>');
  HELP.forEach((t) => {
    const el = h('<div class="line help"><div class="grow"><div class="lt">+ ' + esc(t[0]) + '</div><div class="ans">' + esc(t[1]) + '</div></div></div>');
    el.onclick = () => { el.classList.toggle('open'); $('.lt', el).textContent = (el.classList.contains('open') ? '− ' : '+ ') + t[0]; };
    p.appendChild(el);
  });
  w.appendChild(p);
  return w;
};
