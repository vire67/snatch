'use strict';
const $ = (id) => document.getElementById(id);
let state = null;
let info = null;
let selectedQuality = 0;
let busy = false;
let localFile = null;
let lastDonePath = null;
let updateInfo = null;

function fmtSize(b) {
  if (b == null || b < 0) return '';
  if (b < 1024) return b + ' B';
  if (b < 1048576) return Math.round(b / 1024) + ' KB';
  if (b < 1073741824) return (b / 1048576).toFixed(1) + ' MB';
  return (b / 1073741824).toFixed(2) + ' GB';
}
function fmtDur(s) {
  if (!s || s <= 0) return '';
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = Math.floor(s % 60);
  return h > 0 ? h + ':' + String(m).padStart(2, '0') + ':' + String(sec).padStart(2, '0')
               : m + ':' + String(sec).padStart(2, '0');
}
function detectPlatform(u) {
  const s = (u || '').toLowerCase();
  if (s.includes('tiktok.com')) return 'TikTok';
  if (s.includes('instagram.com')) return 'Instagram';
  if (s.includes('x.com/') || s.includes('twitter.com')) return 'X';
  if (s.includes('youtube.com') || s.includes('youtu.be')) return 'YouTube';
  return null;
}
let toastTimer = null;
function toast(msg) {
  const t = $('toast');
  t.textContent = msg; t.classList.remove('hidden');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.add('hidden'), 3400);
}
function setStatus(msg, isError) {
  const s = $('statusText');
  s.textContent = msg || '';
  s.classList.toggle('error', !!isError);
}
function setBusy(b) {
  busy = b;
  for (const id of ['fetchBtn', 'bestBtn', 'audioBtn', 'applyVideoBtn', 'noMusicBtn', 'musicOnlyBtn',
                    'localVideoBtn', 'localVocalsBtn', 'localMusicBtn', 'modelDlBtn']) {
    const el = $(id); if (el) el.disabled = b;
  }
  if (!b) $('progressDock').classList.add('hidden');
}
window.vd.onProgress((p) => {
  $('progressDock').classList.remove('hidden');
  $('doneDock').classList.add('hidden');
  $('dockStage').textContent = p.stage || '…';
  const bar = $('dockBar');
  if (p.total > 0) {
    bar.style.width = Math.min(100, Math.round(p.done * 100 / p.total)) + '%';
    $('dockDetail').textContent = fmtSize(p.done) + ' / ' + fmtSize(p.total)
      + ' · ' + Math.min(100, Math.round(p.done * 100 / p.total)) + '%';
  } else {
    bar.style.width = '35%';
    $('dockDetail').textContent = p.done > 0 ? fmtSize(p.done) : '';
  }
});
function showDone(path) {
  lastDonePath = path;
  $('progressDock').classList.add('hidden');
  $('donePath').textContent = path;
  $('doneDock').classList.remove('hidden');
  setStatus('تم وحُفظ في مجلد الحفظ.');
}

// ---------- navigation ----------
function showPage(name) {
  document.querySelectorAll('.page').forEach((p) => p.classList.toggle('active', p.id === 'page-' + name));
  document.querySelectorAll('.nav').forEach((n) => n.classList.toggle('active', n.dataset.page === name));
}
document.querySelectorAll('.nav').forEach((n) => n.addEventListener('click', () => showPage(n.dataset.page)));
document.querySelectorAll('[data-goto]').forEach((b) => b.addEventListener('click', () => showPage(b.dataset.goto)));

