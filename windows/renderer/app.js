'use strict';
/* Start-up: load data, wire the sidebar, back button, search and downloads. */

(async function boot() {
  loadState();
  applyTheme();

  let info = { version: '' };
  try { info = await window.fh.info(); } catch (e) { /* ignore */ }
  $('#verLine').textContent = 'Version ' + info.version;

  $$('#side .nav').forEach((b) => { b.onclick = () => { const cur = stack[stack.length - 1]; if (cur && cur.name === b.dataset.go && stack.length === 1) return; root(b.dataset.go); }; });
  $('#backBtn').onclick = back;
  document.addEventListener('keydown', (e) => {
    if (e.altKey && e.key === 'ArrowLeft' && $('#player').hidden) { e.preventDefault(); back(); }
  });
  $('#searchForm').onsubmit = (e) => {
    e.preventDefault();
    const q = $('#q').value.trim();
    if (q) go('search', { q });
  };

  try {
    const list = await window.fh.dl.list();
    (list || []).forEach((d) => DL.set(d.key, d));
  } catch (e) { /* ignore */ }
  window.fh.dl.onUpdate((d) => {
    if (d.removed) DL.delete(d.key); else DL.set(d.key, d);
    updateDlBadge();
    refreshDownloadsPage();
  });
  updateDlBadge();

  root(S.settings.general.startTab || 'home');
  window.fh.onToast((m) => toast(m, 6000));
  setTimeout(() => checkNewEpisodes(false), 20000);
  setInterval(() => checkNewEpisodes(false), 3 * 3600 * 1000);

  // a new version?
  try {
    const r = await window.fh.checkUpdate();
    if (r && r.ok && newer(r.tag, info.version)) {
      const b = $('#updateBanner');
      b.hidden = false;
      b.innerHTML = 'Version ' + esc(r.tag) + ' is available · <a href="#">Update now</a>';
      b.querySelector('a').onclick = (e) => { e.preventDefault(); startUpdate(r); };
      if (S.settings.notify.updates !== false && S.settings.notify.skipTag !== r.tag) {
        const notes = String(r.notes || '').trim().slice(0, 700);
        const i = await choose('Version ' + r.tag.replace(/^v/i, '') + ' is available', ['Update now', 'Later', 'Skip this version'], 'You have ' + info.version + '.' + (notes ? '\n\n' + notes : ''));
        if (i === 0) startUpdate(r);
        else if (i === 2) { S.settings.notify.skipTag = r.tag; save(); }
      }
    }
  } catch (e) { /* offline */ }
})();
