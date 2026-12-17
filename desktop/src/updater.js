'use strict';
/**
 * Self-update from inside the app (user never downloads from GitHub manually).
 * Source of truth behind the scenes: GitHub Releases of the public repo
 * vire67/snatch. Fixed asset names:
 *   Windows: Snatch-0.0.1-windows-x64.zip
 *   Linux:   Snatch-0.0.1-linux-x64.tar.gz
 * Flow: check latest release -> compare semver -> download this platform's
 * asset with progress -> verify SHA-256 (asset `digest` field, or a
 * SHA256SUMS.txt asset when present) -> extract to a temp dir -> spawn a
 * small helper script that waits for this process to exit, replaces the
 * portable app folder, and relaunches. User settings/history live in
 * userData (outside the replaced folder) so they survive updates.
 */
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { spawn, execFile } = require('child_process');
const engine = require('./engine');

const REPO = 'vire67/snatch';
const API_LATEST = 'https://api.github.com/repos/' + REPO + '/releases/latest';
const ASSET_PATTERNS = {
  win32: /^Snatch-.*-windows.*\.zip$/i,
  linux: /^Snatch-.*-linux.*\.tar\.gz$/i,
};
const EXE_NAMES = { win32: 'Snatch.exe', linux: 'Snatch' };

function parseSemver(v) {
  const m = /^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?/.exec(String(v || '').trim());
  if (!m) return null;
  return { parts: [Number(m[1]), Number(m[2]), Number(m[3])], pre: m[4] || null, raw: String(v) };
}
/** -1 a<b, 0 equal, 1 a>b (prerelease < release of same core). */
function compareSemver(a, b) {
  const pa = parseSemver(a), pb = parseSemver(b);
  if (!pa || !pb) return 0;
  for (let i = 0; i < 3; i++) if (pa.parts[i] !== pb.parts[i]) return pa.parts[i] < pb.parts[i] ? -1 : 1;
  if (pa.pre === pb.pre) return 0;
  if (!pa.pre) return 1;
  if (!pb.pre) return -1;
  return pa.pre < pb.pre ? -1 : 1;
}
function pickAsset(release, platform) {
  const pattern = ASSET_PATTERNS[platform];
  if (!pattern || !release || !Array.isArray(release.assets)) return null;
  return release.assets.find((a) => pattern.test(a.name)) || null;
}
function expectedDigest(release, asset) {
  if (asset && typeof asset.digest === 'string' && asset.digest.startsWith('sha256:'))
    return asset.digest.slice('sha256:'.length).toLowerCase();
  return null;
}
async function digestFromSums(release, assetName, fetchText) {
  const sums = (release.assets || []).find((a) => a.name === 'SHA256SUMS.txt');
  if (!sums) return null;
  const text = await fetchText(sums.browser_download_url);
  for (const line of text.split(/\r?\n/)) {
    const m = /^([0-9a-fA-F]{64})\s+\*?(.+)$/.exec(line.trim());
    if (m && path.basename(m[2].trim()) === assetName) return m[1].toLowerCase();
  }
  return null;
}
function sha256File(f) {
  return new Promise((resolve, reject) => {
    const h = crypto.createHash('sha256');
    const s = fs.createReadStream(f);
    s.on('data', (d) => h.update(d));
    s.on('end', () => resolve(h.digest('hex')));
    s.on('error', reject);
  });
}

async function defaultFetchJson(url) {
  const text = await engine.httpText(url, {
    headers: {
      Accept: 'application/vnd.github+json',
      'User-Agent': 'Snatch-desktop',
      'X-GitHub-Api-Version': '2022-11-28',
    },
    timeout: 30000,
  });
  return JSON.parse(text);
}

/**
 * Check for a newer release. opts: {currentVersion, platform, fetchJson}
 * Returns {updateAvailable, currentVersion, latestVersion, notes, asset:{name,size,url,digest}|null}
 */