// ---------- fetch ----------
function updateChips() {
  const det = detectPlatform($('urlInput').value);
  document.querySelectorAll('#platformChips .chip').forEach((c) =>
    c.classList.toggle('active', c.dataset.plat === det));
}
$('urlInput').addEventListener('input', updateChips);
$('urlInput').addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) doFetch();
});
function defaultQualityIndex(inf) {
  const pref = state ? state.defaultQuality : 'best';
  if (!pref || pref === 'best') return 0;
  const cap = parseInt(pref, 10);
  for (let i = 0; i < inf.qualities.length; i++) {
    const q = inf.qualities[i];
    const s = q.label + ' ' + (q.detail || '');
    let h = -1;
    if (s.includes('4K') || s.includes('2160')) h = 2160;
    else { const m = /(\d{3,4})p/.exec(s); if (m) h = parseInt(m[1], 10); }
    if (h > 0 && h <= cap) return i;
  }
  return inf.qualities.length - 1;
}
async function doFetch() {
  if (busy) return;
  const raw = $('urlInput').value.trim();
  if (!raw) { toast('الصق رابط صحيح أول'); return; }
  if (!detectPlatform(raw)) { toast('الرابط مو من TikTok أو Instagram أو X أو YouTube'); return; }
  setBusy(true);
  setStatus('أجلب بيانات المقطع من ' + detectPlatform(raw) + '…');
  const r = await window.vd.fetch(raw);
  setBusy(false);
  if (!r.ok) { setStatus('تعذر الجلب: ' + r.error, true); return; }
  info = r.info;
  if (state) state.history = r.history;
  selectedQuality = defaultQualityIndex(info);
  renderResult();
  renderHistory();
  setStatus(selectedQuality === 0 ? 'جاهز. أعلى جودة مختارة افتراضيًا.' : 'جاهز. انختارت جودتك الافتراضية من الإعدادات.');
}
$('fetchBtn').addEventListener('click', doFetch);
$('pasteBtn').addEventListener('click', async () => {
  const t = await window.vd.readClipboard();
  if (!t) { toast('الحافظة فاضية'); return; }
  $('urlInput').value = t.trim();
  updateChips();
  if (detectPlatform(t)) doFetch();
});
$('clearBtn').addEventListener('click', () => {
  $('urlInput').value = ''; info = null; updateChips(); setStatus('');
  $('resultCard').classList.add('hidden');
  $('resultPlaceholder').classList.remove('hidden');
});

function renderResult() {
  $('resultPlaceholder').classList.add('hidden');
  $('resultCard').classList.remove('hidden');
  const thumb = $('thumb');
  if (info.thumb) { thumb.src = info.thumb; thumb.style.display = 'block'; }
  else thumb.style.display = 'none';
  $('resTitle').textContent = info.title || 'بدون عنوان';
  let meta = info.platform;
  if (info.durationSec > 0) meta += ' · ' + fmtDur(info.durationSec);
  if (info.note) meta += '\n' + info.note;
  $('resMeta').textContent = meta;
  $('resMeta').style.whiteSpace = 'pre-line';
  const list = $('qualityList');
  list.innerHTML = '';
  info.qualities.forEach((q, i) => {
    const b = document.createElement('button');
    b.className = 'quality' + (i === selectedQuality ? ' sel' : '');
    const detail = [q.detail, q.size > 0 ? fmtSize(q.size) : ''].filter(Boolean).join(' · ');
    b.innerHTML = '<span class="radio">' + (i === selectedQuality ? '●' : '○') + '</span>'
      + '<span><span class="q-label"></span>'
      + (detail ? '<div class="q-detail"></div>' : '') + '</span>';
    const label = b.querySelector('.q-label');
    label.textContent = q.label;
    if (i === 0) { const bd = document.createElement('span'); bd.className = 'badge'; bd.textContent = 'الأعلى'; label.appendChild(bd); }
    if (q.label.includes('بدون علامة')) {
      const bd = document.createElement('span'); bd.className = 'badge plain'; bd.textContent = 'بدون علامة مائية'; label.appendChild(bd);
    }
    if (detail) b.querySelector('.q-detail').textContent = detail;
    b.addEventListener('click', () => { selectedQuality = i; renderResult(); });
    list.appendChild(b);
  });
  $('bestBtn').innerHTML = selectedQuality === 0 ? 'تحميل أعلى جودة'
    : 'تحميل: ' + info.qualities[selectedQuality].label;
  const ab = $('audioBtn');
  ab.style.display = info.audio ? 'block' : 'none';
  ab.style.width = '100%'; ab.style.marginTop = '10px';
  ab.innerHTML = 'الصوت فقط' + (info.audio && info.audio.size > 0 ? ' · ' + fmtSize(info.audio.size) : '');
}

