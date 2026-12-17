'use strict';
/* Real tests on Linux: live fetch+download, MDX separation, self-update logic.
   Usage: node test/engine-test.js [fetch|separate|update|all] */
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { execFileSync } = require('child_process');
const engine = require('../src/engine');
const sep = require('../src/separate');
const updater = require('../src/updater');

const ROOT = path.join(__dirname, '..');
const FFMPEG = process.env.FFMPEG_PATH || path.join(ROOT, '.cache', 'ffmpeg-linux-x64');
const OUT = fs.mkdtempSync(path.join(os.tmpdir(), 'vd-test-'));
let failures = 0;
function check(name, cond, extra) {
  console.log((cond ? 'PASS' : 'FAIL') + ' ' + name + (extra ? ' — ' + extra : ''));
  if (!cond) failures++;
}

async function testFetchDownload() {
  const url = process.env.TEST_URL || 'https://www.youtube.com/watch?v=jNQXAC9IVRw';
  console.log('fetching', url);
  const info = await engine.fetchMedia(url);
  console.log('title:', info.title, '| duration:', info.durationSec,
    '| qualities:', info.qualities.map((q) => q.label + '(' + engine.fmtSize(q.size) + ')').join(', '),
    '| audio:', info.audio ? info.audio.label + ' ' + engine.fmtSize(info.audio.size) : 'none');
  check('fetch qualities', info.qualities.length > 0);
  check('fetch thumb', !!info.thumb, info.thumb || '');
  // download the smallest listed quality to keep the test light, but through
  // the real downloadQuality path (mux included when kind=1)
  const q = info.qualities[info.qualities.length - 1];
  console.log('downloading smallest quality:', q.label, 'kind', q.kind);
  const out = await engine.downloadQuality(info, q, OUT, FFMPEG,
    (p) => process.stdout.write('\r' + p.stage + ' ' + engine.fmtSize(p.done) + '/' + engine.fmtSize(p.total) + '   '), null);
  console.log('\ndownloaded:', out, fs.statSync(out).size, 'bytes');
  check('download file valid size', fs.statSync(out).size > 100 * 1024);
  const probe = await sep.probeHasVideo(FFMPEG, out);
  check('downloaded file has video stream', probe);
  return out;
}

async function testSeparate(srcVideo) {
  // short synthetic mix: chord (music) + modulated tone (voice-like), 8s
  const mix = path.join(OUT, 'mix.wav');
  execFileSync(FFMPEG, ['-y',
    '-f', 'lavfi', '-i', 'sine=frequency=220:duration=8',
    '-f', 'lavfi', '-i', 'sine=frequency=330:duration=8',
    '-f', 'lavfi', '-i', "aevalsrc=0.6*sin(2*PI*180*t)*(0.5+0.5*sin(2*PI*4*t)):duration=8",
    '-filter_complex', '[0][1][2]amix=inputs=3:normalize=0,pan=stereo|c0=c0|c1=c0',
    '-ar', '44100', mix], { stdio: 'ignore' });
  const modelsDir = path.join(ROOT, '.cache', 'models');
  const t0 = Date.now();
  const out = await sep.separateFile({
    srcFile: mix, destDir: OUT, baseName: 'mix', mode: 0, format: 'm4a',
    ffmpegPath: FFMPEG, modelsDir,
    onProgress: (p) => process.stdout.write('\r' + p.stage + ' ' + (p.total > 0 ? p.done + '/' + p.total : '') + '   '),
    signal: null,
  });
  console.log('\nseparated vocals:', out, fs.statSync(out).size, 'bytes in', ((Date.now() - t0) / 1000).toFixed(1) + 's');
  check('separation output exists', fs.statSync(out).size > 10 * 1024);
  check('model verified on disk', sep.modelReady(modelsDir));
  // video-without-music path on the downloaded clip (first 6s copy)
  if (srcVideo) {
    const short = path.join(OUT, 'short.mp4');
    execFileSync(FFMPEG, ['-y', '-i', srcVideo, '-t', '6', '-c', 'copy', short], { stdio: 'ignore' });
    const vout = await sep.separateFile({
      srcFile: short, destDir: OUT, baseName: 'short', mode: 2, format: 'm4a',
      ffmpegPath: FFMPEG, modelsDir,
      onProgress: (p) => process.stdout.write('\r' + p.stage + ' ' + (p.total > 0 ? p.done + '/' + p.total : '') + '   '),
      signal: null,
    });
    console.log('\nvideo without music:', vout, fs.statSync(vout).size, 'bytes');
    check('video-no-music has video stream', await sep.probeHasVideo(FFMPEG, vout));
  }
}

