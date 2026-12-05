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
    ['set-playback', 'Player', 'Skip button, autoplay next, resume, speed'],
    ['set-streaming', 'Streaming', 'Anime language, server wait time'],
    ['set-downloads', 'Downloads', 'Folder, quality, parallel downloads'],
    ['set-subtitles', 'Subtitles', 'Language and look'],
    ['set-privacy', 'Private library', 'PIN for hidden titles'],
    ['stats', 'Stats', 'Watch time, streak, most watched'],
    ['storage', 'Storage manager', 'See what downloads use and clean up'],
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

PAGES['set-playback'] = async () => {
  const p = S.settings.play;
  return page('Player', panel([
    line({ title: 'Show the skip button', sub: 'One button: skips the intro near the start and the outro near the end', toggle: { get: () => p.showSkip, set: (v) => { p.showSkip = v; save(); } } }),
    line({ title: 'Skip intro length', range: { min: 10, max: 180, step: 5, get: () => p.skipIntro, set: (v) => { p.skipIntro = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Skip outro length', range: { min: 10, max: 180, step: 5, get: () => p.skipOutro, set: (v) => { p.skipOutro = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Play the next episode by itself', toggle: { get: () => p.autoNext, set: (v) => { p.autoNext = v; save(); } } }),
    line({ title: 'Continue where I stopped', toggle: { get: () => p.resume, set: (v) => { p.resume = v; save(); } } }),
    line({ title: 'Hide the buttons after', range: { min: 2, max: 10, get: () => p.hideAfter, set: (v) => { p.hideAfter = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Default speed', select: { opts: [0.5, 0.75, 1, 1.25, 1.5, 2].map((x) => [x, x + '×']), get: () => p.speed, set: (v) => { p.speed = +v; save(); } } })
  ]));
};

PAGES['set-streaming'] = async () => {
  const s = S.settings.stream;
  return page('Streaming', panel([
    line({ title: 'Anime language', sub: 'Which version is tried first', select: { opts: [['sub', 'Subtitled'], ['dub', 'Dubbed']], get: () => s.animeLang, set: (v) => { s.animeLang = v; save(); } } }),
    line({ title: 'Wait for each server', sub: 'How long to wait before trying the next server', range: { min: 8, max: 40, get: () => s.timeoutSec, set: (v) => { s.timeoutSec = v; save(); }, fmt: (v) => v + ' s' } }),
    line({ title: 'Forget the server that worked last', value: s.last || 'none', click: () => { s.last = ''; save(); toast('Done'); go('set-streaming', {}, { replace: true }); } })
  ]));
};

PAGES['set-downloads'] = async () => {
  const d = S.settings.dl;
  const info = await window.fh.info();
  return page('Downloads', panel([
    line({ title: 'Download folder', sub: d.dir || info.videos, click: async () => { const p = await window.fh.pickDir(); if (p) { d.dir = p; save(); go('set-downloads', {}, { replace: true }); } } }),
    line({ title: 'Use the standard folder', sub: info.videos, click: () => { d.dir = ''; save(); go('set-downloads', {}, { replace: true }); } }),
    line({ title: 'Quality', sub: 'Highest available, or the best that is not above this', select: { opts: [['best', 'Best available'], ['1080', '1080p'], ['720', '720p'], ['480', '480p']], get: () => d.quality, set: (v) => { d.quality = v; save(); } } }),
    line({ title: 'Downloads at the same time', range: { min: 1, max: 4, get: () => d.parallel, set: (v) => { d.parallel = v; save(); }, fmt: (v) => String(v) } }),
    line({ title: 'Get subtitles with downloads', toggle: { get: () => d.subs, set: (v) => { d.subs = v; save(); } } }),
    line({ title: 'Open the download folder', click: () => window.fh.openPath(d.dir || info.videos) })
  ]), 'Videos are saved as MP4 files. A title page can play them straight from there.');
};

PAGES['set-subtitles'] = async () => {
  const s = S.settings.sub;
  const langs = [['en', 'English'], ['es', 'Spanish'], ['fr', 'French'], ['de', 'German'], ['pt', 'Portuguese'], ['it', 'Italian'], ['ar', 'Arabic'], ['ru', 'Russian'], ['tr', 'Turkish'], ['id', 'Indonesian'], ['hi', 'Hindi'], ['ja', 'Japanese'], ['ko', 'Korean'], ['zh', 'Chinese']];
  return page('Subtitles', panel([
    line({ title: 'Language', select: { opts: langs, get: () => s.lang, set: (v) => { s.lang = v; save(); } } }),
    line({ title: 'Turn on automatically', sub: 'When a subtitle is found for the video', toggle: { get: () => s.auto, set: (v) => { s.auto = v; save(); } } }),
    line({ title: 'Size', range: { min: 60, max: 220, step: 10, get: () => s.size, set: (v) => { s.size = v; save(); applySubtitleStyle(); }, fmt: (v) => v + '%' } }),
    line({ title: 'Colour', select: { opts: [['#ffffff', 'White'], ['#ffe14d', 'Yellow'], ['#7dff9a', 'Green'], ['#6fe3ff', 'Cyan']], get: () => s.color, set: (v) => { s.color = v; save(); applySubtitleStyle(); } } }),
    line({ title: 'Background', select: { opts: [['semi', 'Dark, see-through'], ['solid', 'Solid black'], ['none', 'None']], get: () => s.bg, set: (v) => { s.bg = v; save(); applySubtitleStyle(); } } })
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
    line({ title: 'Clear history', click: async () => { if (await ask('Clear history?', 'Progress stays.', 'Clear')) { S.hist = []; save(); toast('Cleared'); } } }),
    line({ title: 'Clear watch progress', sub: 'Everything becomes unwatched', click: async () => { if (await ask('Clear all watch progress?', 'Watched marks and resume points are removed.', 'Clear')) { S.prog = {}; save(); toast('Cleared'); } } }),
    line({ title: 'Reset everything', sub: 'Library, history, progress, settings and PIN. Downloaded videos are kept.', click: async () => { if (await ask('Reset everything?', 'This cannot be undone. Make a backup first if unsure.', 'Reset')) { const keep = S.pin; void keep; window.fh.saveStore({}); location.reload(); } } })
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
    title: 'Save a backup file', sub: 'Library, history, progress, settings and PIN', click: async () => {
      const r = await window.fh.exportBackup({ app: 'FountainHome-Windows', version: (await window.fh.info()).version, saved: new Date().toISOString(), data: S });
      if (r.ok) toast('Backup saved: ' + r.file); else if (!r.cancelled) toast('Could not save the backup');
    }
  }),
  line({
    title: 'Restore from a backup file', sub: 'Replaces what is in the app now', click: async () => {
      const r = await window.fh.importBackup();
      if (!r.ok) { if (!r.cancelled) toast(r.error || 'Could not read that file'); return; }
      const data = r.data && r.data.data ? r.data.data : r.data;
      if (!data || typeof data !== 'object' || !data.settings) return toast('That file is not a Fountain Home backup');
      if (!(await ask('Restore this backup?', 'Your current library and settings will be replaced.', 'Restore'))) return;
      window.fh.saveStore(data); location.reload();
    }
  })
]), 'Android backups use a different format, so the two are not interchangeable yet.');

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
          if (newer(r.tag, info.version)) { if (await ask('Version ' + r.tag + ' is available', 'Download the new installer now?', 'Download')) window.fh.openExternal(r.url); } else toast('You have the latest version');
        }
      }),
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