// ---------- download / separate ----------
async function runAction(fn, failPrefix) {
  if (busy) return;
  setBusy(true);
  $('doneDock').classList.add('hidden');
  const r = await fn();
  setBusy(false);
  if (!r.ok) {
    if (r.error && r.error.includes('أُلغيت')) { setStatus('أُلغيت العملية.'); toast('أُلغيت العملية'); }
    else { setStatus(failPrefix + r.error, true); toast(failPrefix + r.error); }
    return r;
  }
  if (r.path) showDone(r.path);
  if (r.modelReady != null && state) { state.modelReady = r.modelReady; renderModel(); }
  return r;
}
$('bestBtn').addEventListener('click', () =>
  runAction(() => window.vd.download({ type: 'quality', index: selectedQuality }), 'تعذر التحميل: '));
$('audioBtn').addEventListener('click', () =>
  runAction(() => window.vd.download({ type: 'audio' }), 'تعذر التحميل: '));
$('applyVideoBtn').addEventListener('click', () =>
  runAction(() => window.vd.separateCurrent({ mode: 2, index: selectedQuality }), 'تعذر حذف الموسيقى: '));
$('noMusicBtn').addEventListener('click', () =>
  runAction(() => window.vd.separateCurrent({ mode: 0, index: selectedQuality }), 'تعذر حذف الموسيقى: '));
$('musicOnlyBtn').addEventListener('click', () =>
  runAction(() => window.vd.separateCurrent({ mode: 1, index: selectedQuality }), 'تعذر عزل الموسيقى: '));
$('cancelBtn').addEventListener('click', () => window.vd.cancel());
$('doneOpenBtn').addEventListener('click', () => { if (lastDonePath) window.vd.openFile(lastDonePath); });
$('doneRevealBtn').addEventListener('click', () => { if (lastDonePath) window.vd.revealFile(lastDonePath); });
$('doneCopyBtn').addEventListener('click', async () => {
  if (lastDonePath) { await window.vd.copyText(lastDonePath); toast('اننسخ المسار'); }
});
$('doneCloseBtn').addEventListener('click', () => $('doneDock').classList.add('hidden'));

// ---------- local file tools ----------
async function setLocalFile(p) {
  localFile = p;
  $('localFileBox').classList.remove('hidden');
  $('localFileName').textContent = p;
  const probe = await window.vd.probeFile(p);
  $('localVideoBtn').style.display = probe.hasVideo ? 'block' : 'none';
  showPage('tools');
}
$('pickFileBtn').addEventListener('click', async () => {
  const r = await window.vd.pickFile();
  if (r.ok) setLocalFile(r.path);
});
$('localVideoBtn').addEventListener('click', () =>
  runAction(() => window.vd.separateFile({ path: localFile, mode: 2 }), 'تعذر حذف الموسيقى: '));
$('localVocalsBtn').addEventListener('click', () =>
  runAction(() => window.vd.separateFile({ path: localFile, mode: 0 }), 'تعذر حذف الموسيقى: '));
$('localMusicBtn').addEventListener('click', () =>
  runAction(() => window.vd.separateFile({ path: localFile, mode: 1 }), 'تعذر عزل الموسيقى: '));

