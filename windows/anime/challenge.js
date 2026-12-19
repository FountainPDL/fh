'use strict';
/*
 * "Prove you are human" pages (Cloudflare and similar). One real browser window opens on the site; the person completes the
 * check; the window closes by itself and the pass (cookies) is kept in its own saved profile, so the check is asked rarely.
 * Requests to that site afterwards go through the same browser engine and cookies (see net.js).
 *
 * Rules that keep it from looping:
 *  - one window per site at a time, however many requests are waiting on it;
 *  - closing the window is a "no": for 90 seconds nothing opens it again, the waiting requests just fail;
 *  - the check counts as passed when the site's pass cookie appears, or the page stops looking like a check three times running;
 *  - the window uses the identity of a normal browser (no "Electron" in it) and reloads itself if the page fails to load.
 */
const MARKERS = /just a moment|attention required|checking your browser|ddos-guard|verify you are human|verifying you are human|performing security verification|enable javascript and cookies|challenge-platform/i;
const COOLDOWN_MS = 90 * 1000;

function create({ BrowserWindow, session, parent, Menu }) {
  const ses = session.fromPartition('persist:site-check');
  const cleanUa = ses.getUserAgent().replace(/\s*Electron\/\S+/, '').replace(/\s*fountain[-\w]*\/\S+/i, '');
  ses.setUserAgent(cleanUa);
  const running = new Map();
  const cancelledAt = new Map();

  const fetchBrowser = (url, init) => ses.fetch(url, init);

  async function hasCookies(url) {
    try { return (await ses.cookies.get({ url })).length > 0; } catch (e) { return false; }
  }

  async function hasPassCookie(origin) {
    try { return (await ses.cookies.get({ url: origin })).some((c) => /^cf_clearance$|^__ddg\d*_?$|^ddg_/i.test(c.name)); } catch (e) { return false; }
  }

  function solve(url) {
    const origin = new URL(url).origin;
    if (running.has(origin)) return running.get(origin);
    const since = cancelledAt.get(origin) || 0;
    if (Date.now() - since < COOLDOWN_MS) return Promise.reject(new Error('The verification was cancelled. Try again in a minute.'));
    const p = new Promise((resolve, reject) => {
      const win = new BrowserWindow({
        width: 600, height: 760, parent: parent && parent() || undefined, modal: false, autoHideMenuBar: false, show: true,
        title: 'Verify you are human. This window closes by itself.',
        webPreferences: { session: ses, nodeIntegration: false, contextIsolation: true, sandbox: true }
      });
      win.webContents.setUserAgent(cleanUa);
      if (Menu) {
        win.setMenu(Menu.buildFromTemplate([
          { label: 'Reload', accelerator: 'CmdOrCtrl+R', click: () => { try { win.webContents.reloadIgnoringCache(); } catch (e) { /* ignore */ } } },
          { label: 'Cancel', click: () => { if (!win.isDestroyed()) win.close(); } }
        ]));
      }
      let done = false, timer = null, checking = false, clean = 0, loadFails = 0;
      const finish = (err, cancelled) => {
        if (done) return;
        done = true; clearInterval(timer);
        if (cancelled) cancelledAt.set(origin, Date.now());
        if (!win.isDestroyed()) win.destroy();
        err ? reject(err) : resolve(true);
      };
      win.on('closed', () => finish(new Error('The verification window was closed before the check was finished'), true));
      win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
      win.webContents.on('page-title-updated', (e) => e.preventDefault());
      win.webContents.on('did-fail-load', (e, code, desc, u, isMain) => {
        if (!isMain || code === -3 || done || win.isDestroyed()) return;       // -3 = replaced by another load
        if (++loadFails <= 4) setTimeout(() => { if (!done && !win.isDestroyed()) win.loadURL(origin + '/').catch(() => {}); }, 1500 * loadFails);
      });
      win.loadURL(origin + '/').catch(() => {});
      timer = setInterval(async () => {
        if (done || checking || win.isDestroyed()) return;
        checking = true;
        try {
          if (await hasPassCookie(origin)) { setTimeout(() => finish(null), 600); clearInterval(timer); checking = false; return; }
          const text = await win.webContents.executeJavaScript('document.title + " " + (document.body ? document.body.innerText.slice(0, 600) : "")');
          if (text && text.trim() && !MARKERS.test(text)) { if (++clean >= 3) finish(null); } else clean = 0;
        } catch (e) { clean = 0; /* page is loading */ }
        checking = false;
      }, 1200);
      setTimeout(() => finish(new Error('The verification took too long'), true), 4 * 60 * 1000);
    }).finally(() => running.delete(origin));
    running.set(origin, p);
    return p;
  }

  return { solve, fetch: fetchBrowser, hasCookies, session: ses };
}

module.exports = { create, MARKERS };