async function testUpdate() {
  check('semver newer', updater.compareSemver('0.0.2', '0.0.1') > 0);
  check('semver equal v-prefix', updater.compareSemver('v0.0.1', '0.0.1') === 0);
  check('semver older', updater.compareSemver('0.0.1', '0.1.0') < 0);
  check('semver prerelease', updater.compareSemver('0.0.2-beta', '0.0.2') < 0);

  // build a fake release asset tar.gz containing an app folder
  const appSrc = path.join(OUT, 'fakeapp', 'Snatch');
  fs.mkdirSync(appSrc, { recursive: true });
  const marker = path.join(OUT, 'relaunched.txt');
  fs.writeFileSync(path.join(appSrc, 'Snatch'),
    '#!/bin/sh\necho new-version > ' + marker + '\n', { mode: 0o755 });
  fs.writeFileSync(path.join(appSrc, 'version.txt'), '0.0.2');
  const tarball = path.join(OUT, 'Snatch-0.0.2-linux-x64.tar.gz');
  execFileSync('tar', ['-czf', tarball, '-C', path.join(OUT, 'fakeapp'), 'Snatch']);
  const digest = crypto.createHash('sha256').update(fs.readFileSync(tarball)).digest('hex');

  const server = http.createServer((req, res) => {
    if (req.url === '/asset') { res.end(fs.readFileSync(tarball)); }
    else if (req.url === '/sums') { res.end(digest + '  Snatch-0.0.2-linux-x64.tar.gz\n'); }
    else { res.statusCode = 404; res.end(); }
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = 'http://127.0.0.1:' + server.address().port;
  const release = {
    tag_name: 'v0.0.2', body: 'ملاحظات تجريبية',
    assets: [
      { name: 'Snatch-0.0.2-windows-x64.zip', size: 123, browser_download_url: base + '/win', digest: 'sha256:' + 'a'.repeat(64) },
      { name: 'Snatch-0.0.2-linux-x64.tar.gz', size: fs.statSync(tarball).size, browser_download_url: base + '/asset', digest: 'sha256:' + digest },
      { name: 'SHA256SUMS.txt', size: 100, browser_download_url: base + '/sums' },
    ],
  };
  try {
    const checkRes = await updater.checkForUpdate({
      currentVersion: '0.0.1', platform: 'linux', fetchJson: async () => release,
    });
    check('update detected', checkRes.updateAvailable && checkRes.latestVersion === '0.0.2');
    check('linux asset picked', checkRes.asset.name === 'Snatch-0.0.2-linux-x64.tar.gz');
    const winCheck = await updater.checkForUpdate({
      currentVersion: '0.0.1', platform: 'win32', fetchJson: async () => release,
    });
    check('windows asset picked', winCheck.asset.name === 'Snatch-0.0.2-windows-x64.zip');
    const sameCheck = await updater.checkForUpdate({
      currentVersion: '0.0.2', platform: 'linux', fetchJson: async () => release,
    });
    check('no update when current', !sameCheck.updateAvailable);

    // full install: download+verify+extract+helper replaces app dir & relaunches
    const appDir = path.join(OUT, 'installed-app');
    fs.mkdirSync(appDir, { recursive: true });
    fs.writeFileSync(path.join(appDir, 'version.txt'), '0.0.1');
    fs.writeFileSync(path.join(appDir, 'Snatch'), '#!/bin/sh\necho old\n', { mode: 0o755 });
    // dummy pid that exits quickly (helper waits for it)
    const { spawn } = require('child_process');
    const dummy = spawn('/bin/sh', ['-c', 'sleep 1']);
    await updater.downloadAndInstall({
      check: checkRes, platform: 'linux', appDir,
      updatesDir: path.join(OUT, 'updates'), pid: dummy.pid,
      onProgress: (p) => console.log('update:', p.stage),
    });
    // wait for helper to replace + relaunch
    for (let i = 0; i < 40 && !fs.existsSync(marker); i++)
      await new Promise((r) => setTimeout(r, 250));
    check('app dir replaced', fs.readFileSync(path.join(appDir, 'version.txt'), 'utf8') === '0.0.2');
    check('app relaunched after update', fs.existsSync(marker)
      && fs.readFileSync(marker, 'utf8').includes('new-version'));

    // tampered digest must abort
    const bad = JSON.parse(JSON.stringify(release));
    bad.assets[1].digest = 'sha256:' + 'b'.repeat(64);
    const badCheck = await updater.checkForUpdate({
      currentVersion: '0.0.1', platform: 'linux', fetchJson: async () => bad,
    });
    let aborted = false;
    try {
      await updater.downloadUpdate(badCheck, path.join(OUT, 'updates2'), null, null, null);
    } catch (e) { aborted = /بصمة/.test(e.message); }
    check('digest mismatch aborts', aborted);
  } finally {
    server.close();
  }
}

(async () => {
  const which = process.argv[2] || 'all';
  let downloaded = null;
  if (which === 'fetch' || which === 'all') downloaded = await testFetchDownload();
  if (which === 'separate' || which === 'all') await testSeparate(downloaded);
  if (which === 'update' || which === 'all') await testUpdate();
  console.log(failures ? ('\n' + failures + ' FAILURES') : '\nALL TESTS PASSED');
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error('TEST ERROR:', e); process.exit(1); });