async function checkForUpdate(opts) {
  const fetchJson = opts.fetchJson || defaultFetchJson;
  const release = await fetchJson(API_LATEST);
  const latestVersion = String(release.tag_name || '').replace(/^v/, '');
  const asset = pickAsset(release, opts.platform);
  const newer = compareSemver(latestVersion, opts.currentVersion) > 0;
  return {
    updateAvailable: newer && !!asset,
    newerWithoutAsset: newer && !asset,
    currentVersion: opts.currentVersion,
    latestVersion,
    notes: release.body || '',
    release: { tag_name: release.tag_name, assets: release.assets },
    asset: asset ? {
      name: asset.name, size: asset.size || -1,
      url: asset.browser_download_url, digest: expectedDigest(release, asset),
    } : null,
  };
}

/** Download + verify the asset into destDir. Returns file path. */
async function downloadUpdate(check, destDir, onProgress, signal, fetchText) {
  if (!check.asset) throw new Error('ما فيه ملف تحديث لمنصتك في هذا الإصدار');
  fs.mkdirSync(destDir, { recursive: true });
  const dest = path.join(destDir, check.asset.name);
  await engine.downloadToFile(check.asset.url, dest,
    (done, total) => { if (onProgress) onProgress({ stage: 'أنزّل التحديث…', done, total: total > 0 ? total : check.asset.size }); },
    signal);
  let expected = check.asset.digest;
  if (!expected && fetchText !== null) {
    try {
      expected = await digestFromSums(check.release, check.asset.name,
        fetchText || ((u) => engine.httpText(u, { headers: { 'User-Agent': 'Snatch-desktop' }, timeout: 30000 })));
    } catch (_) { expected = null; }
  }
  if (expected) {
    if (onProgress) onProgress({ stage: 'أتحقق من بصمة التحديث…', done: 1, total: 2 });
    const actual = await sha256File(dest);
    if (actual !== expected) {
      try { fs.unlinkSync(dest); } catch (_) {}
      throw new Error('بصمة ملف التحديث ما طابقت، أوقفت التحديث وحذفت الملف. جرّب مرة ثانية.');
    }
  }
  return dest;
}

function extractArchive(archive, destDir, platform) {
  fs.mkdirSync(destDir, { recursive: true });
  return new Promise((resolve, reject) => {
    let cmd, args;
    if (platform === 'win32') {
      cmd = 'powershell.exe';
      args = ['-NoProfile', '-NonInteractive', '-Command',
        "Expand-Archive -LiteralPath '" + archive.replace(/'/g, "''") + "' -DestinationPath '" + destDir.replace(/'/g, "''") + "' -Force"];
    } else {
      cmd = 'tar';
      args = ['-xzf', archive, '-C', destDir];
    }
    execFile(cmd, args, { windowsHide: true }, (err) => {
      if (err) reject(new Error('تعذر فك ضغط التحديث: ' + err.message));
      else resolve();
    });
  });
}
/** Find the extracted app folder (the one containing the executable). */
function findAppDir(root, platform) {
  const exe = EXE_NAMES[platform];
  const isFile = (p) => { try { return fs.statSync(p).isFile(); } catch (_) { return false; } };
  if (isFile(path.join(root, exe))) return root;
  for (const entry of fs.readdirSync(root, { withFileTypes: true })) {
    if (entry.isDirectory() && isFile(path.join(root, entry.name, exe)))
      return path.join(root, entry.name);
  }
  return null;
}
function isWritable(dir) {
  try { fs.accessSync(dir, fs.constants.W_OK); return true; } catch (_) { return false; }
}

/**
 * Write + spawn the replace-and-relaunch helper. The caller must quit the
 * app right after this resolves. Throws with an Arabic message when the app
 * folder is not writable (caller then opens the download folder instead).
 */
