'use strict';
/**
 * Fetch/download engine — faithful port of the Android app's MainActivity.java
 * logic (same sources and limits):
 *  - TikTok: tikwm api (hd=1) clean HD without watermark
 *  - X: cdn.syndication.twimg.com tweet-result, native mp4 variants
 *  - YouTube: InnerTube VISIONOS (+ANDROID_VR fallback) with visitorData,
 *    adaptive formats up to 2160p, audio+video merged locally with ffmpeg
 *  - Instagram: oEmbed metadata + Cobalt community instances
 * No new untested extraction paths.
 */
const fs = require('fs');
const path = require('path');
const https = require('https');
const http = require('http');
const { spawn } = require('child_process');

const UA_MOBILE = 'Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
const COBALT_INSTANCES = [
  'https://rue-cobalt.xenon.zone',
  'https://cobaltapi.cjs.nz',
  'https://api.cobalt.liubquanti.click',
];

// kind: 0 direct video, 1 mux video+audio, 2 audio direct,
//       3 audio extract from video, 4 cobalt audio,
//       5 HLS (fMP4 video playlist + separate audio playlist, ffmpeg -c copy)
function quality(label, detail, url, ext, kind, extra) {
  return Object.assign({ label, detail: detail || '', url, ext, kind, size: -1, audioUrl: null }, extra || {});
}

function extractUrl(t) {
  const m = /https?:\/\/[^\s]+/.exec(t || '');
  return m ? m[0].replace(/[)\]}>"']+$/, '') : null;
}
function detectPlatform(u) {
  if (!u) return null;
  const s = u.toLowerCase();
  if (s.includes('tiktok.com')) return 'TikTok';
  if (s.includes('instagram.com')) return 'Instagram';
  if (s.includes('x.com/') || s.includes('twitter.com')) return 'X';
  if (s.includes('youtube.com') || s.includes('youtu.be')) return 'YouTube';
  return null;
}
function friendly(e) {
  const m = (e && e.message) || String(e);
  if (m === 'CANCELLED') return 'أُلغيت العملية.';
  if (m.includes('401') || m.includes('403')) return 'المنصة رفضت الوصول. غالبًا المحتوى خاص أو يحتاج تسجيل دخول، أو صار حد مؤقت. جرّب بعد شوي.';
  if (m.includes('404')) return 'الرابط غير موجود أو المقطع محذوف.';
  if (/timeout|timed out|ETIMEDOUT|ECONNRESET|ENOTFOUND|EAI_AGAIN/i.test(m)) return 'انقطع الاتصال أو انتهت مهلته. تحقق من النت وجرّب مرة ثانية.';
  return m;
}
function safeName(s) {
  const r = String(s || '').replace(/[\\/:*?"<>|\n\r\t]/g, ' ').replace(/\s+/g, ' ').trim();
  return r || 'video';
}
function fmtSize(b) {
  if (b == null || b < 0) return '';
  if (b < 1024) return b + ' B';
  if (b < 1024 * 1024) return Math.round(b / 1024) + ' KB';
  if (b < 1024 * 1024 * 1024) return (b / 1048576).toFixed(1) + ' MB';
  return (b / 1073741824).toFixed(2) + ' GB';
}

// ---------- HTTP (redirects, timeouts like the Android client) ----------
function request(url, opts, redirects) {
  opts = opts || {}; redirects = redirects == null ? 8 : redirects;
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch (e) { reject(new Error('رابط غير صالح')); return; }
    const lib = u.protocol === 'http:' ? http : https;
    const headers = Object.assign({
      'User-Agent': UA_MOBILE,
      'Accept-Language': 'ar,en;q=0.8',
    }, opts.headers || {});
    const req = lib.request(u, { method: opts.method || 'GET', headers, signal: opts.signal }, (res) => {
      const code = res.statusCode;
      if ([301, 302, 303, 307, 308].includes(code) && res.headers.location && redirects > 0 && !opts.noRedirect) {
        res.resume();
        const next = new URL(res.headers.location, u).toString();
        const nextOpts = Object.assign({}, opts);
        if (code === 303 || ((code === 301 || code === 302) && (opts.method || 'GET') === 'POST')) {
          nextOpts.method = 'GET'; nextOpts.body = null;
        }
        resolve(request(next, nextOpts, redirects - 1));
        return;
      }
      resolve({ res, code, finalUrl: u.toString() });
    });
    req.setTimeout(opts.timeout || 60000, () => { req.destroy(); reject(new Error('timeout')); });
    // Hard overall deadline for small API calls: socket-inactivity timeout
    // alone lets a slow-drip Cloudflare challenge hang a fetch for minutes
    // (verified 2026-12-23: api.fxtwitter >96s despite a 15s timeout).
    // Downloads must NOT set hardTimeout; they keep inactivity timeouts.
    if (opts.hardTimeout) {
      // Absolute deadline across redirects, not per-hop.
      if (!opts._hardDeadline) opts._hardDeadline = Date.now() + opts.hardTimeout;
      const remaining = Math.max(1, opts._hardDeadline - Date.now());
      const hard = setTimeout(() => { req.destroy(); reject(new Error('timeout')); }, remaining);
      req.on('response', (res) => { res.on('end', () => clearTimeout(hard)); res.on('close', () => clearTimeout(hard)); });
      req.on('error', () => clearTimeout(hard));
    }
    req.on('error', (e) => {
      if (opts.signal && opts.signal.aborted) reject(new Error('CANCELLED'));
      else reject(e);
    });
    if (opts.body) req.write(opts.body);
    req.end();
  });
}
async function httpText(url, opts) {
  const { res, code } = await request(url, opts);
  const chunks = [];
  for await (const c of res) chunks.push(c);
  const body = Buffer.concat(chunks).toString('utf8');
  if (code >= 400) throw new Error('HTTP ' + code + (opts && opts.method === 'POST' ? ' ' + body.slice(0, 160) : ''));
  return body;
}
async function httpJson(url, opts) { return JSON.parse(await httpText(url, opts)); }
function httpPostJson(url, obj, headers) {
  return httpText(url, {
    method: 'POST',
    body: JSON.stringify(obj),
    headers: Object.assign({ 'Content-Type': 'application/json' }, headers || {}),
  });
}
async function headSize(url) {
  try {
    const { res, code } = await request(url, { method: 'HEAD', timeout: 20000 });
    res.resume();
    const len = parseInt(res.headers['content-length'] || '-1', 10);
    return code < 400 && len > 0 ? len : -1;
  } catch (e) { return -1; }
}
async function resolveRedirect(url) {
  try {
    const { res, code } = await request(url, { noRedirect: true, timeout: 20000 });
    res.resume();
    const loc = res.headers.location;
    if ([301, 302, 303, 307, 308].includes(code) && loc) {
      return resolveRedirect(new URL(loc, url).toString());
    }
  } catch (e) { /* keep original, like Android */ }
  return url;
}

