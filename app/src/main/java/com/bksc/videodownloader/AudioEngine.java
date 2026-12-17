package com.bksc.videodownloader;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * On-device audio pipeline for vocal separation:
 * decode any audio/video file -> 44.1kHz stereo float raw -> MDX-Net ->
 * M4A (AAC 256kbps) / WAV, or remux into the original video untouched.
 * Nothing is uploaded anywhere; the model is downloaded once and verified.
 */
public final class AudioEngine {
    public static final String MODEL_NAME = "UVR-MDX-NET-Voc_FT.onnx";
    public static final long MODEL_SIZE = 66762490L;
    public static final String MODEL_SHA256 =
            "534b2070fcc7df514b13ef660dc8cbb328679c2374d04354a5c42bb14ecce111";
    static final String[] MODEL_URLS = {
            "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/" + MODEL_NAME,
            "https://huggingface.co/Anjok/model-repo/resolve/main/" + MODEL_NAME
    };

    public interface Progress { void on(long done, long total, String stage); }

    public static File modelFile(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "models");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, MODEL_NAME);
    }
    public static boolean modelReady(Context ctx) {
        File f = modelFile(ctx);
        return f.exists() && f.length() == MODEL_SIZE;
    }
    public static boolean deleteModel(Context ctx) {
        return modelFile(ctx).delete();
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            byte[] buf = new byte[262144];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** Download (once) and verify the model. Returns the verified file. */
    public static File ensureModel(Context ctx, Progress progress, AtomicBoolean cancel) throws Exception {
        File dest = modelFile(ctx);
        if (dest.exists() && dest.length() == MODEL_SIZE) {
            if (progress != null) progress.on(1, 2, "أتحقق من بصمة النموذج…");
            if (MODEL_SHA256.equals(sha256(dest))) return dest;
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
        }
        Exception last = null;
        for (String url : MODEL_URLS) {
            try {
                downloadModel(url, dest, progress, cancel);
                if (progress != null) progress.on(1, 2, "أتحقق من بصمة النموذج…");
                if (dest.length() == MODEL_SIZE && MODEL_SHA256.equals(sha256(dest)))
                    return dest;
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                throw new Exception("بصمة النموذج ما طابقت، حذفت النسخة الناقصة");
            } catch (MdxCore.Cancelled c) {
                throw c;
            } catch (Exception e) {
                last = e;
            }
        }
        throw new Exception("تعذر تنزيل النموذج: " + (last == null ? "" : last.getMessage()));
    }

    private static void downloadModel(String url, File dest, Progress progress,
                                      AtomicBoolean cancel) throws Exception {
        File part = new File(dest.getParentFile(), MODEL_NAME + ".part");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36");
        int code = c.getResponseCode();
        if (code >= 400) { c.disconnect(); throw new Exception("HTTP " + code); }
        long total = c.getContentLengthLong();
        if (total <= 0) total = MODEL_SIZE;
        try (InputStream in = new BufferedInputStream(c.getInputStream());
             OutputStream out = new BufferedOutputStream(new FileOutputStream(part))) {
            byte[] buf = new byte[262144];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancel != null && cancel.get()) {
                    out.close();
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    throw new MdxCore.Cancelled();
                }
                out.write(buf, 0, n);
                done += n;
                if (progress != null) progress.on(done, total, "أنزّل نموذج حذف الموسيقى (مرة واحدة)");
            }
        } finally {
            c.disconnect();
        }
        if (dest.exists()) //noinspection ResultOfMethodCallIgnored
            dest.delete();
        if (!part.renameTo(dest)) throw new Exception("ما قدرت أحفظ النموذج");
    }

    // ---------- decode -> raw float32 interleaved 44.1k stereo ----------
    public static long decodeToRaw(File src, File rawOut, Progress progress,
                                   AtomicBoolean cancel) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(src.getAbsolutePath());
        int track = -1;
        MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
        }
        if (track < 0) { ex.release(); throw new Exception("الملف ما فيه مسار صوت"); }
        ex.selectTrack(track);
        long durationUs = fmt.containsKey(MediaFormat.KEY_DURATION)
                ? fmt.getLong(MediaFormat.KEY_DURATION) : -1;
        MediaCodec codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        codec.configure(fmt, null, null, 0);
        codec.start();
        long[] frames = {0};
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(rawOut), 1 << 18)) {
            ByteBuffer le = ByteBuffer.allocate(8192 * 8).order(ByteOrder.LITTLE_ENDIAN);
            MdxCore.Resampler[] resampler = {null};
            MdxCore.Resampler.Sink sink = (l, r) -> {
                if (le.remaining() < 8) {
                    out.write(le.array(), 0, le.position());
                    le.clear();
                }
                le.putFloat(l); le.putFloat(r);
                frames[0]++;
            };
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            int inRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int inCh = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT;
            while (!outputDone) {
                if (cancel != null && cancel.get()) throw new MdxCore.Cancelled();
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(inBuf, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    inCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        pcmEncoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                    resampler[0] = new MdxCore.Resampler(inRate, MdxCore.SAMPLE_RATE);
                } else if (outIdx >= 0) {
                    if (resampler[0] == null)
                        resampler[0] = new MdxCore.Resampler(inRate, MdxCore.SAMPLE_RATE);
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    outBuf.position(info.offset);
                    outBuf.limit(info.offset + info.size);
                    outBuf.order(ByteOrder.LITTLE_ENDIAN);
                    int bytesPerSample = pcmEncoding == android.media.AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2;
                    int count = info.size / (bytesPerSample * Math.max(1, inCh));
                    float[] l = new float[count], r = new float[count];
                    for (int i = 0; i < count; i++) {
                        for (int c = 0; c < inCh; c++) {
                            float v = bytesPerSample == 4
                                    ? outBuf.getFloat() : outBuf.getShort() / 32768f;
                            if (c == 0) l[i] = v;
                            else if (c == 1) r[i] = v;
                        }
                        if (inCh == 1) r[i] = l[i];
                    }
                    if (count > 0) resampler[0].push(l, r, count, sink);
                    if (progress != null && durationUs > 0)
                        progress.on(info.presentationTimeUs, durationUs, "أفك ترميز الصوت");
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        outputDone = true;
                }
            }
            if (resampler[0] != null) resampler[0].finish(sink);
            if (le.position() > 0) out.write(le.array(), 0, le.position());
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            codec.release();
            ex.release();
        }
        if (frames[0] < MdxCore.SAMPLE_RATE / 4)
            throw new Exception("المقطع قصير جدًا أو الصوت فاضي");
        return frames[0];
    }

    // ---------- raw file reader/writer for MdxCore ----------
    public static MdxCore.FrameReader rawReader(File raw) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(raw, "r");
        byte[] buf = new byte[1 << 18];
        return (left, right, offset, count, framePos) -> {
            int done = 0;
            while (done < count) {
                int chunk = Math.min(count - done, buf.length / 8);
                raf.seek((framePos + done) * 8L);
                raf.readFully(buf, 0, chunk * 8);
                ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < chunk; i++) {
                    left[offset + done + i] = bb.getFloat();
                    right[offset + done + i] = bb.getFloat();
                }
                done += chunk;
            }
        };
    }

    public static final class RawWriter implements MdxCore.FrameWriter, AutoCloseable {
        private final BufferedOutputStream out;
        private final ByteBuffer le = ByteBuffer.allocate(1 << 18).order(ByteOrder.LITTLE_ENDIAN);
        public double peak = 0;
        public long frames = 0;
        public RawWriter(File f) throws Exception {
            out = new BufferedOutputStream(new FileOutputStream(f), 1 << 18);
        }
        @Override public void write(float[] left, float[] right, int count) throws Exception {
            for (int i = 0; i < count; i++) {
                if (le.remaining() < 8) flushBuf();
                float l = left[i], r = right[i];
                peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
                le.putFloat(l); le.putFloat(r);
            }
            frames += count;
        }
        private void flushBuf() throws Exception {
            out.write(le.array(), 0, le.position());
            le.clear();
        }
        @Override public void close() throws Exception {
            flushBuf();
            out.close();
        }
    }

    static float gainForPeak(double peak) {
        if (peak <= 0) return 1f;
        double g = 0.89 / peak;               // target -1 dBFS peak
        if (g > 2.0) g = 2.0;                  // gentle boost cap (+6 dB)
        return (float) g;
    }

    // ---------- encode raw -> M4A AAC ----------
    public static void encodeM4a(File raw, long frames, double peak, File outFile,
                                 Progress progress, AtomicBoolean cancel) throws Exception {
        float gain = gainForPeak(peak);
        MediaFormat fmt = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, MdxCore.SAMPLE_RATE, 2);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 256000);
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,
                android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
        MediaMuxer muxer = new MediaMuxer(outFile.getAbsolutePath(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int track = -1;
        boolean muxStarted = false;
        long fed = 0;
        try (InputStream in = new BufferedInputStream(new FileInputStream(raw), 1 << 18)) {
            byte[] rawBuf = new byte[4096 * 8];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            while (!outputDone) {
                if (cancel != null && cancel.get()) throw new MdxCore.Cancelled();
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int want = Math.min(rawBuf.length, inBuf.capacity() / 2 * 2);
                        int read = readFully(in, rawBuf, want);
                        if (read <= 0) {
                            codec.queueInputBuffer(inIdx, 0, 0,
                                    frames * 1000000L / MdxCore.SAMPLE_RATE,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            ByteBuffer bb = ByteBuffer.wrap(rawBuf, 0, read)
                                    .order(ByteOrder.LITTLE_ENDIAN);
                            inBuf.clear();
                            inBuf.order(ByteOrder.LITTLE_ENDIAN);
                            int count = read / 8;
                            for (int i = 0; i < count; i++) {
                                inBuf.putShort(clamp16(bb.getFloat() * gain));
                                inBuf.putShort(clamp16(bb.getFloat() * gain));
                            }
                            long pts = fed * 1000000L / MdxCore.SAMPLE_RATE;
                            codec.queueInputBuffer(inIdx, 0, count * 4, pts, 0);
                            fed += count;
                            if (progress != null)
                                progress.on(fed, frames, "أصدّر الصوت بجودة عالية");
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxStarted = true;
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            && info.size > 0 && muxStarted) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(track, outBuf, info);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        outputDone = true;
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            codec.release();
            if (muxStarted) { try { muxer.stop(); } catch (Exception ignored) {} }
            muxer.release();
        }
    }

    // ---------- encode raw -> WAV 16-bit ----------
    public static void encodeWav(File raw, long frames, double peak, File outFile,
                                 Progress progress, AtomicBoolean cancel) throws Exception {
        float gain = gainForPeak(peak);
        long dataBytes = frames * 4;
        try (InputStream in = new BufferedInputStream(new FileInputStream(raw), 1 << 18);
             DataOutputStream out = new DataOutputStream(
                     new BufferedOutputStream(new FileOutputStream(outFile), 1 << 18))) {
            out.writeBytes("RIFF"); le32(out, 36 + dataBytes); out.writeBytes("WAVEfmt ");
            le32(out, 16); le16(out, 1); le16(out, 2);
            le32(out, MdxCore.SAMPLE_RATE); le32(out, MdxCore.SAMPLE_RATE * 4);
            le16(out, 4); le16(out, 16);
            out.writeBytes("data"); le32(out, dataBytes);
            byte[] buf = new byte[1 << 18];
            long done = 0;
            int n;
            ByteBuffer ob = ByteBuffer.allocate(1 << 18).order(ByteOrder.LITTLE_ENDIAN);
            while ((n = readFully(in, buf, buf.length)) > 0) {
                if (cancel != null && cancel.get()) throw new MdxCore.Cancelled();
                ByteBuffer bb = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN);
                ob.clear();
                int count = n / 8;
                for (int i = 0; i < count; i++) {
                    ob.putShort(clamp16(bb.getFloat() * gain));
                    ob.putShort(clamp16(bb.getFloat() * gain));
                }
                out.write(ob.array(), 0, ob.position());
                done += count;
                if (progress != null) progress.on(done, frames, "أصدّر WAV");
            }
        }
    }

    static short clamp16(float v) {
        int s = Math.round(v * 32767f);
        return (short) Math.max(-32768, Math.min(32767, s));
    }
    private static int readFully(InputStream in, byte[] buf, int want) throws Exception {
        int done = 0;
        while (done < want) {
            int n = in.read(buf, done, want - done);
            if (n < 0) break;
            done += n;
        }
        return done;
    }
    private static void le16(DataOutputStream o, int v) throws Exception {
        o.write(v & 255); o.write((v >> 8) & 255);
    }
    private static void le32(DataOutputStream o, long v) throws Exception {
        le16(o, (int) (v & 0xffff)); le16(o, (int) ((v >> 16) & 0xffff));
    }

    // ---------- remux: original video track (untouched) + processed audio ----------
    public static boolean hasVideoTrack(File src) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(src.getAbsolutePath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) return true;
            }
        } catch (Exception ignored) {
        } finally {
            ex.release();
        }
        return false;
    }

    public static void muxVideoWithAudio(File videoSrc, File audioM4a, File out,
                                         Progress progress, AtomicBoolean cancel) throws Exception {
        MediaExtractor ve = new MediaExtractor(), ae = new MediaExtractor();
        ve.setDataSource(videoSrc.getAbsolutePath());
        ae.setDataSource(audioM4a.getAbsolutePath());
        int vTrack = -1, aTrack = -1;
        MediaFormat vFmt = null, aFmt = null;
        for (int i = 0; i < ve.getTrackCount(); i++) {
            MediaFormat f = ve.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("video/")) { vTrack = i; vFmt = f; break; }
        }
        for (int i = 0; i < ae.getTrackCount(); i++) {
            MediaFormat f = ae.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) { aTrack = i; aFmt = f; break; }
        }
        if (vTrack < 0) { ve.release(); ae.release(); throw new Exception("الملف ما فيه فيديو"); }
        if (aTrack < 0) { ve.release(); ae.release(); throw new Exception("تعذر تجهيز الصوت المعالج"); }
        // Rotation metadata, if any, so portrait clips stay portrait.
        int rotation = 0;
        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(videoSrc.getAbsolutePath());
            String rot = mmr.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (rot != null) rotation = Integer.parseInt(rot);
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        ve.selectTrack(vTrack);
        ae.selectTrack(aTrack);
        MediaMuxer muxer = new MediaMuxer(out.getAbsolutePath(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int vOut, aOut;
        try {
            vOut = muxer.addTrack(vFmt);
            aOut = muxer.addTrack(aFmt);
        } catch (Exception e) {
            muxer.release(); ve.release(); ae.release();
            throw new Exception("جهازك ما يدعم دمج كودك الفيديو هذا ("
                    + vFmt.getString(MediaFormat.KEY_MIME)
                    + ") في MP4. جرّب «صوت فقط بدون موسيقى».");
        }
        if (rotation != 0) muxer.setOrientationHint(rotation);
        muxer.start();
        try {
            copyTrack(ve, muxer, vOut, progress, cancel, "أركّب الصوت النظيف على الفيديو");
            copyTrack(ae, muxer, aOut, null, cancel, null);
        } finally {
            try { muxer.stop(); } catch (Exception ignored) {}
            muxer.release();
            ve.release();
            ae.release();
        }
    }

    private static void copyTrack(MediaExtractor ex, MediaMuxer muxer, int outTrack,
                                  Progress progress, AtomicBoolean cancel,
                                  String stage) throws Exception {
        ByteBuffer buf = ByteBuffer.allocate(2 * 1024 * 1024);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long lastPts = 0;
        while (true) {
            if (cancel != null && cancel.get()) throw new MdxCore.Cancelled();
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            info.offset = 0;
            info.size = size;
            info.presentationTimeUs = Math.max(0, ex.getSampleTime());
            info.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            muxer.writeSampleData(outTrack, buf, info);
            lastPts = info.presentationTimeUs;
            ex.advance();
            if (progress != null && stage != null)
                progress.on(lastPts, 0, stage);
        }
    }
}
