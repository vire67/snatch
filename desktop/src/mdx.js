'use strict';
/**
 * UVR-MDX-NET Voc FT vocal separation — faithful JS port of MdxCore.java.
 * Model: Ultimate Vocal Remover project (Anjok07 / aufr33), MDX-Net by
 * KUIELab. Parameters from UVR's public model table:
 * n_fft=7680, hop=1024, dim_f=3072, dim_t=256, compensate=1.021.
 * Pure-JS DSP (mixed-radix FFT 7680 = 512*15) + ONNX Runtime inference.
 * Streaming chunk overlap-add (25% overlap, Hann blend).
 */
const SAMPLE_RATE = 44100;
const N_FFT = 7680, HOP = 1024, DIM_F = 3072, DIM_T = 256;
const TRIM = N_FFT / 2;
const CHUNK = HOP * (DIM_T - 1);        // 261120
const STEP = CHUNK * 3 / 4;             // 25% overlap
const GEN = CHUNK - 2 * TRIM;
const COMPENSATE = 1.021;

// ---------------- FFT 7680 = 512 * 15 ----------------
class Fft7680 {
  constructor() {
    this.rev = new Int32Array(512);
    for (let i = 0; i < 512; i++) {
      let r = 0, x = i;
      for (let b = 0; b < 9; b++) { r = (r << 1) | (x & 1); x >>= 1; }
      this.rev[i] = r;
    }
    this.twRe = new Float32Array(256); this.twIm = new Float32Array(256);
    for (let k = 0; k < 256; k++) {
      const a = -2 * Math.PI * k / 512;
      this.twRe[k] = Math.cos(a); this.twIm[k] = Math.sin(a);
    }
    this.dft15Re = new Float32Array(225); this.dft15Im = new Float32Array(225);
    for (let k = 0; k < 15; k++) for (let n = 0; n < 15; n++) {
      const a = -2 * Math.PI * k * n / 15;
      this.dft15Re[k * 15 + n] = Math.cos(a);
      this.dft15Im[k * 15 + n] = Math.sin(a);
    }
    this.mixRe = new Float32Array(15 * 512); this.mixIm = new Float32Array(15 * 512);
    for (let n2 = 0; n2 < 15; n2++) for (let k1 = 0; k1 < 512; k1++) {
      const a = -2 * Math.PI * n2 * k1 / N_FFT;
      this.mixRe[n2 * 512 + k1] = Math.cos(a);
      this.mixIm[n2 * 512 + k1] = Math.sin(a);
    }
    this.bufRe = new Float32Array(N_FFT); this.bufIm = new Float32Array(N_FFT);
    this.tmpRe = new Float32Array(512); this.tmpIm = new Float32Array(512);
  }
  fft512(re, im) {
    const rev = this.rev, twRe = this.twRe, twIm = this.twIm;
    for (let i = 0; i < 512; i++) {
      const j = rev[i];
      if (j > i) {
        let t = re[i]; re[i] = re[j]; re[j] = t;
        t = im[i]; im[i] = im[j]; im[j] = t;
      }
    }
    for (let len = 2; len <= 512; len <<= 1) {
      const half = len >> 1, step = 512 / len;
      for (let i = 0; i < 512; i += len) {
        for (let k = 0; k < half; k++) {
          const wr = twRe[k * step], wi = twIm[k * step];
          const a = i + k, b = a + half;
          const xr = re[b] * wr - im[b] * wi;
          const xi = re[b] * wi + im[b] * wr;
          re[b] = re[a] - xr; im[b] = im[a] - xi;
          re[a] += xr; im[a] += xi;
        }
      }
    }
  }
  /** In-place forward FFT, length 7680. */
  forward(re, im) {
    const { tmpRe, tmpIm, bufRe, bufIm, mixRe, mixIm, dft15Re, dft15Im } = this;
    for (let n2 = 0; n2 < 15; n2++) {
      for (let n1 = 0; n1 < 512; n1++) {
        tmpRe[n1] = re[n1 * 15 + n2];
        tmpIm[n1] = im[n1 * 15 + n2];
      }
      this.fft512(tmpRe, tmpIm);
      const base = n2 * 512;
      for (let k1 = 0; k1 < 512; k1++) {
        const wr = mixRe[base + k1], wi = mixIm[base + k1];
        bufRe[k1 * 15 + n2] = tmpRe[k1] * wr - tmpIm[k1] * wi;
        bufIm[k1 * 15 + n2] = tmpRe[k1] * wi + tmpIm[k1] * wr;
      }
    }
    for (let k1 = 0; k1 < 512; k1++) {
      const base = k1 * 15;
      for (let k2 = 0; k2 < 15; k2++) {
        let sr = 0, si = 0;
        const m = k2 * 15;
        for (let n2 = 0; n2 < 15; n2++) {
          const xr = bufRe[base + n2], xi = bufIm[base + n2];
          const wr = dft15Re[m + n2], wi = dft15Im[m + n2];
          sr += xr * wr - xi * wi;
          si += xr * wi + xi * wr;
        }
        re[k1 + 512 * k2] = sr;
        im[k1 + 512 * k2] = si;
      }
    }
  }
}