/** Stream a URL to a file with progress + cancellation. */
async function downloadToFile(url, dest, onProgress, signal) {
  const { res, code } = await request(url, { signal, timeout: 120000 });
  if (code >= 400) { res.resume(); throw new Error('HTTP ' + code + ' من مصدر الملف'); }
  const total = parseInt(res.headers['content-length'] || '-1', 10);
  let done = 0, last = 0;
  const out = fs.createWriteStream(dest);
  try {
    for await (const chunk of res) {
      if (signal && signal.aborted) throw new Error('CANCELLED');
      if (!out.write(chunk)) await new Promise((r) => out.once('drain', r));
      done += chunk.length;
      if (onProgress && done - last > 262144) { last = done; onProgress(done, total); }
    }
  } catch (e) {
    out.destroy();
    try { fs.unlinkSync(dest); } catch (_) {}
    if (signal && signal.aborted) throw new Error('CANCELLED');
    throw e;
  }
  await new Promise((resolve, reject) => { out.end(resolve); out.on('error', reject); });
  if (onProgress) onProgress(done, total);
  if (done === 0) { try { fs.unlinkSync(dest); } catch (_) {} throw new Error('وصل ملف فاضي من المصدر'); }
  return done;
}


// Download an HLS media playlist (fMP4: EXT-X-MAP init + .m4s segments)
// into one concatenated file, in order, with byte progress + cancellation.
async function downloadHlsToFile(playlistUrl, dest, onProgress, signal) {
  const text = await httpText(playlistUrl, { signal });
  const parts = [];
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.trim();
    if (line.startsWith('#EXT-X-MAP:')) {
      const a = hlsAttrs(line.slice('#EXT-X-MAP:'.length));
      if (a.URI) parts.push(new URL(a.URI, playlistUrl).toString());
    } else if (line && !line.startsWith('#')) {
      parts.push(new URL(line, playlistUrl).toString());
    }
  }
  if (!parts.length) throw new Error('قائمة HLS فاضية من X');
  const out = fs.createWriteStream(dest);
  let done = 0, finished = 0;
  const fetchPart = async (u) => {
    let lastErr = null;
    for (let attempt = 0; attempt < 4; attempt++) {
      if (signal && signal.aborted) throw new Error('CANCELLED');
      try {
        const { res, code } = await request(u, { signal, timeout: 180000 });
        if (code >= 400) { res.resume(); throw new Error('HTTP ' + code + ' من مقطع HLS'); }
        const chunks = [];
        for await (const c of res) chunks.push(c);
        const buf = Buffer.concat(chunks);
        if (!buf.length) throw new Error('مقطع HLS فاضي');
        return buf;
      } catch (e) {
        if (signal && signal.aborted) throw new Error('CANCELLED');
        lastErr = e;
        await new Promise((r) => setTimeout(r, 1000 * (attempt + 1)));
      }
    }
    throw lastErr;
  };
  try {
    const CONC = 4;
    for (let i = 0; i < parts.length; i += CONC) {
      if (signal && signal.aborted) throw new Error('CANCELLED');
      const bufs = await Promise.all(parts.slice(i, i + CONC).map(fetchPart));
      for (const b of bufs) {
        if (!out.write(b)) await new Promise((r) => out.once('drain', r));
        done += b.length; finished++;
        if (onProgress) onProgress(done, Math.round(done * parts.length / finished));
      }
    }
  } catch (e) {
    out.destroy();
    try { fs.unlinkSync(dest); } catch (_) {}
    if (signal && signal.aborted) throw new Error('CANCELLED');
    throw e;
  }
  await new Promise((resolve, reject) => { out.end(resolve); out.on('error', reject); });
  if (done === 0) { try { fs.unlinkSync(dest); } catch (_) {} throw new Error('وصل بث HLS فاضي من X'); }
  return done;
}

