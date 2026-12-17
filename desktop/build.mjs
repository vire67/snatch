#!/usr/bin/env node
/**
 * Manual Electron packaging (no electron-builder: lighter on RAM and fully
 * cross-builds Windows+Linux from Linux).
 *
 * Prereqs in .cache/ (see README for exact download commands):
 *   electron-v33.2.1-{win32,linux}-x64.zip (+ SHASUMS256.txt verified)
 *   ffmpeg-{win32,linux}-x64  (eugeneware/ffmpeg-static release b6.1.1)
 *   node_modules/onnxruntime-node (npm install --omit=dev --ignore-scripts)
 * Optional: .cache/rcedit-x64.exe + wine to stamp the Windows exe icon.
 *
 * Output: ~/workspace/your_files/Snatch-0.0.1-windows-x64.zip
 *         ~/workspace/your_files/Snatch-0.0.1-linux-x64.tar.gz
 *         ~/workspace/your_files/SHA256SUMS.txt
 */
import fs from 'fs';
import path from 'path';
import crypto from 'crypto';
import { execFileSync } from 'child_process';
import { fileURLToPath } from 'url';

const ROOT = path.dirname(fileURLToPath(import.meta.url));
const CACHE = path.join(ROOT, '.cache');
const DIST = path.join(ROOT, 'dist');
const OUT = path.join(process.env.HOME, 'workspace', 'your_files');
const VERSION = JSON.parse(fs.readFileSync(path.join(ROOT, 'package.json'), 'utf8')).version;
const ELECTRON = '33.2.1';

const TARGETS = [
  { platform: 'win32', electronZip: `electron-v${ELECTRON}-win32-x64.zip`, ffmpeg: 'ffmpeg-win32-x64', ffmpegOut: 'ffmpeg.exe', exeIn: 'electron.exe', exeOut: 'Snatch.exe', archive: `Snatch-${VERSION}-windows-x64.zip`, kind: 'zip' },
  { platform: 'linux', electronZip: `electron-v${ELECTRON}-linux-x64.zip`, ffmpeg: 'ffmpeg-linux-x64', ffmpegOut: 'ffmpeg', exeIn: 'electron', exeOut: 'Snatch', archive: `Snatch-${VERSION}-linux-x64.tar.gz`, kind: 'tar' },
];

function run(cmd, args, opts = {}) {
  console.log('+', cmd, args.join(' '));
  execFileSync(cmd, args, { stdio: 'inherit', ...opts });
}
function copyDir(src, dst, filter) {
  fs.mkdirSync(dst, { recursive: true });
  for (const e of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, e.name), d = path.join(dst, e.name);
    if (filter && !filter(s, e)) continue;
    if (e.isDirectory()) copyDir(s, d, filter);
    else if (e.isSymbolicLink()) fs.symlinkSync(fs.readlinkSync(s), d);
    else fs.copyFileSync(s, d);
  }
}