// ---------------- STFT / ISTFT ----------------
class Stft {
  constructor() {
    this.fft = new Fft7680();
    this.window = new Float32Array(N_FFT);
    for (let i = 0; i < N_FFT; i++)
      this.window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N_FFT);
    this.invScale = new Float32Array(CHUNK);
    const env = new Float32Array(CHUNK + N_FFT);
    for (let t = 0; t < DIM_T; t++) {
      const start = t * HOP;
      for (let n = 0; n < N_FFT; n++) env[start + n] += this.window[n] * this.window[n];
    }
    for (let i = 0; i < CHUNK; i++) {
      const w = env[TRIM + i];
      this.invScale[i] = w < 1e-8 ? 0 : 1 / w;
    }
    this.padded = new Float32Array(CHUNK + N_FFT);
    this.acc = new Float32Array(CHUNK + N_FFT);
    this.fre = new Float32Array(N_FFT);
    this.fim = new Float32Array(N_FFT);
  }
  /** spectrum layout: [Lr, Li, Rr, Ri] each [DIM_F][DIM_T] */
  forward(left, right, spectrum) {
    this.writeChannel(spectrum, 0, left);
    this.writeChannel(spectrum, 2, right);
  }
  inverse(spectrum, left, right) {
    this.readChannel(spectrum, 0, left);
    this.readChannel(spectrum, 2, right);
  }
  writeChannel(spectrum, complexBase, samples) {
    const { padded, window, fre, fim } = this;
    padded.set(samples.subarray(0, CHUNK), TRIM);
    for (let i = 0; i < TRIM; i++) {
      padded[i] = samples[TRIM - i];
      padded[TRIM + CHUNK + i] = samples[CHUNK - 2 - i];
    }
    const realBase = complexBase * DIM_F * DIM_T;
    const imagBase = realBase + DIM_F * DIM_T;
    for (let t = 0; t < DIM_T; t++) {
      const start = t * HOP;
      for (let n = 0; n < N_FFT; n++) { fre[n] = padded[start + n] * window[n]; fim[n] = 0; }
      this.fft.forward(fre, fim);
      for (let f = 0; f < DIM_F; f++) {
        const off = f * DIM_T + t;
        spectrum[realBase + off] = fre[f];
        spectrum[imagBase + off] = fim[f];
      }
    }
  }
  readChannel(spectrum, complexBase, output) {
    const { acc, window, fre, fim, invScale } = this;
    acc.fill(0);
    const realBase = complexBase * DIM_F * DIM_T;
    const imagBase = realBase + DIM_F * DIM_T;
    for (let t = 0; t < DIM_T; t++) {
      fre.fill(0); fim.fill(0);
      for (let f = 0; f < DIM_F; f++) {
        const off = f * DIM_T + t;
        const r = spectrum[realBase + off];
        const i = spectrum[imagBase + off];
        fre[f] = r; fim[f] = i;
        if (f > 0) { fre[N_FFT - f] = r; fim[N_FFT - f] = -i; }
      }
      // Real IFFT via forward FFT of hermitian spectrum (same trick as Java).
      this.fft.forward(fre, fim);
      const start = t * HOP;
      acc[start] += (fre[0] / N_FFT) * window[0];
      for (let n = 1; n < N_FFT; n++)
        acc[start + n] += (fre[N_FFT - n] / N_FFT) * window[n];
    }
    for (let i = 0; i < CHUNK; i++) output[i] = acc[TRIM + i] * invScale[i];
  }
}

function hann(length) {
  const w = new Float32Array(length);
  if (length <= 1) { w.fill(1); return w; }
  for (let i = 0; i < length; i++) w[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (length - 1));
  return w;
}
function retain(buf, overlap) {
  buf.copyWithin(0, STEP, STEP + overlap);
  buf.fill(0, overlap);
}