// ---------- TikTok (tikwm: clean HD without watermark) ----------
async function fetchTikTok(url) {
  const resolved = await resolveRedirect(url);
  const api = 'https://www.tikwm.com/api/?hd=1&url=' + encodeURIComponent(resolved);
  const j = await httpJson(api, { timeout: 30000, hardTimeout: 30000 });
  if (j.code !== 0) throw new Error('تيك توك: ' + (j.msg || 'تعذر جلب المقطع، يمكن خاص أو محذوف'));
  const d = j.data || {};
  const info = {
    platform: 'TikTok', sourceUrl: url, title: d.title || '',
    thumb: d.cover || null, durationSec: d.duration != null ? d.duration : -1,
    qualities: [], audio: null,
    note: 'النسخة النظيفة من مصدر تيك توك نفسه، بدون علامة مائية.',
  };
  const hd = d.hdplay || '', play = d.play || '';
  if (hd) info.qualities.push(quality('HD نظيف بدون علامة مائية', 'أعلى نسخة', hd, 'mp4', 0, { size: d.hd_size != null ? d.hd_size : -1 }));
  if (play && play !== hd) info.qualities.push(quality('نسخة عادية بدون علامة مائية', '', play, 'mp4', 0, { size: d.size != null ? d.size : -1 }));
  if (d.music) info.audio = quality('الصوت', '', d.music, 'mp3', 2);
  return info;
}