function buildTarget(t) {
  const stageRoot = path.join(DIST, t.platform);
  const appDir = path.join(stageRoot, 'Snatch');
  fs.rmSync(stageRoot, { recursive: true, force: true });
  fs.mkdirSync(appDir, { recursive: true });

  // 1) Electron runtime
  run('unzip', ['-q', path.join(CACHE, t.electronZip), '-d', appDir]);
  fs.rmSync(path.join(appDir, 'resources', 'default_app.asar'), { force: true });
  // keep only Arabic + English locales
  const locales = path.join(appDir, 'locales');
  if (fs.existsSync(locales)) {
    for (const f of fs.readdirSync(locales)) {
      if (!/^(ar|en-US|en-GB)\.pak$/.test(f)) fs.rmSync(path.join(locales, f), { force: true });
    }
  }

  // 2) App code in resources/app
  const resApp = path.join(appDir, 'resources', 'app');
  fs.mkdirSync(resApp, { recursive: true });
  fs.copyFileSync(path.join(ROOT, 'package.json'), path.join(resApp, 'package.json'));
  copyDir(path.join(ROOT, 'src'), path.join(resApp, 'src'));
  copyDir(path.join(ROOT, 'assets'), path.join(resApp, 'assets'));

  // 3) onnxruntime-node, pruned to this platform/arch only (+ its deps)
  const nm = path.join(resApp, 'node_modules');
  const ortSrc = path.join(ROOT, 'node_modules', 'onnxruntime-node');
  const ortDst = path.join(nm, 'onnxruntime-node');
  copyDir(ortSrc, ortDst, (s) => {
    const rel = path.relative(ortSrc, s);
    if (rel.startsWith('bin')) {
      // keep only bin/napi-v3/<platform>/x64
      const keep = path.join('bin', 'napi-v3', t.platform, 'x64');
      return rel === 'bin' || rel === path.join('bin', 'napi-v3')
        || rel === path.join('bin', 'napi-v3', t.platform)
        || rel === keep || rel.startsWith(keep + path.sep);
    }
    return !rel.startsWith('script') && !rel.startsWith('test');
  });
  for (const dep of ['onnxruntime-common']) {
    copyDir(path.join(ROOT, 'node_modules', dep), path.join(nm, dep));
  }

  // 4) Bundled ffmpeg for this platform
  const binDir = path.join(appDir, 'resources', 'bin');
  fs.mkdirSync(binDir, { recursive: true });
  const ffmpegDst = path.join(binDir, t.ffmpegOut);
  fs.copyFileSync(path.join(CACHE, t.ffmpeg), ffmpegDst);
  if (t.platform === 'linux') fs.chmodSync(ffmpegDst, 0o755);

  // 5) Rename binary + docs
  fs.renameSync(path.join(appDir, t.exeIn), path.join(appDir, t.exeOut));
  if (t.platform === 'linux') fs.chmodSync(path.join(appDir, t.exeOut), 0o755);
  fs.copyFileSync(path.join(ROOT, 'README.md'), path.join(appDir, 'README.md'));

  // 6) Windows exe icon/metadata via rcedit under wine (optional, best-effort)
  if (t.platform === 'win32') {
    const rcedit = path.join(CACHE, 'rcedit-x64.exe');
    if (fs.existsSync(rcedit)) {
      try {
        run('wine', [rcedit, path.join(appDir, t.exeOut),
          '--set-icon', path.join(ROOT, 'assets', 'icon.ico'),
          '--set-version-string', 'ProductName', 'Snatch',
          '--set-version-string', 'FileDescription', 'Snatch — اخطف مقطعك بأعلى جودة وبدون علامة مائية',
          '--set-file-version', VERSION + '.0',
          '--set-product-version', VERSION + '.0'],
          { env: { ...process.env, WINEDEBUG: '-all' }, timeout: 120000 });
        console.log('rcedit: icon/metadata stamped');
      } catch (e) {
        console.warn('rcedit failed (exe keeps default Electron icon):', e.message);
      }
    } else {
      console.warn('rcedit not in .cache — Windows exe keeps default Electron icon');
    }
  }

  // 7) Archive with top-level Snatch/ folder
  fs.mkdirSync(OUT, { recursive: true });
  const archivePath = path.join(OUT, t.archive);
  fs.rmSync(archivePath, { force: true });
  if (t.kind === 'zip') run('zip', ['-r', '-q', archivePath, 'Snatch'], { cwd: stageRoot });
  else run('tar', ['-czf', archivePath, '-C', stageRoot, 'Snatch']);
  const size = fs.statSync(archivePath).size;
  const sha = crypto.createHash('sha256').update(fs.readFileSync(archivePath)).digest('hex');
  console.log(`built ${t.archive} ${(size / 1048576).toFixed(1)} MB sha256=${sha}`);
  return { name: t.archive, size, sha, appDir };
}

const only = process.argv[2]; // optional: win32|linux
const results = TARGETS.filter((t) => !only || t.platform === only).map(buildTarget);
if (!only) {
  const sums = results.map((r) => `${r.sha}  ${r.name}`).join('\n') + '\n';
  fs.writeFileSync(path.join(OUT, 'SHA256SUMS.txt'), sums);
  console.log('wrote SHA256SUMS.txt');
}