// ---------- model / settings ----------
function renderModel() {
  $('modelStatus').textContent = state.modelReady
    ? 'النموذج جاهز على جهازك (' + fmtSize(state.modelSize) + ') — حذف الموسيقى يشتغل بدون اتصال.'
    : 'النموذج مو منزّل بعد. بينزّل مرة واحدة (66.8 MB) أول استخدام مع تحقق من بصمته.';
  document.querySelectorAll('#sepFormatRow .seg').forEach((b) =>
    b.classList.toggle('active', b.dataset.fmt === state.sepFormat));
  document.querySelectorAll('#qualityPrefRow .seg').forEach((b) =>
    b.classList.toggle('active', b.dataset.q === state.defaultQuality));
  document.querySelectorAll('#autoUpdateRow .seg').forEach((b) =>
    b.classList.toggle('active', (b.dataset.au === '1') === !!state.autoUpdate));
  $('saveDirText').textContent = state.saveDir;
  $('saveDirText2').textContent = state.saveDir;
}
$('modelDlBtn').addEventListener('click', async () => {
  const r = await runAction(() => window.vd.modelDownload(), 'تعذر تنزيل النموذج: ');
  if (r.ok) { state.modelReady = true; renderModel(); toast('النموذج جاهز ✓'); }
});
$('modelDelBtn').addEventListener('click', async () => {
  if (!confirm('حذف النموذج؟ بتستعيد 66.8 MB، وميزة حذف الموسيقى بتحتاج تنزيله من جديد أول استخدام.')) return;
  const r = await window.vd.modelDelete();
  state.modelReady = r.modelReady; renderModel(); toast('انحذف النموذج');
});
document.querySelectorAll('#sepFormatRow .seg').forEach((b) => b.addEventListener('click', async () => {
  state.sepFormat = b.dataset.fmt;
  await window.vd.saveSettings({ sepFormat: state.sepFormat });
  renderModel(); toast('صيغة الناتج: ' + b.textContent);
}));
document.querySelectorAll('#qualityPrefRow .seg').forEach((b) => b.addEventListener('click', async () => {
  state.defaultQuality = b.dataset.q;
  await window.vd.saveSettings({ defaultQuality: state.defaultQuality });
  renderModel();
}));
async function pickFolder() {
  const r = await window.vd.pickFolder();
  if (r.ok) { state.saveDir = r.saveDir; renderModel(); toast('انحفظ مجلد الحفظ'); }
}
for (const id of ['pickFolderBtn', 'pickFolderBtn2']) $(id).addEventListener('click', pickFolder);
for (const id of ['openFolderBtn', 'openFolderBtn2', 'openFolderBtn3'])
  $(id).addEventListener('click', () => window.vd.openFolder());

// ---------- history ----------
function renderHistory() {
  const q = ($('historySearch').value || '').trim().toLowerCase();
  const list = $('historyList');
  list.innerHTML = '';
  const items = (state.history || []).filter((h) =>
    !q || (h.title || '').toLowerCase().includes(q) || (h.platform || '').toLowerCase().includes(q));
  if (!items.length) {
    list.innerHTML = '<p class="muted" style="margin-top:16px">ما فيه شيء في السجل بعد.</p>';
    return;
  }
  for (const h of items) {
    const b = document.createElement('button');
    b.className = 'hist-item';
    const when = new Date(h.time).toLocaleString('ar-SA');
    b.innerHTML = (h.thumb ? '<img alt="">' : '<img alt="" style="visibility:hidden">')
      + '<span><span class="h-title"></span><div class="h-meta"></div></span>';
    if (h.thumb) b.querySelector('img').src = h.thumb;
    b.querySelector('.h-title').textContent = h.title || h.url;
    b.querySelector('.h-meta').textContent = h.platform
      + (h.durationSec > 0 ? ' · ' + fmtDur(h.durationSec) : '') + ' · ' + when;
    b.addEventListener('click', () => {
      $('urlInput').value = h.url; updateChips(); showPage('home'); doFetch();
    });
    list.appendChild(b);
  }
}
$('historySearch').addEventListener('input', renderHistory);
$('historyClearBtn').addEventListener('click', async () => {
  if (!confirm('مسح السجل؟ بينمسح سجل الروابط من التطبيق بس، والملفات اللي حمّلتها تبقى في مجلد الحفظ.')) return;
  const r = await window.vd.historyClear();
  state.history = r.history; renderHistory(); toast('انمسح السجل');
});