// ---------- X (syndication, then fxTwitter, then vxTwitter fallbacks) ----------
// Syndication started returning 403 for public posts (verified 2026-12-19),
// so fxTwitter (full mp4 variant list) and vxTwitter back it up.
function xToken(id) {
  return ((Number(id) / 1e15) * Math.PI).toString(36).replace(/0+|\./g, '');
}
function xLabel(h, vidIndex) {
  return (h >= 2160 ? '4K' : h >= 1440 ? '1440p' : h >= 1080 ? '1080p' : h >= 720 ? '720p' : h >= 480 ? '480p' : h > 0 ? h + 'p' : 'فيديو')
    + (vidIndex > 1 ? ' · فيديو ' + vidIndex : '');
}
function xQuality(vurl, bitrate, durationSec, vidIndex) {
  const dm = /\/(\d+)x(\d+)\//.exec(vurl || '');
  const dim = dm ? dm[1] + '×' + dm[2] : '';
  const h = dm ? Math.min(parseInt(dm[1], 10), parseInt(dm[2], 10)) : 0;
  const q = quality(xLabel(h, vidIndex), dim, vurl, 'mp4', 0, { height: h });
  if (bitrate > 0 && durationSec > 0) q.size = Math.floor(bitrate / 8) * durationSec;
  return q;
}
// ---------- X HLS discovery ----------
// X stores some clips (Premium uploads) only as HLS above the mp4 ladder:
// mp4 variants cap at 720p while the master playlist may carry a real
// 1080p fMP4 variant + separate audio. Parse the master and surface that
// variant (kind=5) only when it truly beats the best mp4 of the same video.
function hlsAttrs(s) {
  const o = {}; const re = /([A-Z0-9-]+)=("[^"]*"|[^,]*)/g; let m;
  while ((m = re.exec(s))) o[m[1]] = m[2].replace(/^"|"$/g, '');
  return o;
}
function parseHlsMaster(text, baseUrl) {
  const streams = [], audios = [];
  const lines = String(text || '').split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (line.startsWith('#EXT-X-MEDIA:')) {
      const a = hlsAttrs(line.slice('#EXT-X-MEDIA:'.length));
      if (a.TYPE === 'AUDIO' && a.URI) {
        const bm = /(\d{4,})/.exec(a['GROUP-ID'] || '') || /\/(\d{4,})\//.exec(a.URI);
        audios.push({ group: a['GROUP-ID'] || '', bitrate: bm ? parseInt(bm[1], 10) : 0,
          url: new URL(a.URI, baseUrl).toString() });
      }
    } else if (line.startsWith('#EXT-X-STREAM-INF:')) {
      const a = hlsAttrs(line.slice('#EXT-X-STREAM-INF:'.length));
      let uri = '';
      for (let k = i + 1; k < lines.length; k++) {
        const t = lines[k].trim();
        if (!t) continue;
        if (!t.startsWith('#')) uri = t;
        break;
      }
      if (!uri) continue;
      const rm = /(\d+)x(\d+)/.exec(a.RESOLUTION || '');
      const w = rm ? parseInt(rm[1], 10) : 0, h = rm ? parseInt(rm[2], 10) : 0;
      streams.push({ width: w, height: h, short: Math.min(w, h),
        bandwidth: parseInt(a['AVERAGE-BANDWIDTH'] || a.BANDWIDTH || '0', 10) || 0,
        audioGroup: a.AUDIO || '', url: new URL(uri, baseUrl).toString() });
    }
  }
  return { streams, audios };
}
async function xHlsQuality(masterUrl, maxMp4Short, durationSec, vidIndex) {
  try {
    const { streams, audios } = parseHlsMaster(await httpText(masterUrl, { timeout: 10000, hardTimeout: 10000 }), masterUrl);
    if (!streams.length) return null;
    streams.sort((a, b) => b.short - a.short || b.bandwidth - a.bandwidth);
    const best = streams[0];
    if (!best.short || best.short <= maxMp4Short) return null;
    audios.sort((a, b) => b.bitrate - a.bitrate);
    const q = quality(xLabel(best.short, vidIndex),
      best.width + '×' + best.height + ' · HLS', best.url, 'mp4', 5,
      { audioUrl: audios.length ? audios[0].url : null, height: best.short });
    if (best.bandwidth > 0 && durationSec > 0)
      q.size = Math.round(best.bandwidth / 8 * durationSec);
    return q;
  } catch (e) { return null; } // HLS is a bonus path; mp4 ladder still works
}
function xSort(qs) { qs.sort((a, b) => (b.height || 0) - (a.height || 0) || b.size - a.size); }
// Honest note when the upload source is bigger than anything X stored:
// e.g. a 2560x1440 source that X only keeps at 1280x720 — say so plainly
// instead of implying a 1440p copy exists somewhere.
function xSourceNote(info, srcW, srcH, qs) {
  if (!srcW || !srcH || !qs.length) return;
  const best = qs[0];
  if (Math.min(srcW, srcH) <= (best.height || 0)) return;
  const dim = (best.detail || '').split(' ')[0];
  info.note = 'مصدر المقطع ' + srcW + '×' + srcH + '، لكن X خزّنه بحد أقصى '
    + (dim || best.label) + ' (' + best.label + ') — المعروض أعلى نسخة عند X فعليًا، '
    + 'ولا توجد نسخة ' + Math.min(srcW, srcH) + 'p عند X لهذا المقطع.';
}
function xFinish(info) {
  if (info.qualities.length) {
    const mp4s = info.qualities.filter((q) => q.kind === 0);
    if (mp4s.length) {
      info.audio = quality('الصوت', 'استخراج من المقطع', mp4s[mp4s.length - 1].url, 'm4a', 3);
    } else if (info.qualities[0].kind === 5 && info.qualities[0].audioUrl) {
      info.audio = quality('الصوت', 'من بث HLS', info.qualities[0].url, 'm4a', 5,
        { audioUrl: info.qualities[0].audioUrl });
    }
  }
  return info;
}
async function fetchXSyndication(id, url) {
  const api = 'https://cdn.syndication.twimg.com/tweet-result?id=' + id + '&lang=ar&token=' + xToken(id);
  const j = await httpJson(api, { timeout: 8000, hardTimeout: 8000 });
  const info = { platform: 'X', sourceUrl: url, title: j.text || '', thumb: null, durationSec: -1, qualities: [], audio: null, note: null };
  const media = j.mediaDetails;
  if (!media) throw new Error('المنشور ما فيه فيديو');
  let vidIndex = 0;
  for (const md of media) {
    const vi = md.video_info;
    if (!vi) continue;
    vidIndex++;
    if (!info.thumb) info.thumb = md.media_url_https || null;
    if (info.durationSec < 0 && vi.duration_millis != null) info.durationSec = Math.floor(vi.duration_millis / 1000);
    const qs = []; const masters = [];
    for (const v of vi.variants || []) {
      if (v.content_type === 'video/mp4') qs.push(xQuality(v.url, v.bitrate || 0, info.durationSec, vidIndex));
      else if (v.content_type === 'application/x-mpegURL' && v.url) masters.push(v.url);
    }
    const maxMp4 = qs.reduce((mx, q) => Math.max(mx, q.height || 0), 0);
    for (const master of masters) {
      const hq = await xHlsQuality(master, maxMp4, info.durationSec, vidIndex);
      if (hq) qs.push(hq);
    }
    xSort(qs);
    const oi = md.original_info || {};
    xSourceNote(info, oi.width || md.width, oi.height || md.height, qs);
    info.qualities.push(...qs);
  }
  if (!info.qualities.length) throw new Error('المنشور ما فيه فيديو');
  return xFinish(info);
}
async function fetchXFx(user, id, url) {
  const j = await httpJson('https://api.fxtwitter.com/' + user + '/status/' + id, { timeout: 12000, hardTimeout: 12000 });
  const t = j && j.tweet;
  if (!t) throw new Error('fxTwitter: ' + ((j && j.message) || 'لا توجد بيانات'));
  const info = { platform: 'X', sourceUrl: url, title: t.text || '', thumb: null, durationSec: -1, qualities: [], audio: null, note: null };
  const vids = (t.media && (t.media.videos || (t.media.all || []).filter((m) => m.type === 'video'))) || [];
  let vidIndex = 0;
  for (const m of vids) {
    vidIndex++;
    if (!info.thumb) info.thumb = m.thumbnail_url || null;
    if (info.durationSec < 0 && m.duration) info.durationSec = Math.floor(m.duration);
    const qs = []; const masters = [];
    for (const f of m.formats || []) {
      if (!f.url) continue;
      if (f.container === 'mp4') qs.push(xQuality(f.url, f.bitrate || 0, info.durationSec, vidIndex));
      else if (f.container === 'm3u8' || f.url.includes('.m3u8')) masters.push(f.url);
    }
    for (const v of m.variants || []) {
      if (v.content_type === 'application/x-mpegURL' && v.url && !masters.includes(v.url))
        masters.push(v.url);
    }
    if (!qs.length && m.url && !m.url.includes('.m3u8'))
      qs.push(xQuality(m.url, 0, info.durationSec, vidIndex));
    const maxMp4 = qs.reduce((mx, q) => Math.max(mx, q.height || 0), 0);
    for (const master of masters) {
      const hq = await xHlsQuality(master, maxMp4, info.durationSec, vidIndex);
      if (hq) qs.push(hq);
    }
    xSort(qs);
    xSourceNote(info, m.width, m.height, qs);
    info.qualities.push(...qs);
  }
  if (!info.qualities.length) throw new Error('المنشور ما فيه فيديو');
  return xFinish(info);
}
async function fetchXVx(user, id, url) {
  const j = await httpJson('https://api.vxtwitter.com/' + user + '/status/' + id, { timeout: 8000, hardTimeout: 8000 });
  const info = { platform: 'X', sourceUrl: url, title: j.text || '', thumb: null, durationSec: -1, qualities: [], audio: null, note: null };
  let vidIndex = 0;
  for (const m of j.media_extended || []) {
    if (m.type !== 'video' && m.type !== 'gif') continue;
    vidIndex++;
    if (!info.thumb) info.thumb = m.thumbnail_url || null;
    if (info.durationSec < 0 && m.duration_millis) info.durationSec = Math.floor(m.duration_millis / 1000);
    if (m.url) info.qualities.push(xQuality(m.url, 0, info.durationSec, vidIndex));
  }
  if (!info.qualities.length) throw new Error('المنشور ما فيه فيديو');
  return xFinish(info);
}

