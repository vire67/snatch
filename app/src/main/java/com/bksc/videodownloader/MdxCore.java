package com.bksc.videodownloader;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.io.File;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * UVR-MDX-NET Voc FT vocal separation, fully on-device.
 * Model: Ultimate Vocal Remover project (Anjok07 / aufr33), MDX-Net
 * architecture by KUIELab. Parameters from UVR's public model table:
 * n_fft=7680, hop=1024, dim_f=3072, dim_t=256, compensate=1.021.
 * Pure Java DSP (mixed-radix FFT) + ONNX Runtime inference.
 * Streaming chunk overlap-add (25% overlap, Hann blend) so long files
 * do not need to fit in memory.
 */
public final class MdxCore {
    public static final int SAMPLE_RATE = 44100;
    static final int N_FFT = 7680;
    static final int HOP = 1024;
    static final int DIM_F = 3072;
    static final int DIM_T = 256;
    static final int TRIM = N_FFT / 2;
    static final int CHUNK = HOP * (DIM_T - 1);          // 261120
    static final int STEP = CHUNK * 3 / 4;               // 25% overlap
    static final int GEN = CHUNK - 2 * TRIM;
    static final float COMPENSATE = 1.021f;

    public interface FrameReader {
        /** Fill left/right[offset..offset+count) with mix frames starting at framePos. */
        void read(float[] left, float[] right, int offset, int count, long framePos) throws Exception;
    }
    public interface FrameWriter {
        void write(float[] left, float[] right, int count) throws Exception;
    }
    public interface Progress { void on(int chunk, int totalChunks); }

    public static final class Cancelled extends Exception {}

    // ---------------- FFT 7680 = 512 * 15 ----------------
    static final class Fft7680 {
        private final int[] rev = new int[512];
        private final float[] twRe = new float[256], twIm = new float[256]; // W512^k
        private final float[] dft15Re = new float[225], dft15Im = new float[225];
        private final float[] mixRe = new float[15 * 512], mixIm = new float[15 * 512];
        private final float[] bufRe = new float[N_FFT], bufIm = new float[N_FFT];
        private final float[] tmpRe = new float[512], tmpIm = new float[512];

        Fft7680() {
            for (int i = 0; i < 512; i++) rev[i] = Integer.reverse(i) >>> 23;
            for (int k = 0; k < 256; k++) {
                double a = -2 * Math.PI * k / 512;
                twRe[k] = (float) Math.cos(a); twIm[k] = (float) Math.sin(a);
            }
            for (int k = 0; k < 15; k++) for (int n = 0; n < 15; n++) {
                double a = -2 * Math.PI * k * n / 15;
                dft15Re[k * 15 + n] = (float) Math.cos(a);
                dft15Im[k * 15 + n] = (float) Math.sin(a);
            }
            for (int n2 = 0; n2 < 15; n2++) for (int k1 = 0; k1 < 512; k1++) {
                double a = -2 * Math.PI * n2 * k1 / N_FFT;
                mixRe[n2 * 512 + k1] = (float) Math.cos(a);
                mixIm[n2 * 512 + k1] = (float) Math.sin(a);
            }
        }

        private void fft512(float[] re, float[] im) {
            for (int i = 0; i < 512; i++) {
                int j = rev[i];
                if (j > i) {
                    float t = re[i]; re[i] = re[j]; re[j] = t;
                    t = im[i]; im[i] = im[j]; im[j] = t;
                }
            }
            for (int len = 2; len <= 512; len <<= 1) {
                int half = len >> 1, step = 512 / len;
                for (int i = 0; i < 512; i += len) {
                    for (int k = 0; k < half; k++) {
                        float wr = twRe[k * step], wi = twIm[k * step];
                        int a = i + k, b = a + half;
                        float xr = re[b] * wr - im[b] * wi;
                        float xi = re[b] * wi + im[b] * wr;
                        re[b] = re[a] - xr; im[b] = im[a] - xi;
                        re[a] += xr; im[a] += xi;
                    }
                }
            }
        }

