'use strict';
/**
 * Vocal-separation pipeline (desktop equivalent of AudioEngine.java):
 * decode any audio/video -> 44.1kHz stereo float raw (ffmpeg) -> MDX-Net
 * (mdx.js) -> M4A (AAC 256kbps) / WAV, or remux into the original video
 * untouched. Nothing is uploaded; the model is downloaded once and its
 * SHA-256 verified, exactly like the Android app.
 */
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');
const engine = require('./engine');
const mdx = require('./mdx');

const MODEL_NAME = 'UVR-MDX-NET-Voc_FT.onnx';
const MODEL_SIZE = 66762490;
const MODEL_SHA256 = '534b2070fcc7df514b13ef660dc8cbb328679c2374d04354a5c42bb14ecce111';
const MODEL_URLS = [
  'https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/' + MODEL_NAME,
  'https://huggingface.co/Anjok/model-repo/resolve/main/' + MODEL_NAME,
];

function modelPath(modelsDir) { return path.join(modelsDir, MODEL_NAME); }
function modelReady(modelsDir) {
  try { return fs.statSync(modelPath(modelsDir)).size === MODEL_SIZE; } catch (_) { return false; }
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
/** Download (once) and verify the model. Returns the verified file. */
async function ensureModel(modelsDir, onProgress, signal) {
  fs.mkdirSync(modelsDir, { recursive: true });
  const dest = modelPath(modelsDir);
  if (modelReady(modelsDir)) {
    if (onProgress) onProgress({ done: 1, total: 2, stage: 'أتحقق من بصمة النموذج…' });
    if ((await sha256File(dest)) === MODEL_SHA256) return dest;
    try { fs.unlinkSync(dest); } catch (_) {}
  }
  let last = null;
  for (const url of MODEL_URLS) {
    const part = dest + '.part';
    try {
      await engine.downloadToFile(url, part,
        (done, total) => { if (onProgress) onProgress({ done, total: total > 0 ? total : MODEL_SIZE, stage: 'أنزّل نموذج حذف الموسيقى (مرة واحدة)' }); },
        signal);
      if (onProgress) onProgress({ done: 1, total: 2, stage: 'أتحقق من بصمة النموذج…' });
      if (fs.statSync(part).size === MODEL_SIZE && (await sha256File(part)) === MODEL_SHA256) {
        fs.renameSync(part, dest);
        return dest;
      }
      try { fs.unlinkSync(part); } catch (_) {}
      throw new Error('بصمة النموذج ما طابقت، حذفت النسخة الناقصة');
    } catch (e) {
      if (e.message === 'CANCELLED') throw e;
      last = e;
    }
  }
  throw new Error('تعذر تنزيل النموذج: ' + (last ? last.message : ''));
}

function probeHasVideo(ffmpegPath, src) {
  return new Promise((resolve) => {
    const child = spawn(ffmpegPath, ['-hide_banner', '-i', src], { windowsHide: true });
    let err = '';
    child.stderr.on('data', (d) => { err += d.toString(); });
    child.on('error', () => resolve(false));
    child.on('close', () => resolve(/Stream #\d+:\d+.*: Video:/.test(err)));
  });
}
function gainForPeak(peak) {
  if (peak <= 0) return 1;
  let g = 0.89 / peak;              // target -1 dBFS peak (same as Android)
  if (g > 2.0) g = 2.0;             // gentle boost cap (+6 dB)
  return g;
}

/**
 * mode: 0 vocals audio, 1 instrumental audio, 2 video with clean audio.
 * opts: { srcFile, destDir, baseName, format: 'm4a'|'wav', ffmpegPath,
 *         modelsDir, onProgress({done,total,stage}), signal }
 * Returns output file path.
 */
async function separateFile(opts) {
  const { srcFile, destDir, ffmpegPath, modelsDir, onProgress, signal } = opts;
  const mode = opts.mode;
  const format = opts.format === 'wav' ? 'wav' : 'm4a';
  const progress = (stage, done, total) => { if (onProgress) onProgress({ stage, done: done || 0, total: total == null ? -1 : total }); };
  fs.mkdirSync(destDir, { recursive: true });
  const tmpDir = fs.mkdtempSync(path.join(destDir, '.sep-'));
  try {
    const model = await ensureModel(modelsDir, onProgress, signal);

    // 1) decode -> raw float32 interleaved 44.1k stereo
    progress('أفك ترميز الصوت…');
    const rawIn = path.join(tmpDir, 'in.raw');
    await engine.runFfmpeg(ffmpegPath,
      ['-y', '-i', srcFile, '-vn', '-ac', '2', '-ar', String(mdx.SAMPLE_RATE), '-f', 'f32le', rawIn],
      { signal });
    const frames = Math.floor(fs.statSync(rawIn).size / 8);
    if (frames < mdx.SAMPLE_RATE / 4) throw new Error('المقطع قصير جدًا أو الصوت فاضي');

    // 2) MDX separation, streaming raw -> raw
    const rawOut = path.join(tmpDir, 'out.raw');
    const inFd = fs.openSync(rawIn, 'r');
    const outFd = fs.openSync(rawOut, 'w');
    let peak = 0, written = 0;
    const readBuf = Buffer.alloc(1 << 18);
    const reader = (left, right, offset, count, framePos) => {
      let done = 0;
      while (done < count) {
        const chunk = Math.min(count - done, readBuf.length / 8);
        fs.readSync(inFd, readBuf, 0, chunk * 8, (framePos + done) * 8);
        for (let i = 0; i < chunk; i++) {
          left[offset + done + i] = readBuf.readFloatLE(i * 8);
          right[offset + done + i] = readBuf.readFloatLE(i * 8 + 4);
        }
        done += chunk;
      }
    };
    const writeBuf = Buffer.alloc(1 << 18);
    const writer = (left, right, count) => {
      let done = 0;
      while (done < count) {
        const chunk = Math.min(count - done, writeBuf.length / 8);
        for (let i = 0; i < chunk; i++) {
          const l = left[done + i], r = right[done + i];
          const a = Math.max(Math.abs(l), Math.abs(r));
          if (a > peak) peak = a;
          writeBuf.writeFloatLE(l, i * 8);
          writeBuf.writeFloatLE(r, i * 8 + 4);
        }
        fs.writeSync(outFd, writeBuf, 0, chunk * 8);
        done += chunk;
      }
      written += count;
    };
    try {
      await mdx.separate(model, frames, reader, writer, mode === 1,
        (chunk, total) => progress(mode === 1 ? 'أعزل الموسيقى…' : 'أعزل الصوت البشري عن الموسيقى…', chunk, total),
        signal);
    } finally {
      fs.closeSync(inFd); fs.closeSync(outFd);
    }
    if (written === 0) throw new Error('المعالجة ما أنتجت صوت');

    // 3) encode clean audio (peak gain like Android)
    const gain = gainForPeak(peak);
    const base = engine.safeName(opts.baseName || path.basename(srcFile, path.extname(srcFile)));
    const unique = (name) => {
      let p = path.join(destDir, name);
      if (!fs.existsSync(p)) return p;
      const ext = path.extname(name), stem = name.slice(0, name.length - ext.length);
      for (let i = 2; ; i++) { p = path.join(destDir, stem + ' (' + i + ')' + ext); if (!fs.existsSync(p)) return p; }
    };
    const encodeArgs = (outFile, fmt) => {
      const args = ['-y', '-f', 'f32le', '-ac', '2', '-ar', String(mdx.SAMPLE_RATE), '-i', rawOut];
      if (Math.abs(gain - 1) > 0.001) args.push('-af', 'volume=' + gain.toFixed(4));
      if (fmt === 'wav') args.push('-c:a', 'pcm_s16le');
      else args.push('-c:a', 'aac', '-b:a', '256k');
      args.push(outFile);
      return args;
    };

    if (mode === 2) {
      // video with clean audio: original video track untouched + clean AAC
      if (!(await probeHasVideo(ffmpegPath, srcFile)))
        throw new Error('الملف ما فيه فيديو. جرّب «صوت فقط بدون موسيقى».');
      progress('أجهّز الصوت النظيف…');
      const cleanM4a = path.join(tmpDir, 'clean.m4a');
      await engine.runFfmpeg(ffmpegPath, encodeArgs(cleanM4a, 'm4a'), { signal });
      progress('أركّب الصوت النظيف على الفيديو…');
      const outMp4 = unique(base + ' - بدون موسيقى.mp4');
      try {
        await engine.runFfmpeg(ffmpegPath,
          ['-y', '-i', srcFile, '-i', cleanM4a, '-map', '0:v:0', '-map', '1:a:0',
           '-c', 'copy', '-shortest', '-movflags', '+faststart', outMp4],
          { signal });
        return outMp4;
      } catch (e) {
        if (e.message === 'CANCELLED') throw e;
        // e.g. VP9/WebM source cannot go into MP4 untouched -> MKV keeps it lossless
        try { fs.unlinkSync(outMp4); } catch (_) {}
        const outMkv = unique(base + ' - بدون موسيقى.mkv');
        await engine.runFfmpeg(ffmpegPath,
          ['-y', '-i', srcFile, '-i', cleanM4a, '-map', '0:v:0', '-map', '1:a:0',
           '-c', 'copy', '-shortest', outMkv],
          { signal });
        return outMkv;
      }
    }

    const label = mode === 1 ? 'موسيقى فقط' : 'بدون موسيقى';
    const outFile = unique(base + ' - ' + label + '.' + format);
    progress('أصدّر الصوت بجودة عالية…');
    await engine.runFfmpeg(ffmpegPath, encodeArgs(outFile, format), { signal });
    return outFile;
  } finally {
    try { fs.rmSync(tmpDir, { recursive: true, force: true }); } catch (_) {}
  }
}

module.exports = {
  MODEL_NAME, MODEL_SIZE, MODEL_SHA256, MODEL_URLS,
  modelPath, modelReady, ensureModel, probeHasVideo, separateFile,
};