// Last resort: the vx/fx embed pages. Their api.* hosts sometimes sit behind
// a Cloudflare challenge (verified 2026-12-23: api.fxtwitter/api.vxtwitter
// 403 from some networks while the post was public with a 1080p video), but
// the embed page served to link-preview bots still carries og:video with the
// best mp4 X stored. Needs a bot UA; a browser UA gets a redirect stub.
function metaContent(html, prop) {
  const re = new RegExp('<meta[^>]+(?:property|name)="' + prop.replace(/[:]/g, '\\:') +
    '"[^>]+content="([^"]*)"');
  const m = re.exec(html || '');
  return m ? m[1].replace(/&amp;/g, '&').replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>') : null;
}
async function fetchXEmbed(user, id, url) {
  let lastErr = null;
  for (const host of ['vxtwitter.com', 'fixupx.com']) {
    try {
      const html = await httpText('https://' + host + '/' + user + '/status/' + id,
        { timeout: 8000, hardTimeout: 8000, headers: { 'User-Agent': 'Twitterbot/1.0' } });
      const vurl = metaContent(html, 'og:video:secure_url') || metaContent(html, 'og:video');
      if (!vurl || !vurl.includes('.mp4')) throw new Error('المنشور ما فيه فيديو');
      const info = { platform: 'X', sourceUrl: url,
        title: metaContent(html, 'og:description') || '',
        thumb: metaContent(html, 'og:image'), durationSec: -1,
        qualities: [xQuality(vurl, 0, -1, 1)], audio: null, note: null };
      return xFinish(info);
    } catch (e) { lastErr = e; }
  }
  throw lastErr || new Error('المنشور ما فيه فيديو');
}
async function fetchX(url) {
  let target = url;
  let m = /([A-Za-z0-9_]{1,15})\/status(?:es)?\/(\d+)/.exec(target);
  if (!m) { // shortened / redirected link: resolve once and retry
    target = await resolveRedirect(url);
    m = /([A-Za-z0-9_]{1,15})\/status(?:es)?\/(\d+)/.exec(target);
  }
  if (!m) throw new Error('ما لقيت رقم المنشور في رابط X');
  const user = m[1], id = m[2];
  const errors = [];
  for (const [name, attempt] of [
    ['syndication', () => fetchXSyndication(id, url)],
    ['fxTwitter', () => fetchXFx(user, id, url)],
    ['embed', () => fetchXEmbed(user, id, url)],
    ['vxTwitter', () => fetchXVx(user, id, url)],
  ]) {
    const t0 = Date.now();
    try {
      const info = await attempt();
      if (process.env.SNATCH_DEBUG) console.error('[x]', name, 'ok', Date.now() - t0, 'ms');
      return info;
    } catch (e) {
      if (process.env.SNATCH_DEBUG) console.error('[x]', name, 'fail', Date.now() - t0, 'ms', e.message);
      errors.push(e.message || String(e));
    }
  }
  const joined = errors.join(' | ');
  if (/ما فيه فيديو/.test(joined)) throw new Error('المنشور ما فيه فيديو قابل للتحميل.');
  if (/404|not found|NOT_FOUND/i.test(joined)) throw new Error('منشور X غير موجود أو محذوف، أو الحساب محمي.');
  if (/429|rate/i.test(joined)) throw new Error('X حدّد الطلبات مؤقتًا. جرّب بعد شوي.');
  throw new Error('تعذر جلب منشور X من كل المسارات. افتح الرابط في X وتأكد إنه عام وفيه فيديو، وجرّب بعد شوي؛ وإذا نسختك قديمة حدّث التطبيق من الإعدادات.');
}

