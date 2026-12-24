'use strict';
const { app, BrowserWindow, ipcMain, dialog, shell, clipboard } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const engine = require('./engine');
const sep = require('./separate');
const updater = require('./updater');

const VERSION = '0.0.3';
let win = null;
let current = null;          // last fetched MediaInfo
let job = null;              // AbortController of the running job

function ffmpegPath() {
  const exe = process.platform === 'win32' ? 'ffmpeg.exe' : 'ffmpeg';
  const candidates = [
    process.env.FFMPEG_PATH,
    path.join(process.resourcesPath || '', 'bin', exe),
    path.join(__dirname, '..', 'bin', exe),
    path.join(__dirname, '..', '.cache', process.platform === 'win32' ? 'ffmpeg-win32-x64' : 'ffmpeg-linux-x64'),
    'ffmpeg',
  ].filter(Boolean);
  for (const c of candidates) {
    if (c === 'ffmpeg' || fs.existsSync(c)) return c;
  }
  return 'ffmpeg';
}
function modelsDir() { return path.join(app.getPath('userData'), 'models'); }
function stateFile() { return path.join(app.getPath('userData'), 'state.json'); }
function defaultSaveDir() {
  const d = path.join(app.getPath('videos'), 'Snatch');
  return d;
}
function loadState() {
  const def = { saveDir: defaultSaveDir(), sepFormat: 'm4a', defaultQuality: 'best', autoUpdate: true, history: [] };
  try {
    const s = JSON.parse(fs.readFileSync(stateFile(), 'utf8'));
    return Object.assign(def, s);
  } catch (_) { return def; }
}
let state = null;
function saveState() {
  try {
    fs.mkdirSync(path.dirname(stateFile()), { recursive: true });
    fs.writeFileSync(stateFile(), JSON.stringify(state, null, 2));
  } catch (_) {}
}
function sendProgress(p) {
  if (win && !win.isDestroyed()) win.webContents.send('progress', p);
}
function addHistory(info) {
  const item = {
    url: info.sourceUrl, title: info.title || '', platform: info.platform,
    thumb: info.thumb || null, durationSec: info.durationSec, time: Date.now(),
  };
  state.history = [item, ...state.history.filter((h) => h.url !== item.url)].slice(0, 30);
  saveState();
}
async function runJob(fn) {
  if (job) throw new Error('فيه عملية شغالة الحين، انتظرها تخلص أو ألغها.');
  job = new AbortController();
  try { return await fn(job.signal); }
  finally { job = null; }
}