/**
 * Separate vocals (instrumental=false) or instrumental (true = mix - vocals).
 * reader(left,right,offset,count,framePos): fill mix frames (44.1k stereo).
 * writer(left,right,count): receive output frames in order.
 * signal: AbortSignal for cancellation. onProgress(chunk,totalChunks).
 */
async function separate(modelFile, frameCount, reader, writer, instrumental, onProgress, signal) {
  if (frameCount <= 0) throw new Error('الصوت فاضي');
  let ort;
  try { ort = require('onnxruntime-node'); }
  catch (e) { throw new Error('مكوّن حذف الموسيقى (ONNX Runtime) غير متاح في هذه النسخة: ' + e.message); }
  const threads = Math.max(1, Math.min(4, require('os').cpus().length));
  const session = await ort.InferenceSession.create(modelFile, {
    executionProviders: ['cpu'],
    intraOpNumThreads: threads,
    graphOptimizationLevel: 'all',
  });
  try {
    const inputName = session.inputNames[0];
    const stft = new Stft();
    const spectrum = new Float32Array(4 * DIM_F * DIM_T);
    const chunkL = new Float32Array(CHUNK), chunkR = new Float32Array(CHUNK);
    const waveL = new Float32Array(CHUNK), waveR = new Float32Array(CHUNK);
    const accL = new Float32Array(CHUNK), accR = new Float32Array(CHUNK);
    const divider = new Float32Array(CHUNK);
    const fullWindow = hann(CHUNK);
    const overlap = CHUNK - STEP;
    const end = TRIM + frameCount;
    const paddedEnd = end + GEN + TRIM - (frameCount % GEN);
    const totalChunks = Math.ceil(end / STEP);
    if (onProgress) onProgress(0, totalChunks);
    for (let index = 0; index < totalChunks; index++) {
      if (signal && signal.aborted) throw new Error('CANCELLED');
      const start = index * STEP;
      const keep = index === 0 ? 0 : overlap;
      const firstNew = Math.max(start + keep, TRIM);
      const lastNew = Math.min(start + CHUNK, end);
      if (lastNew > firstNew) {
        reader(chunkL, chunkR, firstNew - start, lastNew - firstNew, firstNew - TRIM);
      }
      stft.forward(chunkL, chunkR, spectrum);
      // UVR zeroes the lowest 3 frequency bins before inference.
      for (let c = 0; c < 4; c++)
        spectrum.fill(0, c * DIM_F * DIM_T, c * DIM_F * DIM_T + 3 * DIM_T);
      const input = new ort.Tensor('float32', spectrum, [1, 4, DIM_F, DIM_T]);
      const result = await session.run({ [inputName]: input });
      const predicted = result[session.outputNames[0]].data;
      if (signal && signal.aborted) throw new Error('CANCELLED');
      stft.inverse(predicted, waveL, waveR);
      const actual = Math.min(CHUNK, paddedEnd - start);
      const window = actual === CHUNK ? fullWindow : hann(actual);
      const localStart = Math.max(0, TRIM - start);
      const localEnd = Math.min(actual, end - start);
      for (let i = localStart; i < localEnd; i++) {
        const w = window[i];
        accL[i] += waveL[i] * COMPENSATE * w;
        accR[i] += waveR[i] * COMPENSATE * w;
        divider[i] += w;
      }
      const finish = Math.min(STEP, localEnd);
      for (let i = localStart; i < finish; i++) {
        const d = divider[i];
        const scale = d < 1e-8 ? 0 : 1 / d;
        const off = i - localStart;
        const vl = accL[i] * scale, vr = accR[i] * scale;
        if (instrumental) {
          waveL[off] = chunkL[i] - vl;
          waveR[off] = chunkR[i] - vr;
        } else {
          waveL[off] = vl;
          waveR[off] = vr;
        }
      }
      retain(chunkL, overlap); retain(chunkR, overlap);
      retain(accL, overlap); retain(accR, overlap); retain(divider, overlap);
      if (finish > localStart) writer(waveL, waveR, finish - localStart);
      if (onProgress) onProgress(index + 1, totalChunks);
      // Yield so cancellation/IPC stays responsive between heavy chunks.
      await new Promise((r) => setImmediate(r));
    }
  } finally {
    try { await session.release(); } catch (_) {}
  }
}

module.exports = { SAMPLE_RATE, CHUNK, STEP, separate, Stft, Fft7680 };