// ---------- YouTube (InnerTube VISIONOS + visitorData, mux locally) ----------
function codecRank(f) {
  const mime = f.mimeType || '';
  if (mime.includes('avc1')) return 0;
  if (mime.includes('av01')) return 1;
  return 2;
}
async function ytPlayer(vid, visitor, ua, androidVr) {
  const client = {}; const h = {};
  if (!androidVr) {
    Object.assign(client, {
      clientName: 'VISIONOS', clientVersion: '1.02', deviceMake: 'Apple',
      deviceModel: 'RealityDevice17,1', osName: 'visionOS', osVersion: '26.5.23O471',
    });
    h['User-Agent'] = ua;
    h['X-YouTube-Client-Name'] = '101';
    h['X-YouTube-Client-Version'] = '1.02';
  } else {
    Object.assign(client, {
      clientName: 'ANDROID_VR', clientVersion: '1.65.10', deviceMake: 'Oculus',
      deviceModel: 'Quest 3', androidSdkVersion: 32, osName: 'Android', osVersion: '12L',
    });
    h['User-Agent'] = 'com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip';
    h['X-YouTube-Client-Name'] = '28';
    h['X-YouTube-Client-Version'] = '1.65.10';
  }
  client.hl = 'ar'; client.gl = 'SA';
  if (visitor) { client.visitorData = visitor; h['X-Goog-Visitor-Id'] = visitor; }
  h.Origin = 'https://www.youtube.com';
  const resp = await httpPostJson('https://www.youtube.com/youtubei/v1/player?prettyPrint=false',
    { videoId: vid, context: { client } }, h);
  return JSON.parse(resp);
}
async function fetchYouTube(url) {
  const m = /(?:v=|youtu\.be\/|shorts\/|live\/|embed\/)([A-Za-z0-9_-]{11})/.exec(url);
  if (!m) throw new Error('ما لقيت معرف فيديو يوتيوب في الرابط');
  const vid = m[1];
  const ua = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15';
  let visitor = null;
  try {
    const html = await httpText('https://www.youtube.com/watch?v=' + vid, { headers: { 'User-Agent': ua } });
    const vm = /"VISITOR_DATA":"([^"]+)"/.exec(html);
    if (vm) visitor = vm[1];
  } catch (e) { /* optional, like Android */ }

  let player = await ytPlayer(vid, visitor, ua, false);
  let status = (player.playabilityStatus || {}).status || '';
  if (status !== 'OK') {
    player = await ytPlayer(vid, visitor, ua, true);
    status = (player.playabilityStatus || {}).status || '';
  }
  if (status !== 'OK') {
    const reason = (player.playabilityStatus || {}).reason || status;
    throw new Error('يوتيوب رفض التشغيل (' + status + '): ' + reason + '. يمكن الفيديو خاص أو مقيد بالعمر أو المنطقة.');
  }
  const details = player.videoDetails || {};
  const info = {
    platform: 'YouTube', sourceUrl: url, title: details.title || '',
    durationSec: details.lengthSeconds != null ? Number(details.lengthSeconds) : -1,
    thumb: null, qualities: [], audio: null,
    note: 'الصوت والفيديو منفصلين في يوتيوب، والتطبيق يدمجهم على جهازك بدون إعادة ضغط.',
  };
  const thumbs = details.thumbnail && details.thumbnail.thumbnails;
  if (thumbs && thumbs.length) info.thumb = thumbs[thumbs.length - 1].url || null;

  const sd = player.streamingData;
  if (!sd) throw new Error('يوتيوب ما أعطى روابط تحميل لهذا الفيديو');
  const adaptive = sd.adaptiveFormats;
  if (!adaptive) throw new Error('ما فيه صيغ تحميل متاحة');

  let bestAac = null, bestOpus = null;
  const seenItag = new Set(); const videos = [];
  for (const f of adaptive) {
    if (!f.url) continue;
    const mime = f.mimeType || '';
    if (mime.startsWith('audio/')) {
      if (mime.includes('mp4a')) { if (!bestAac || (f.bitrate || 0) > (bestAac.bitrate || 0)) bestAac = f; }
      else if (mime.includes('opus')) { if (!bestOpus || (f.bitrate || 0) > (bestOpus.bitrate || 0)) bestOpus = f; }
    } else if (mime.startsWith('video/')) {
      if (!seenItag.has(f.itag)) { seenItag.add(f.itag); videos.push(f); }
    }
  }
  const byHeight = new Map();
  for (const f of videos) {
    const h = f.height || 0;
    if (h <= 0) continue;
    const cur = byHeight.get(h);
    if (!cur || codecRank(f) < codecRank(cur)
      || (codecRank(f) === codecRank(cur) && (f.bitrate || 0) > (cur.bitrate || 0))) byHeight.set(h, f);
  }
  const heights = [...byHeight.keys()].sort((a, b) => b - a);
  for (const h of heights) {
    const f = byHeight.get(h);
    const mime = f.mimeType || '';
    const webm = mime.includes('vp9') || mime.includes('webm');
    const audioF = webm ? (bestOpus || bestAac) : bestAac;
    if (!audioF) continue;
    const codec = mime.includes('avc1') ? 'H.264' : mime.includes('av01') ? 'AV1' : 'VP9';
    const q = quality(f.qualityLabel || (h + 'p'),
      (f.width || '') + '×' + h + ' · ' + codec + ' · دمج صوت',
      f.url, webm ? 'webm' : 'mp4', 1, { audioUrl: audioF.url });
    const vs = Number(f.contentLength || -1), as = Number(audioF.contentLength || -1);
    if (vs > 0 && as > 0) q.size = vs + as;
    info.qualities.push(q);
  }
  for (const f of sd.formats || []) {
    if (!f.url) continue;
    const q = quality(f.qualityLabel || 'جودة جاهزة', 'ملف واحد جاهز', f.url, 'mp4', 0);
    q.size = Number(f.contentLength || -1);
    info.qualities.push(q);
  }
  if (bestAac) {
    const a = quality('الصوت', 'AAC', bestAac.url, 'm4a', 2);
    a.size = Number(bestAac.contentLength || -1);
    info.audio = a;
  }
  return info;
}