function createWindow() {
  win = new BrowserWindow({
    width: 1180, height: 820, minWidth: 920, minHeight: 620,
    backgroundColor: '#0E0F13',
    autoHideMenuBar: true,
    title: 'Snatch — اخطف مقطعك',
    icon: path.join(__dirname, '..', 'assets', 'icon.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
}

app.whenReady().then(() => {
  state = loadState();
  createWindow();
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });

// ---------- IPC ----------
ipcMain.handle('get-state', () => ({
  version: VERSION,
  platform: process.platform,
  saveDir: state.saveDir,
  sepFormat: state.sepFormat,
  defaultQuality: state.defaultQuality,
  autoUpdate: state.autoUpdate !== false,
  history: state.history,
  modelReady: sep.modelReady(modelsDir()),
  modelSize: sep.MODEL_SIZE,
}));
ipcMain.handle('save-settings', (_e, patch) => {
  if (patch.sepFormat) state.sepFormat = patch.sepFormat === 'wav' ? 'wav' : 'm4a';
  if (patch.defaultQuality) state.defaultQuality = String(patch.defaultQuality);
  if (patch.saveDir) state.saveDir = String(patch.saveDir);
  if (patch.autoUpdate != null) state.autoUpdate = !!patch.autoUpdate;
  saveState();
  return { ok: true };
});
ipcMain.handle('fetch', async (_e, raw) => {
  try {
    const info = await engine.fetchMedia(raw);
    current = info;
    addHistory(info);
    return { ok: true, info, history: state.history };
  } catch (e) {
    return { ok: false, error: engine.friendly(e) };
  }
});
ipcMain.handle('cancel', () => { if (job) job.abort(); return { ok: true }; });
ipcMain.handle('download', async (_e, which) => {
  // which: {type:'quality', index} | {type:'audio'}
  try {
    if (!current) throw new Error('اجلب مقطع أول');
    const q = which.type === 'audio' ? current.audio : current.qualities[which.index || 0];
    if (!q) throw new Error('ما فيه نسخة صوت لهذا المقطع');
    const out = await runJob((signal) =>
      engine.downloadQuality(current, q, state.saveDir, ffmpegPath(), sendProgress, signal));
    return { ok: true, path: out };
  } catch (e) { return { ok: false, error: engine.friendly(e) }; }
});
ipcMain.handle('separate-current', async (_e, arg) => {
  // arg: {mode:0|1|2, index} — download selected quality to temp, then separate
  try {
    if (!current) throw new Error('اجلب مقطع أول');
    const q = current.qualities[arg.index || 0];
    if (!q) throw new Error('ما فيه نسخة فيديو');
    const out = await runJob(async (signal) => {
      sendProgress({ stage: 'أحمّل المقطع للمعالجة…', done: 0, total: -1 });
      const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'vd-sep-'));
      try {
        const src = await engine.downloadQuality(current, q, tmpDir, ffmpegPath(), sendProgress, signal);
        return await sep.separateFile({
          srcFile: src, destDir: state.saveDir,
          baseName: current.platform + '-' + (current.title || 'video'),
          mode: arg.mode, format: state.sepFormat,
          ffmpegPath: ffmpegPath(), modelsDir: modelsDir(),
          onProgress: sendProgress, signal,
        });
      } finally {
        try { fs.rmSync(tmpDir, { recursive: true, force: true }); } catch (_) {}
      }
    });
    return { ok: true, path: out, modelReady: sep.modelReady(modelsDir()) };
  } catch (e) { return { ok: false, error: engine.friendly(e) }; }
});
ipcMain.handle('separate-file', async (_e, arg) => {
  // arg: {path, mode}
  try {
    if (!arg.path || !fs.existsSync(arg.path)) throw new Error('الملف غير موجود');
    const out = await runJob((signal) => sep.separateFile({
      srcFile: arg.path, destDir: state.saveDir,
      baseName: path.basename(arg.path, path.extname(arg.path)),
      mode: arg.mode, format: state.sepFormat,
      ffmpegPath: ffmpegPath(), modelsDir: modelsDir(),
      onProgress: sendProgress, signal,
    }));
    return { ok: true, path: out, modelReady: sep.modelReady(modelsDir()) };
  } catch (e) { return { ok: false, error: engine.friendly(e) }; }
});
ipcMain.handle('probe-file', async (_e, p) => ({
  ok: true, hasVideo: p && fs.existsSync(p) ? await sep.probeHasVideo(ffmpegPath(), p) : false,
}));
ipcMain.handle('model-download', async () => {
  try {
    await runJob((signal) => sep.ensureModel(modelsDir(), sendProgress, signal));
    return { ok: true, modelReady: true };
  } catch (e) { return { ok: false, error: engine.friendly(e) }; }
});
ipcMain.handle('model-delete', () => {
  try { fs.unlinkSync(sep.modelPath(modelsDir())); } catch (_) {}
  return { ok: true, modelReady: sep.modelReady(modelsDir()) };
});
ipcMain.handle('pick-folder', async () => {
  const r = await dialog.showOpenDialog(win, {
    title: 'اختر مجلد الحفظ', properties: ['openDirectory', 'createDirectory'],
    defaultPath: state.saveDir,
  });
  if (r.canceled || !r.filePaths.length) return { ok: false };
  state.saveDir = r.filePaths[0]; saveState();
  return { ok: true, saveDir: state.saveDir };
});
ipcMain.handle('pick-file', async () => {
  const r = await dialog.showOpenDialog(win, {
    title: 'اختر ملف صوت أو فيديو',
    properties: ['openFile'],
    filters: [
      { name: 'صوت وفيديو', extensions: ['mp4', 'mkv', 'webm', 'mov', 'avi', 'mp3', 'm4a', 'wav', 'ogg', 'opus', 'flac', 'aac'] },
      { name: 'كل الملفات', extensions: ['*'] },
    ],
  });
  if (r.canceled || !r.filePaths.length) return { ok: false };
  return { ok: true, path: r.filePaths[0] };
});
ipcMain.handle('open-folder', async () => {
  fs.mkdirSync(state.saveDir, { recursive: true });
  const err = await shell.openPath(state.saveDir);
  return { ok: !err, error: err || undefined };
});
ipcMain.handle('open-file', async (_e, p) => {
  const err = await shell.openPath(p);
  return { ok: !err, error: err || undefined };
});
ipcMain.handle('reveal-file', (_e, p) => { shell.showItemInFolder(p); return { ok: true }; });
ipcMain.handle('copy-text', (_e, t) => { clipboard.writeText(String(t || '')); return { ok: true }; });
ipcMain.handle('read-clipboard', () => clipboard.readText());
ipcMain.handle('history-clear', () => { state.history = []; saveState(); return { ok: true, history: [] }; });

// ---------- self-update (GitHub Releases behind the scenes) ----------
let pendingUpdateCheck = null;
ipcMain.handle('update-check', async () => {
  try {
    const check = await updater.checkForUpdate({ currentVersion: VERSION, platform: process.platform });
    pendingUpdateCheck = check.updateAvailable ? check : null;
    return {
      ok: true, updateAvailable: check.updateAvailable,
      newerWithoutAsset: check.newerWithoutAsset,
      currentVersion: check.currentVersion, latestVersion: check.latestVersion,
      notes: check.notes,
      asset: check.asset ? { name: check.asset.name, size: check.asset.size } : null,
    };
  } catch (e) {
    return { ok: false, error: 'تعذر فحص التحديثات: ' + engine.friendly(e) };
  }
});
ipcMain.handle('update-install', async () => {
  try {
    if (!pendingUpdateCheck) {
      const check = await updater.checkForUpdate({ currentVersion: VERSION, platform: process.platform });
      if (!check.updateAvailable) return { ok: false, error: 'ما فيه تحديث أحدث الحين.' };
      pendingUpdateCheck = check;
    }
    if (!app.isPackaged) {
      return { ok: false, error: 'التحديث التلقائي يشتغل في النسخة المحمولة المبنية، مو في وضع التطوير.' };
    }
    const updatesDir = path.join(app.getPath('userData'), 'updates');
    await runJob((signal) => updater.downloadAndInstall({
      check: pendingUpdateCheck, platform: process.platform,
      appDir: path.dirname(process.execPath), updatesDir,
      pid: process.pid, onProgress: sendProgress, signal,
    }));
    // helper waits for us to exit, replaces files, relaunches
    setTimeout(() => app.quit(), 600);
    return { ok: true, restarting: true };
  } catch (e) {
    if (e.code === 'APP_DIR_NOT_WRITABLE') {
      const dir = path.join(app.getPath('userData'), 'updates');
      try { fs.mkdirSync(dir, { recursive: true }); await shell.openPath(dir); } catch (_) {}
      return { ok: false, error: e.message };
    }
    return { ok: false, error: engine.friendly(e) };
  }
});