function spawnReplaceHelper(opts) {
  // opts: {platform, srcDir, appDir, pid}
  const exe = EXE_NAMES[opts.platform];
  if (!isWritable(opts.appDir)) {
    const e = new Error('مجلد التطبيق غير قابل للكتابة، فما قدرت أستبدل الملفات تلقائيًا. نزّلت التحديث وفتحت لك مجلده: فك ضغطه واستبدل مجلد التطبيق يدويًا، وإعداداتك وسجلك محفوظة وما بتضيع.');
    e.code = 'APP_DIR_NOT_WRITABLE';
    throw e;
  }
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'vd-update-'));
  if (opts.platform === 'win32') {
    const bat = path.join(tmp, 'apply-update.bat');
    const script = [
      '@echo off',
      'setlocal',
      'set PID=' + opts.pid,
      'set SRC=' + opts.srcDir,
      'set DST=' + opts.appDir,
      ':wait',
      'tasklist /FI "PID eq %PID%" 2>NUL | find /I "%PID%" >NUL',
      'if not errorlevel 1 ( timeout /t 1 /nobreak >NUL & goto wait )',
      'robocopy "%SRC%" "%DST%" /MIR /R:5 /W:1 >NUL',
      'start "" "%DST%\\' + exe + '"',
      'rmdir /s /q "%SRC%" 2>NUL',
      'del "%~f0"',
      '',
    ].join('\r\n');
    fs.writeFileSync(bat, script);
    const child = spawn('cmd.exe', ['/c', bat], { detached: true, stdio: 'ignore', windowsHide: true });
    child.unref();
    return bat;
  }
  const sh = path.join(tmp, 'apply-update.sh');
  const q = (s) => "'" + String(s).replace(/'/g, "'\\''") + "'";
  const script = [
    '#!/bin/sh',
    'PID=' + opts.pid,
    'SRC=' + q(opts.srcDir),
    'DST=' + q(opts.appDir),
    'while kill -0 "$PID" 2>/dev/null; do sleep 1; done',
    'cp -a "$SRC"/. "$DST"/',
    'chmod +x "$DST/' + exe + '" 2>/dev/null',
    'nohup "$DST/' + exe + '" >/dev/null 2>&1 &',
    'rm -rf "$SRC"',
    'rm -f "$0"',
    '',
  ].join('\n');
  fs.writeFileSync(sh, script, { mode: 0o755 });
  const child = spawn('/bin/sh', [sh], { detached: true, stdio: 'ignore' });
  child.unref();
  return sh;
}

/**
 * Full install: download -> verify -> extract -> helper -> caller quits.
 * opts: {check, platform, appDir, updatesDir, pid, onProgress, signal, fetchText}
 */
async function downloadAndInstall(opts) {
  const archive = await downloadUpdate(opts.check, opts.updatesDir, opts.onProgress, opts.signal, opts.fetchText);
  if (opts.onProgress) opts.onProgress({ stage: 'أفك ضغط التحديث…', done: 0, total: -1 });
  const extractDir = fs.mkdtempSync(path.join(os.tmpdir(), 'vd-update-extract-'));
  await extractArchive(archive, extractDir, opts.platform);
  const srcDir = findAppDir(extractDir, opts.platform);
  if (!srcDir) throw new Error('ملف التحديث ما فيه نسخة تطبيق صالحة، أوقفت التحديث.');
  if (opts.onProgress) opts.onProgress({ stage: 'جاهز. بيقفل التطبيق ويتحدث ويعيد تشغيل نفسه…', done: 1, total: 1 });
  try {
    spawnReplaceHelper({ platform: opts.platform, srcDir, appDir: opts.appDir, pid: opts.pid });
  } catch (e) {
    e.archivePath = archive;
    throw e;
  }
  return { archivePath: archive };
}

module.exports = {
  REPO, API_LATEST, ASSET_PATTERNS, EXE_NAMES,
  parseSemver, compareSemver, pickAsset, expectedDigest, digestFromSums, sha256File,
  checkForUpdate, downloadUpdate, extractArchive, findAppDir, isWritable,
  spawnReplaceHelper, downloadAndInstall,
};