// ---------- Instagram (oEmbed metadata + Cobalt community instances) ----------
async function cobaltResolve(url, audio) {
  let last = null;
  for (const inst of COBALT_INSTANCES) {
    try {
      const payload = { url };
      if (audio) { payload.downloadMode = 'audio'; payload.audioFormat = 'mp3'; }
      else payload.videoQuality = 'max';
      const resp = await httpPostJson(inst + '/', payload, { Accept: 'application/json' });
      const j = JSON.parse(resp);
      if ((j.status === 'redirect' || j.status === 'tunnel') && j.url) return j.url;
      if (j.status === 'picker' && Array.isArray(j.picker)) {
        for (const item of j.picker) if (item.type === 'video' && item.url) return item.url;
        if (j.picker.length && j.picker[0].url) return j.picker[0].url;
      }
      last = new Error((j.error && j.error.code) || j.status || 'unknown');
    } catch (e) { last = e; }
  }
  throw new Error('خوادم جلب إنستغرام ما ردت الحين' + (last ? ' (' + last.message + ')' : '')
    + '. يمكن المحتوى خاص أو محذوف، أو الخوادم مشغولة. جرّب بعد شوي.');
}
async function fetchInstagram(url) {
  const info = {
    platform: 'Instagram', sourceUrl: url, title: '', thumb: null,
    durationSec: -1, qualities: [], audio: null,
    note: 'إنستغرام يقفل الجلب المباشر بدون حساب، فالتطبيق يستخدم خوادم Cobalt المجتمعية للوصول لنسخة المصدر. إذا تعطلت، جرّب بعد شوي.',
  };
  try {
    const oj = await httpJson('https://www.instagram.com/api/v1/oembed/?url=' + encodeURIComponent(url));
    info.title = oj.title || oj.author_name || '';
    info.thumb = oj.thumbnail_url || null;
  } catch (e) { /* metadata optional, like Android */ }
  const direct = await cobaltResolve(url, false);
  const q = quality('أعلى جودة متاحة', 'نسخة المصدر', direct, 'mp4', 0);
  q.size = await headSize(direct);
  info.qualities.push(q);
  info.audio = quality('الصوت', 'MP3', url, 'mp3', 4);
  if (!info.title) info.title = 'مقطع إنستغرام';
  return info;
}

async function fetchMedia(raw) {
  const url = extractUrl(String(raw || '').trim());
  if (!url) throw new Error('الصق رابط صحيح أول');
  const platform = detectPlatform(url);
  if (!platform) throw new Error('الرابط مو من TikTok أو Instagram أو X أو YouTube');
  let info;
  if (platform === 'TikTok') info = await fetchTikTok(url);
  else if (platform === 'X') info = await fetchX(url);
  else if (platform === 'YouTube') info = await fetchYouTube(url);
  else info = await fetchInstagram(url);
  if (!info.qualities.length) throw new Error('ما لقيت نسخة فيديو قابلة للتحميل في هذا الرابط.');
  return info;
}

// ---------- ffmpeg helpers ----------
function runFfmpeg(ffmpegPath, args, opts) {
  opts = opts || {};
  return new Promise((resolve, reject) => {
    const child = spawn(ffmpegPath, args, { windowsHide: true });
    let err = '';
    if (opts.onChild) opts.onChild(child);
    child.stderr.on('data', (d) => {
      const t = d.toString(); err += t; if (err.length > 20000) err = err.slice(-20000);
      if (opts.onTime) {
        const tm = /time=(\d+):(\d+):([\d.]+)/g; let mm, last = -1;
        while ((mm = tm.exec(t))) last = (+mm[1]) * 3600 + (+mm[2]) * 60 + parseFloat(mm[3]);
        if (last >= 0) opts.onTime(last);
      }
    });
    child.on('error', (e) => reject(new Error('تعذر تشغيل ffmpeg المضمّن: ' + e.message)));
    child.on('close', (code) => {
      if (opts.signal && opts.signal.aborted) reject(new Error('CANCELLED'));
      else if (code === 0) resolve();
      else reject(new Error('ffmpeg فشل (رمز ' + code + '): ' + err.trim().split('\n').slice(-2).join(' ')));
    });
    if (opts.signal) {
      opts.signal.addEventListener('abort', () => { try { child.kill('SIGKILL'); } catch (_) {} }, { once: true });
    }
  });
}

