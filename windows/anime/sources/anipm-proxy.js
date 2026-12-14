'use strict';
/*
 * Loopback helper for ani.pm streams (port of AniPmProxy). The player asks 127.0.0.1, this fetches the real address
 * with the headers the site wants (Referer ani.pm, Origin embed.settlar.io), rewrites playlists so every segment and
 * key goes back through here, and turns subtitle playlists into one plain WebVTT file.
 */
const http = require('http');
const { Readable } = require('stream');
const net = require('../net');

const URI_ATTR = /URI="(.*?)"/;
let instance = null;

function absUrl(parent, ref) {
  if (/^https?:\/\//.test(ref)) return ref;
  try { return new URL(ref, parent).toString(); } catch (e) { return ref; }
}

class AniPmProxy {
  constructor(server, port) { this.server = server; this.port = port; }
  proxyUrl(url) { return 'http://127.0.0.1:' + this.port + '/proxy?url=' + encodeURIComponent(url); }
  /** Ends in .m3u8 so the player knows it is an HLS playlist (it decides by the address). */
  manifestUrl(url) { return 'http://127.0.0.1:' + this.port + '/proxy.m3u8?url=' + encodeURIComponent(url); }
  subtitleUrl(url) { return 'http://127.0.0.1:' + this.port + '/subtitle.vtt?url=' + encodeURIComponent(url); }

  upstreamHeaders(extra) {
    return Object.assign({ 'User-Agent': net.UA, Referer: 'https://ani.pm/', Origin: 'https://embed.settlar.io' }, extra || {});
  }

  async fetchText(url) {
    const r = await fetch(url, { headers: this.upstreamHeaders(), redirect: 'follow', signal: AbortSignal.timeout(30000) });
    if (!r.ok) throw new Error('Upstream ' + r.status);
    return r.text();
  }

  rewrite(text, parent) {
    let sb = '';
    for (const raw of text.split('\n')) {
      let line = raw.trim();
      if (!line) { sb += '\n'; continue; }
      if (line.startsWith('#')) {
        const m = URI_ATTR.exec(line);
        if (m) line = line.substring(0, m.index) + 'URI="' + this.proxyUrl(absUrl(parent, m[1])) + '"' + line.substring(m.index + m[0].length);
        sb += line + '\n';
      } else sb += this.proxyUrl(absUrl(parent, line)) + '\n';
    }
    return sb;
  }

  async subtitle(url) {
    const text = await this.fetchText(url);
    if (!text.startsWith('#EXTM3U')) return text.trim() ? text : 'WEBVTT\n\n';
    let all = '';
    for (const raw of text.split('\n')) {
      const l = raw.trim();
      if (!l || l.startsWith('#')) continue;
      try { const part = await this.fetchText(absUrl(url, l)); if (part.trim()) all += part + '\n\n'; } catch (e) { /* skip */ }
    }
    return all || 'WEBVTT\n\n';
  }

  async handle(req, res) {
    const cors = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': 'Range', 'Access-Control-Expose-Headers': 'Content-Range, Content-Length, Accept-Ranges' };
    const reply = (code, type, body) => {
      const b = Buffer.from(body, 'utf8');
      res.writeHead(code, Object.assign({ 'Content-Type': type, 'Content-Length': b.length, Connection: 'close' }, cors));
      res.end(b);
    };
    try {
      if (req.method === 'OPTIONS') { res.writeHead(204, Object.assign({ 'Access-Control-Allow-Methods': 'GET, HEAD, OPTIONS' }, cors)); res.end(); return; }
      const u = new URL(req.url, 'http://127.0.0.1');
      const url = u.searchParams.get('url');
      if (!url) return reply(400, 'text/plain', 'Missing url');
      if (!url.startsWith('https://')) return reply(400, 'text/plain', 'Bad url');
      if (u.pathname.startsWith('/subtitle')) return reply(200, 'text/vtt; charset=utf-8', await this.subtitle(url));

      const headers = this.upstreamHeaders(req.headers.range ? { Range: req.headers.range } : null);
      const ac = new AbortController();
      res.on('close', () => ac.abort());
      const r = await fetch(url, { headers, redirect: 'follow', signal: ac.signal });
      if (!r.ok) { await r.arrayBuffer().catch(() => {}); return reply(r.status, 'text/plain', 'Upstream ' + r.status); }
      const type = r.headers.get('content-type') || '';
      let path = '';
      try { path = new URL(url).pathname.toLowerCase(); } catch (e) { /* keep empty */ }
      if (path.endsWith('.m3u8') || type.toLowerCase().includes('mpegurl')) {
        return reply(200, 'application/vnd.apple.mpegurl', this.rewrite(await r.text(), url));
      }
      const h = Object.assign({ 'Content-Type': type || 'application/octet-stream', Connection: 'close' }, cors);
      const len = r.headers.get('content-length');
      if (len && !r.headers.get('content-encoding')) h['Content-Length'] = len;
      const cr = r.headers.get('content-range'); if (cr) h['Content-Range'] = cr;
      const ar = r.headers.get('accept-ranges'); if (ar) h['Accept-Ranges'] = ar;
      res.writeHead(r.status, h);
      if (!r.body) { res.end(); return; }
      const src = Readable.fromWeb(r.body);
      src.on('error', () => res.destroy());
      src.pipe(res);
    } catch (e) {
      if (res.headersSent) { res.destroy(); return; }
      try { reply(502, 'text/plain', 'Proxy error'); } catch (e2) { /* gone */ }
    }
  }
}

/** The shared proxy, started on first use (127.0.0.1, ephemeral port). */
function get() {
  if (!instance) {
    instance = new Promise((resolve, reject) => {
      const server = http.createServer();
      const px = new AniPmProxy(server, 0);
      server.on('request', (req, res) => { px.handle(req, res); });
      server.once('error', (e) => { instance = null; reject(e); });
      server.listen(0, '127.0.0.1', () => { px.port = server.address().port; server.unref(); resolve(px); });
    });
  }
  return instance;
}

module.exports = { get, AniPmProxy };
