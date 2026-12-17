'use strict';
const { contextBridge, ipcRenderer, webUtils } = require('electron');

contextBridge.exposeInMainWorld('vd', {
  getState: () => ipcRenderer.invoke('get-state'),
  saveSettings: (patch) => ipcRenderer.invoke('save-settings', patch),
  fetch: (raw) => ipcRenderer.invoke('fetch', raw),
  download: (which) => ipcRenderer.invoke('download', which),
  separateCurrent: (arg) => ipcRenderer.invoke('separate-current', arg),
  separateFile: (arg) => ipcRenderer.invoke('separate-file', arg),
  probeFile: (p) => ipcRenderer.invoke('probe-file', p),
  cancel: () => ipcRenderer.invoke('cancel'),
  modelDownload: () => ipcRenderer.invoke('model-download'),
  modelDelete: () => ipcRenderer.invoke('model-delete'),
  pickFolder: () => ipcRenderer.invoke('pick-folder'),
  pickFile: () => ipcRenderer.invoke('pick-file'),
  openFolder: () => ipcRenderer.invoke('open-folder'),
  openFile: (p) => ipcRenderer.invoke('open-file', p),
  revealFile: (p) => ipcRenderer.invoke('reveal-file', p),
  copyText: (t) => ipcRenderer.invoke('copy-text', t),
  readClipboard: () => ipcRenderer.invoke('read-clipboard'),
  historyClear: () => ipcRenderer.invoke('history-clear'),
  updateCheck: () => ipcRenderer.invoke('update-check'),
  updateInstall: () => ipcRenderer.invoke('update-install'),
  pathForFile: (file) => { try { return webUtils.getPathForFile(file); } catch (_) { return file.path || ''; } },
  onProgress: (cb) => ipcRenderer.on('progress', (_e, p) => cb(p)),
});