// ---------- drag & drop ----------
let dragDepth = 0;
window.addEventListener('dragenter', (e) => { e.preventDefault(); dragDepth++; $('dropOverlay').classList.add('show'); });
window.addEventListener('dragleave', (e) => { e.preventDefault(); if (--dragDepth <= 0) { dragDepth = 0; $('dropOverlay').classList.remove('show'); } });
window.addEventListener('dragover', (e) => e.preventDefault());
window.addEventListener('drop', async (e) => {
  e.preventDefault(); dragDepth = 0; $('dropOverlay').classList.remove('show');
  const dt = e.dataTransfer;
  if (dt.files && dt.files.length) {
    const p = window.vd.pathForFile(dt.files[0]);
    if (p) { setLocalFile(p); return; }
  }
  const text = dt.getData('text/uri-list') || dt.getData('text/plain') || '';
  const m = /https?:\/\/[^\s]+/.exec(text);
  if (m) {
    $('urlInput').value = m[0]; updateChips(); showPage('home');
    if (detectPlatform(m[0])) doFetch();
    else toast('الرابط مو من TikTok أو Instagram أو X أو YouTube');
  }
});

// ---------- init ----------
(async () => {
  state = await window.vd.getState();
  $('verChip').textContent = 'v' + state.version;
  $('aboutVer').textContent = 'الإصدار ' + state.version + ' · ' + (state.platform === 'win32' ? 'Windows' : 'Linux');
  renderModel();
  renderHistory();
  updateChips();
  $('updateStatus').textContent = 'نسختك الحالية v' + state.version;
  if (state.autoUpdate) checkUpdate(false);
})();

// ---------- self-update ----------
function renderUpdate(r) {
  updateInfo = r && r.updateAvailable ? r : null;
  const banner = $('updateBanner');
  if (updateInfo) {
    $('updateBannerTitle').textContent = 'فيه تحديث جديد: v' + r.latestVersion
      + (r.asset && r.asset.size > 0 ? ' · ' + fmtSize(r.asset.size) : '');
    $('updateBannerNotes').textContent = r.notes || '';
    banner.classList.remove('hidden');
    $('updateStatus').textContent = 'نسختك v' + r.currentVersion + ' — وفيه أحدث v' + r.latestVersion
      + (r.asset ? ' (' + r.asset.name + (r.asset.size > 0 ? ' · ' + fmtSize(r.asset.size) : '') + ')' : '');
    $('updateNotes').textContent = r.notes || '';
    $('updateInstallBtn').classList.remove('hidden');
  } else {
    banner.classList.add('hidden');
    $('updateInstallBtn').classList.add('hidden');
    if (r) {
      $('updateStatus').textContent = r.newerWithoutAsset
        ? 'فيه إصدار أحدث v' + r.latestVersion + ' لكن ملف منصتك مو مرفق فيه بعد.'
        : 'أنت على أحدث نسخة v' + r.currentVersion + ' ✓';
      $('updateNotes').textContent = '';
    }
  }
}
async function checkUpdate(manual) {
  if (manual) $('updateStatus').textContent = 'أفحص التحديثات…';
  const r = await window.vd.updateCheck();
  if (!r.ok) {
    if (manual) { $('updateStatus').textContent = r.error; toast(r.error); }
    return;
  }
  renderUpdate(r);
  if (r.updateAvailable) toast('فيه تحديث جديد v' + r.latestVersion);
  else if (manual) toast('أنت على أحدث نسخة ✓');
}
async function installUpdate() {
  if (busy) return;
  if (!confirm('بينزّل التحديث ويتحقق من بصمته، بعدين يقفل التطبيق ويستبدل ملفاته ويعيد تشغيله. إعداداتك وسجلك محفوظة. أكمل؟')) return;
  setBusy(true);
  $('doneDock').classList.add('hidden');
  const r = await window.vd.updateInstall();
  setBusy(false);
  if (!r.ok) { setStatus(r.error, true); toast(r.error); $('updateStatus').textContent = r.error; }
  else toast('جارٍ التحديث وإعادة التشغيل…');
}
$('updateCheckBtn').addEventListener('click', () => checkUpdate(true));
$('updateInstallBtn').addEventListener('click', installUpdate);
$('updateBannerBtn').addEventListener('click', installUpdate);
document.querySelectorAll('#autoUpdateRow .seg').forEach((b) => b.addEventListener('click', async () => {
  state.autoUpdate = b.dataset.au === '1';
  await window.vd.saveSettings({ autoUpdate: state.autoUpdate });
  renderModel();
}));