/**
 * Download one quality into destDir. Returns final file path.
 * onProgress({done,total,stage}) — total may be -1.
 */
async function downloadQuality(info, q, destDir, ffmpegPath, onProgress, signal) {
  fs.mkdirSync(destDir, { recursive: true });
  const tmpDir = fs.mkdtempSync(path.join(destDir, '.tmp-'));
  const prog = (stage) => (done, total) => { if (onProgress) onProgress({ done, total, stage }); };
  const stage = (s) => { if (onProgress) onProgress({ done: 0, total: -1, stage: s }); };
  try {
    let base = safeName(info.platform + '-' + (info.title || 'video'));
    if (base.length > 60) base = base.slice(0, 60);
    let outName, outPath;
    const unique = (name) => {
      let p = path.join(destDir, name);
      if (!fs.existsSync(p)) return p;
      const ext = path.extname(name), stem = name.slice(0, name.length - ext.length);
      for (let i = 2; ; i++) { p = path.join(destDir, stem + ' (' + i + ')' + ext); if (!fs.existsSync(p)) return p; }
    };

    if (q.kind === 5 && q.ext === 'm4a') { // audio-only from an HLS audio playlist
      outName = base + '.m4a'; outPath = unique(outName);
      await downloadHlsToFile(q.audioUrl || q.url, outPath, prog('أحمّل الصوت من بث HLS'), signal);
    } else if (q.kind === 5) { // HLS fMP4 video + separate audio, muxed with ffmpeg -c copy
      const v = path.join(tmpDir, 'v.mp4'), a = path.join(tmpDir, 'a.m4a');
      await downloadHlsToFile(q.url, v, prog('أحمّل الفيديو (HLS)'), signal);
      outName = base + '.' + q.ext; outPath = unique(outName);
      if (q.audioUrl) {
        await downloadHlsToFile(q.audioUrl, a, prog('أحمّل الصوت (HLS)'), signal);
        stage('أدمج الصوت مع الفيديو في ملف واحد…');
        await runFfmpeg(ffmpegPath,
          ['-y', '-i', v, '-i', a, '-map', '0:v:0', '-map', '1:a:0', '-c', 'copy', outPath], { signal });
      } else {
        fs.copyFileSync(v, outPath);
      }
      if (!fs.existsSync(outPath) || fs.statSync(outPath).size < 1024)
        throw new Error('وصل ملف HLS فاضي أو ناقص من X. جرّب مرة ثانية.');
    } else if (q.kind === 1) { // mux video+audio, no re-encode
      const v = path.join(tmpDir, 'v.' + q.ext), a = path.join(tmpDir, 'a.m4a');
      await downloadToFile(q.url, v, prog('أحمّل الفيديو'), signal);
      await downloadToFile(q.audioUrl, a, prog('أحمّل الصوت'), signal);
      stage('أدمج الصوت مع الفيديو في ملف واحد…');
      outName = base + '.' + q.ext; outPath = unique(outName);
      await runFfmpeg(ffmpegPath,
        ['-y', '-i', v, '-i', a, '-c', 'copy', '-shortest', outPath], { signal });
    } else if (q.kind === 3) { // extract audio from video
      const src = path.join(tmpDir, 'src.mp4');
      await downloadToFile(q.url, src, prog('أحمّل المقطع لاستخراج الصوت'), signal);
      stage('أستخرج الصوت…');
      outName = base + '.m4a'; outPath = unique(outName);
      await runFfmpeg(ffmpegPath,
        ['-y', '-i', src, '-vn', '-c:a', 'copy', outPath], { signal });
    } else if (q.kind === 4) { // cobalt audio
      stage('أجهّز الصوت من خوادم إنستغرام…');
      const direct = await cobaltResolve(info.sourceUrl, true);
      outName = base + '.mp3'; outPath = unique(outName);
      await downloadToFile(direct, outPath, prog('أحمّل الصوت'), signal);
    } else { // direct video or audio
      const isVideo = q.kind === 0;
      outName = base + '.' + q.ext; outPath = unique(outName);
      const size = await downloadToFile(q.url, outPath, prog(isVideo ? 'أحمّل الفيديو' : 'أحمّل الصوت'), signal);
      if (size < 1024) {
        try { fs.unlinkSync(outPath); } catch (_) {}
        throw new Error('الملف اللي وصل صغير جدًا، غالبًا المنصة حجبته. جرّب مرة ثانية.');
      }
    }
    return outPath;
  } finally {
    try { fs.rmSync(tmpDir, { recursive: true, force: true }); } catch (_) {}
  }
}

module.exports = {
  UA_MOBILE, COBALT_INSTANCES,
  extractUrl, detectPlatform, friendly, safeName, fmtSize,
  fetchMedia, fetchTikTok, fetchX, fetchXEmbed, fetchYouTube, fetchInstagram, cobaltResolve,
  downloadToFile, downloadQuality, runFfmpeg, httpText, parseHlsMaster, xHlsQuality, downloadHlsToFile,
};