        /** In-place forward FFT, length 7680. */
        void forward(float[] re, float[] im) {
            // Stage 1: 15 x FFT512 over n1 (stride 15), twiddle W_N^(n2*k1),
            // store intermediate as buf[k1*15 + n2].
            for (int n2 = 0; n2 < 15; n2++) {
                for (int n1 = 0; n1 < 512; n1++) {
                    tmpRe[n1] = re[n1 * 15 + n2];
                    tmpIm[n1] = im[n1 * 15 + n2];
                }
                fft512(tmpRe, tmpIm);
                int base = n2 * 512;
                for (int k1 = 0; k1 < 512; k1++) {
                    float wr = mixRe[base + k1], wi = mixIm[base + k1];
                    bufRe[k1 * 15 + n2] = tmpRe[k1] * wr - tmpIm[k1] * wi;
                    bufIm[k1 * 15 + n2] = tmpRe[k1] * wi + tmpIm[k1] * wr;
                }
            }
            // Stage 2: 512 x DFT15 over n2 -> out[k1 + 512*k2]
            for (int k1 = 0; k1 < 512; k1++) {
                int base = k1 * 15;
                for (int k2 = 0; k2 < 15; k2++) {
                    float sr = 0, si = 0;
                    int m = k2 * 15;
                    for (int n2 = 0; n2 < 15; n2++) {
                        float xr = bufRe[base + n2], xi = bufIm[base + n2];
                        float wr = dft15Re[m + n2], wi = dft15Im[m + n2];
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
    static final class Stft {
        private final Fft7680 fft = new Fft7680();
        private final float[] window = new float[N_FFT];
        private final float[] invScale = new float[CHUNK];
        private final float[] padded = new float[CHUNK + N_FFT];
        private final float[] acc = new float[CHUNK + N_FFT];
        private final float[] fre = new float[N_FFT], fim = new float[N_FFT];

        Stft() {
            for (int i = 0; i < N_FFT; i++)
                window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N_FFT));
            float[] env = new float[CHUNK + N_FFT];
            for (int t = 0; t < DIM_T; t++) {
                int start = t * HOP;
                for (int n = 0; n < N_FFT; n++) env[start + n] += window[n] * window[n];
            }
            for (int i = 0; i < CHUNK; i++) {
                float w = env[TRIM + i];
                invScale[i] = w < 1e-8f ? 0 : 1f / w;
            }
        }

        /** spectrum layout: [Lr, Li, Rr, Ri] each [DIM_F][DIM_T] */
        void forward(float[] left, float[] right, float[] spectrum) {
            writeChannel(spectrum, 0, left);
            writeChannel(spectrum, 2, right);
        }
        void inverse(float[] spectrum, float[] left, float[] right) {
            readChannel(spectrum, 0, left);
            readChannel(spectrum, 2, right);
        }

        private void writeChannel(float[] spectrum, int complexBase, float[] samples) {
            System.arraycopy(samples, 0, padded, TRIM, CHUNK);
            for (int i = 0; i < TRIM; i++) {
                padded[i] = samples[TRIM - i];
                padded[TRIM + CHUNK + i] = samples[CHUNK - 2 - i];
            }
            int realBase = complexBase * DIM_F * DIM_T;
            int imagBase = realBase + DIM_F * DIM_T;
            for (int t = 0; t < DIM_T; t++) {
                int start = t * HOP;
                for (int n = 0; n < N_FFT; n++) {
                    fre[n] = padded[start + n] * window[n];
                    fim[n] = 0;
                }
                fft.forward(fre, fim);
                for (int f = 0; f < DIM_F; f++) {
                    int off = f * DIM_T + t;
                    spectrum[realBase + off] = fre[f];
                    spectrum[imagBase + off] = fim[f];
                }
            }
        }

        private void readChannel(float[] spectrum, int complexBase, float[] output) {
            java.util.Arrays.fill(acc, 0);
            int realBase = complexBase * DIM_F * DIM_T;
            int imagBase = realBase + DIM_F * DIM_T;
            for (int t = 0; t < DIM_T; t++) {
                java.util.Arrays.fill(fre, 0);
                java.util.Arrays.fill(fim, 0);
                for (int f = 0; f < DIM_F; f++) {
                    int off = f * DIM_T + t;
                    float r = spectrum[realBase + off];
                    float i = spectrum[imagBase + off];
                    fre[f] = r; fim[f] = i;
                    if (f > 0) { fre[N_FFT - f] = r; fim[N_FFT - f] = -i; }
                }
                // Real IFFT via forward FFT of conjugate-symmetric spectrum:
                // ifft(x)[n] = conj(fft(conj(x))[n]) / N, and x hermitian here,
                // so result[n] = fft(x)[N-n] real / N.
                fft.forward(fre, fim);
                int start = t * HOP;
                acc[start] += (fre[0] / N_FFT) * window[0];
                for (int n = 1; n < N_FFT; n++)
                    acc[start + n] += (fre[N_FFT - n] / N_FFT) * window[n];
            }
            for (int i = 0; i < CHUNK; i++) output[i] = acc[TRIM + i] * invScale[i];
        }
    }

    // ---------- streaming windowed-sinc resampler (stereo float) ----------
    public static final class Resampler {
        private final double ratio; // input frames per output frame
        private final int radius = 16;
        private float[] bufL = new float[1 << 16], bufR = new float[1 << 16];
        private long bufStart = 0;   // absolute input frame index of buf[0]
        private int bufLen = 0;
        private long totalIn = 0;
        private double nextOut = 0;  // absolute input position of next output
        private final double cutoff;

        public Resampler(int inRate, int outRate) {
            ratio = (double) inRate / outRate;
            cutoff = Math.min(1.0, 1.0 / ratio) * 0.95;
        }
        public interface Sink { void put(float l, float r) throws Exception; }

        public void push(float[] l, float[] r, int count, Sink sink) throws Exception {
            ensure(count);
            System.arraycopy(l, 0, bufL, bufLen, count);
            System.arraycopy(r, 0, bufR, bufLen, count);
            bufLen += count;
            totalIn += count;
            emit(sink, false);
            compact();
        }
        public void finish(Sink sink) throws Exception { emit(sink, true); }

        private void ensure(int add) {
            if (bufLen + add <= bufL.length) return;
            int cap = Math.max(bufL.length * 2, bufLen + add);
            float[] nl = new float[cap], nr = new float[cap];
            System.arraycopy(bufL, 0, nl, 0, bufLen);
            System.arraycopy(bufR, 0, nr, 0, bufLen);
            bufL = nl; bufR = nr;
        }
        private void compact() {
            long keepFrom = (long) Math.floor(nextOut) - radius - 2;
            int drop = (int) Math.min(bufLen, Math.max(0, keepFrom - bufStart));
            if (drop > 8192) {
                System.arraycopy(bufL, drop, bufL, 0, bufLen - drop);
                System.arraycopy(bufR, drop, bufR, 0, bufLen - drop);
                bufLen -= drop;
                bufStart += drop;
            }
        }
        private void emit(Sink sink, boolean flush) throws Exception {
            while (true) {
                long center = (long) Math.floor(nextOut);
                if (!flush && center + radius >= totalIn) break;
                if (flush && nextOut >= totalIn) break;
                double frac = nextOut - center;
                double sumL = 0, sumR = 0, norm = 0;
                for (int k = -radius + 1; k <= radius; k++) {
                    long idx = center + k;
                    double x = frac - k;
                    double w = sinc(x * cutoff) * blackman(x / radius);
                    float sl = 0, sr = 0;
                    long local = idx - bufStart;
                    if (local >= 0 && local < bufLen) {
                        sl = bufL[(int) local];
                        sr = bufR[(int) local];
                    }
                    sumL += sl * w;
                    sumR += sr * w;
                    norm += w;
                }
                if (norm != 0) { sumL /= norm; sumR /= norm; }
                sink.put((float) sumL, (float) sumR);
                nextOut += ratio;
            }
        }
        private static double sinc(double x) {
            if (Math.abs(x) < 1e-9) return 1;
            double px = Math.PI * x;
            return Math.sin(px) / px;
        }
        private static double blackman(double x) {
            if (Math.abs(x) >= 1) return 0;
            double a = Math.PI * (x + 1);
            return 0.42 - 0.5 * Math.cos(a) + 0.08 * Math.cos(2 * a);
        }
    }

    private static float[] hann(int length) {
        float[] w = new float[length];
        if (length <= 1) { java.util.Arrays.fill(w, 1); return w; }
        for (int i = 0; i < length; i++)
            w[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (length - 1)));
        return w;
    }

    /**
     * Separate vocals (instrumental=false) or instrumental (true = mix - vocals).
     * Input is 44.1kHz stereo via reader; output written in order, frameCount frames.
     */
    public static void separate(File modelFile, long frameCount, FrameReader reader,
                                FrameWriter writer, boolean instrumental,
                                Progress progress, AtomicBoolean cancel) throws Exception {
        if (frameCount <= 0) throw new IllegalArgumentException("empty audio");
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
        opts.setIntraOpNumThreads(threads);
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        try (OrtSession session = env.createSession(modelFile.getAbsolutePath(), opts)) {
            String inputName = session.getInputNames().iterator().next();
            Stft stft = new Stft();
            float[] spectrum = new float[4 * DIM_F * DIM_T];
            float[] chunkL = new float[CHUNK], chunkR = new float[CHUNK];
            float[] waveL = new float[CHUNK], waveR = new float[CHUNK];
            float[] accL = new float[CHUNK], accR = new float[CHUNK];
            float[] divider = new float[CHUNK];
            float[] fullWindow = hann(CHUNK);
            int overlap = CHUNK - STEP;
            long end = TRIM + frameCount;
            long paddedEnd = end + GEN + TRIM - (frameCount % GEN);
            int totalChunks = (int) ((end + STEP - 1) / STEP);
            long[] shape = {1, 4, DIM_F, DIM_T};
            if (progress != null) progress.on(0, totalChunks);
            for (int index = 0; index < totalChunks; index++) {
                if (cancel != null && cancel.get()) throw new Cancelled();
                long start = (long) index * STEP;
                int keep = index == 0 ? 0 : overlap;
                long firstNew = Math.max(start + keep, TRIM);
                long lastNew = Math.min(start + CHUNK, end);
                if (lastNew > firstNew) {
                    reader.read(chunkL, chunkR, (int) (firstNew - start),
                            (int) (lastNew - firstNew), firstNew - TRIM);
                }
                stft.forward(chunkL, chunkR, spectrum);
                // UVR zeroes the lowest 3 frequency bins before inference.
                for (int c = 0; c < 4; c++)
                    java.util.Arrays.fill(spectrum, c * DIM_F * DIM_T,
                            c * DIM_F * DIM_T + 3 * DIM_T, 0);
                float[] predicted;
                try (OnnxTensor input = OnnxTensor.createTensor(env,
                        FloatBuffer.wrap(spectrum), shape);
                     OrtSession.Result result = session.run(
                             Collections.singletonMap(inputName, input))) {
                    FloatBuffer out = ((OnnxTensor) result.get(0)).getFloatBuffer();
                    predicted = new float[4 * DIM_F * DIM_T];
                    out.get(predicted);
                }
                if (cancel != null && cancel.get()) throw new Cancelled();
                stft.inverse(predicted, waveL, waveR);
                int actual = (int) Math.min(CHUNK, paddedEnd - start);
                float[] window = actual == CHUNK ? fullWindow : hann(actual);
                int localStart = (int) Math.max(0, TRIM - start);
                int localEnd = (int) Math.min(actual, end - start);
                for (int i = localStart; i < localEnd; i++) {
                    float w = window[i];
                    accL[i] += waveL[i] * COMPENSATE * w;
                    accR[i] += waveR[i] * COMPENSATE * w;
                    divider[i] += w;
                }
                int finish = Math.min(STEP, localEnd);
                for (int i = localStart; i < finish; i++) {
                    float d = divider[i];
                    float scale = d < 1e-8f ? 0 : 1f / d;
                    int off = i - localStart;
                    float vl = accL[i] * scale, vr = accR[i] * scale;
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
                if (finish > localStart) writer.write(waveL, waveR, finish - localStart);
                if (progress != null) progress.on(index + 1, totalChunks);
            }
        } finally {
            opts.close();
        }
    }

    private static void retain(float[] buf, int overlap) {
        System.arraycopy(buf, STEP, buf, 0, overlap);
        java.util.Arrays.fill(buf, overlap, buf.length, 0);
    }
}
