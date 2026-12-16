'use strict';
/*
 * "Prove you are human" pages (Cloudflare and similar). A real browser window opens on the site; the person completes the check;
 * the window closes by itself and the pass (cookies) is kept in its own saved profile, so the check is asked rarely.
 * Requests to that site afterwards go through the same browser engine and cookies (see net.js).
 */
const MARKERS = /just a moment|attention required|checking your browser|ddos-guard|verify you are human|verifying you are human|performing security verification|enable javascript and cookies|challenge-platform/i;

function create({ BrowserWindow, session, parent }) {
  const ses = session.fromPartition('persist:site-check');
  // look like the normal browser this engine is: drop the "Electron" and app-name parts of the identity
  ses.setUserAgent(ses.getUserAgent().replace(/\s*Electron\/\S+/, '').replace(/\s*fountain[-\w]*\/\S+/i, ''));
  const running = new Map();

  const fetchBrowser = (url, init) => ses.fetch(url, init);

  async function hasCookies(url) {
    try { return (await ses.cookies.get({ url })).length > 0; } catch (e) { return false; }
  }

  async function passed(url) {
    try {
      const r = await ses.fetch(url, { credentials: 'include' });
      const t = await r.text();
      return r.ok || !(r.status === 403 || r.status === 503 || r.status === 429) || (!MARKERS.test(t.slice(0, 6000)) && r.status < 500);
    } catch (e) { return false; }
  }

  function solve(url) {
    const origin = new URL(url).origin;
    if (running.has(origin)) return running.get(origin);
    const p = new Promise((resolve, reject) => {
      const win = new BrowserWindow({
        width: 560, height: 720, parent: parent && parent() || undefined, modal: false, autoHideMenuBar: true, show: true,
        title: 'Verify you are human, then this window closes by itself',
        webPreferences: { session: ses, nodeIntegration: false, contextIsolation: true, sandbox: true }
      });
      let done = false, timer = null, checking = false;
      const finish = (err) => {
        if (done) return;
        done = true; clearInterval(timer);
        if (!win.isDestroyed()) win.destroy();
        err ? reject(err) : resolve(true);
      };
      win.on('closed', () => finish(new Error('The verification window was closed before the check was finished')));
      win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
      win.loadURL(origin + '/').catch(() => {});
      timer = setInterval(async () => {
        if (done || checking || win.isDestroyed()) return;
        checking = true;
        try {
          const text = await win.webContents.executeJavaScript('document.title + " " + (document.body ? document.body.innerText.slice(0, 600) : "")');
          if (!MARKERS.test(text) && await passed(url)) finish(null);
        } catch (e) { /* page is loading */ }
        checking = false;
      }, 1500);
      setTimeout(() => finish(new Error('The verification took too long')), 4 * 60 * 1000);
    }).finally(() => running.delete(origin));
    running.set(origin, p);
    return p;
  }

  return { solve, fetch: fetchBrowser, hasCookies, session: ses };
}

module.exports = { create, MARKERS };
