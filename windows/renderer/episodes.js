'use strict';
/* New episodes: while the app is open, look at the titles in your list now and then, tell you about new ones,
   and (if you asked) download them. */

let epCheckBusy = false;
async function checkNewEpisodes(manual) {
  if (epCheckBusy) return;
  const d = S.settings.dl;
  if (!manual && d.notifyNew === false && !d.autoNew) return;
  epCheckBusy = true;
  try {
    const seen = S.eps = S.eps || {};
    const items = Object.values(S.list).filter((x) => x.type !== 'movie' && !x.pinSource && !isPriv(x));
    for (const h of S.hist) if (h.type !== 'movie' && !h.pinSource && !isPriv(h) && !items.find((x) => keyOf(x) === keyOf(h))) items.push(h);
    let found = 0;
    for (const x of items.slice(0, 60)) {
      let full, latest;
      try {
        if (x.type === 'anime') {
          full = await animeById(x.id);
          latest = full.next ? full.next.episode - 1 : (full.episodes || 0);
        } else {
          full = await tvDetail(x.id);
          latest = full.last ? full.last.season * 1000 + full.last.episode : 0;
        }
      } catch (e) { continue; }
      const k = keyOf(x);
      const before = seen[k];
      seen[k] = latest;
      if (before == null || latest <= before || latest <= 0) continue;
      found++;
      const label = x.type === 'anime' ? 'Episode ' + latest : 'S' + full.last.season + ' E' + full.last.episode;
      if (d.notifyNew !== false) window.fh.notify(x.title, 'New episode: ' + label);
      const started = S.hist.find((h) => keyOf(h) === k);
      if (d.autoNew && started) {
        const s = x.type === 'anime' ? 1 : full.last.season, e = x.type === 'anime' ? latest : full.last.episode;
        if (!dlFor(x, s, e)) { try { await startDownload(full, s, e, label, d.quality === 'ask' ? 'best' : undefined); } catch (err) { /* later */ } }
      }
    }
    save();
    if (manual) toast(found ? found + ' title' + (found === 1 ? ' has' : 's have') + ' new episodes' : 'No new episodes');
  } finally { epCheckBusy = false; }
}
