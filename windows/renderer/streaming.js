'use strict';
/* Which server plays what: default server, wrong-video memory, anime sites, and the source name shown to the user. */

const DEFAULT_SERVERS = ['VidSrc', 'VidLink', 'VidCore', 'VidRock', 'VIDEASY', 'VidFast', 'VidKing', '111Movies', 'Peachify', 'SuperFlix', 'VidNest', '2Embed', 'AutoEmbed', 'SuperEmbed VIP', 'SuperEmbed'];
let ANIME_SITES = ['Auto', 'AnimePahe', 'AniPM', 'Anikoto', 'AnimeFlixer', 'AnimeParadise', 'AnimeStream'];
(async () => { try { const l = await window.fh.anime.sites(); if (l && l.length) ANIME_SITES = l; } catch (e) { /* keep the built-in list */ } })();

// ---- "wrong video" memory: servers that showed the wrong show for one title are skipped for it
const wrongKey = (it) => it.type + ':' + it.id;
function wrongLabels(it) { return ((S.settings.stream.wrong || {})[wrongKey(it)]) || []; }
function markWrong(it, label) {
  const w = S.settings.stream.wrong = S.settings.stream.wrong || {};
  const l = w[wrongKey(it)] = w[wrongKey(it)] || [];
  if (label && !l.includes(label)) l.push(label);
  save();
}
function clearWrong(it) { const w = S.settings.stream.wrong || {}; delete w[wrongKey(it)]; save(); }

/** Movie/TV servers in the order to try: default server first, the wrong ones removed, dead ones last. */
function webOrder(list, it) {
  const st = S.settings.stream;
  const wrong = it ? wrongLabels(it) : [];
  let l = list.filter((x) => !wrong.includes(x.label));
  if (!l.length) l = list.slice();
  const first = st.server || st.last;
  if (first) { const mine = l.filter((x) => x.label === first); l = mine.concat(l.filter((x) => !mine.includes(x))); }
  return byHealth(l);
}

// ---- anime: a reference to the title the sites can search for
function animeRef(it) {
  return {
    id: it.id, episodes: it.episodes || 0, english: it.english || it.title || '', romaji: it.romaji || it.titleAlt || '',
    alts: (it.alts || []).slice(0, 12), pinSource: it.pinSource || null, pinUrl: it.pinUrl || null
  };
}
const animeDub = () => S.settings.stream.animeLang === 'dub';

/** What the player line under the title says about where the video comes from. */
function sourceLine(src) {
  if (!src) return '';
  let t = 'Source: ' + (src.server || 'unknown');
  if (src.kind === 'file') return 'Playing the downloaded file';
  if (src.note) t += '  ·  ' + src.note;
  if (src.skipped && src.skipped.length) t += '  ·  skipped: ' + src.skipped.join('; ');
  if (src.failed && src.failed.length) t += '  ·  failed: ' + src.failed.join(', ');
  return t;
}
