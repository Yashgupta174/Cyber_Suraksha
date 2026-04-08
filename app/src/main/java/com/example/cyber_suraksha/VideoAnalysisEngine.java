package com.example.cyber_suraksha;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * VideoAnalysisEngine — On-Device Deepfake Video Detector
 *
 * Extracts 8 evenly-spaced frames from the video using MediaMetadataRetriever.
 * Each frame is analyzed with lightweight image algorithms.
 * Cross-frame consistency metrics reveal temporal anomalies typical of deepfakes.
 *
 * Signals:
 *  1. Video Metadata       (weight 0.18) — codec, bitrate, resolution anomalies
 *  2. Temporal Consistency (weight 0.28) — inter-frame mean absolute difference variance
 *  3. Noise Consistency    (weight 0.20) — Laplacian noise level stability across frames
 *  4. ELA Temporal         (weight 0.15) — Error Level consistency per frame
 *  5. Luminance Stability  (weight 0.12) — color/brightness jumps between frames
 *  6. Block Artifact Reg.  (weight 0.07) — 8x8 blockiness variance (re-encode indicator)
 *
 * Verdict:
 *  score ≥ 60 OR 4+ HIGH signals → DEEPFAKE DETECTED
 *  score < 40 AND 4+ CLEAN signals → LIKELY AUTHENTIC
 *  else → UNCERTAIN
 */
public class VideoAnalysisEngine {

    private static final int FRAME_COUNT = 8;

    public static class VideoResult {
        public int metaScore, temporalScore, noiseScore, elaScore, lumaScore, blockScore;
        public String metaDetail, temporalDetail, noiseDetail, elaDetail, lumaDetail, blockDetail;

        public int overallScore;
        public String verdict;         // "DEEPFAKE DETECTED" / "LIKELY AUTHENTIC" / "UNCERTAIN"
        public int verdictColor;
        public String confidenceLabel; // HIGH / MEDIUM / LOW
        public String criteriaNote;
        public List<String> keyFactors = new ArrayList<>();

        // Frame stats for display
        public int framesAnalyzed;
        public long durationMs;
        public String resolution;
        public String codec;
        public String bitrate;

        public boolean isDeepfake() { return overallScore >= 60; }
    }

    private final Context ctx;

    public VideoAnalysisEngine(Context ctx) {
        this.ctx = ctx;
    }

    // ─── Main entry ───────────────────────────────────────────────────────────

    public VideoResult analyze(Uri uri, ProgressCallback cb) {
        VideoResult r = new VideoResult();
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();

        try {
            mmr.setDataSource(ctx, uri);

            // ── Metadata ──
            cb.onStep("Extracting video metadata...");
            runMetadata(mmr, r);

            // ── Extract frames ──
            cb.onStep("Extracting video frames...");
            List<Bitmap> frames = extractFrames(mmr, r);
            r.framesAnalyzed = frames.size();

            if (frames.isEmpty()) {
                r.overallScore  = 50;
                r.verdict       = "UNCERTAIN";
                r.verdictColor  = 0xFFF1C40F;
                r.confidenceLabel = "LOW";
                r.criteriaNote  = "No frames could be extracted for analysis.";
                return r;
            }

            // ── Per-signal analysis ──
            cb.onStep("Analyzing frame temporal consistency...");
            runTemporalConsistency(frames, r);

            cb.onStep("Analyzing noise patterns across frames...");
            runNoiseConsistency(frames, r);

            cb.onStep("Running Error Level Analysis per frame...");
            runElaTemporal(frames, r);

            cb.onStep("Checking luminance & color stability...");
            runLuminanceStability(frames, r);

            cb.onStep("Detecting block artifact patterns...");
            runBlockArtifacts(frames, r);

            computeVerdict(r);

        } catch (Exception e) {
            r.overallScore    = 50;
            r.verdict         = "UNCERTAIN";
            r.verdictColor    = 0xFFF1C40F;
            r.confidenceLabel = "LOW";
            r.criteriaNote    = "Analysis error: " + e.getMessage();
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        return r;
    }

    // ─── 1. VIDEO METADATA ────────────────────────────────────────────────────

    private void runMetadata(MediaMetadataRetriever mmr, VideoResult r) {
        try {
            String durStr   = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String widStr   = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String htStr    = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            String bitrStr  = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            String mimeType = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            String date     = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
            String rotation = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            String fps      = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);

            long dur  = durStr  != null ? Long.parseLong(durStr)  : 0;
            int  w    = widStr  != null ? Integer.parseInt(widStr) : 0;
            int  h    = htStr   != null ? Integer.parseInt(htStr)  : 0;
            long bps  = bitrStr != null ? Long.parseLong(bitrStr) : 0;
            r.durationMs = dur;
            r.resolution = w + "×" + h;
            r.codec      = mimeType != null ? mimeType : "unknown";
            r.bitrate    = bps > 0 ? (bps / 1000) + " kbps" : "unknown";

            int score = 0;
            StringBuilder sb = new StringBuilder();

            // Date missing or epoch-0 → suspicious
            if (date == null || date.isEmpty() || date.equals("0000:00:00 00:00:00")) {
                score += 20;
                sb.append("No creation date. ");
            }

            // Bitrate per pixel: deepfake re-encodes often very low
            if (w > 0 && h > 0 && bps > 0) {
                double bpp = (double) bps / (w * h);
                if (bpp < 0.2) {
                    score += 25;
                    sb.append("Very low bitrate/pixel (").append(f(bpp)).append(") — heavy re-encoding detected. ");
                } else if (bpp < 0.5) {
                    score += 12;
                    sb.append("Below-average bitrate/pixel. ");
                } else {
                    sb.append("Bitrate/pixel normal (").append(f(bpp)).append("). ");
                }
            } else {
                score += 15;
                sb.append("Bitrate or resolution unavailable. ");
            }

            // Very unusual resolution (not standard multiples of 8)
            if (w > 0 && h > 0 && (w % 8 != 0 || h % 8 != 0)) {
                score += 15;
                sb.append("Non-standard resolution (").append(w).append("×").append(h).append(") — possible re-encode. ");
            }

            // Framerate: deepfakes sometimes at unusual FPS
            if (fps != null && !fps.isEmpty()) {
                try {
                    float f = Float.parseFloat(fps);
                    if (f < 10 || (f > 31 && f < 59) || f > 61) {
                        score += 10;
                        sb.append("Unusual framerate (").append(f(f)).append(" FPS). ");
                    }
                } catch (Exception ignored) {}
            }

            r.metaScore  = clamp(score);
            r.metaDetail = sb.length() > 0 ? sb.toString().trim()
                    : "Metadata appears normal for authentic video.";

        } catch (Exception e) {
            r.metaScore  = 35;
            r.metaDetail = "Metadata read failed.";
        }
    }

    // ─── Frame extraction ─────────────────────────────────────────────────────

    private List<Bitmap> extractFrames(MediaMetadataRetriever mmr, VideoResult r) {
        List<Bitmap> frames = new ArrayList<>();
        try {
            long dur = r.durationMs;
            if (dur <= 0) dur = 5000;
            long step = dur / (FRAME_COUNT + 1);
            for (int i = 1; i <= FRAME_COUNT; i++) {
                long ts = step * i * 1000; // microseconds
                Bitmap bmp = mmr.getFrameAtTime(ts, MediaMetadataRetriever.OPTION_CLOSEST);
                if (bmp != null) frames.add(scaleTo(bmp, 256));
            }
        } catch (Exception ignored) {}
        return frames;
    }

    // ─── 2. TEMPORAL CONSISTENCY ──────────────────────────────────────────────
    // Compute Mean Absolute Difference (MAD) between consecutive frame pairs.
    // Real video: MAD values vary naturally with scene motion.
    // Deepfake: face region may cause abrupt MAD spikes or unusually low MAD
    // (face pasted as static layer = artificially low inter-frame diff in face area).

    private void runTemporalConsistency(List<Bitmap> frames, VideoResult r) {
        if (frames.size() < 2) {
            r.temporalScore  = 40;
            r.temporalDetail = "Insufficient frames for temporal analysis.";
            return;
        }
        List<Double> mads = new ArrayList<>();
        for (int i = 0; i < frames.size() - 1; i++) {
            mads.add(frameMad(frames.get(i), frames.get(i + 1)));
        }

        double mean = 0;
        for (double v : mads) mean += v;
        mean /= mads.size();

        double sd = 0;
        for (double v : mads) sd += (v - mean) * (v - mean);
        sd = Math.sqrt(sd / mads.size());

        double cv = mean > 0 ? sd / mean : 0;

        // Find max MAD spike relative to mean
        double maxMad = 0;
        for (double v : mads) if (v > maxMad) maxMad = v;
        double spikeRatio = mean > 0 ? maxMad / mean : 0;

        int score;
        String detail;
        if (mean < 1.5 && cv < 0.3) {
            // Nearly static face with very low inter-frame diff — AI composite
            score = 75;
            detail = String.format("Abnormally low inter-frame diff (MAD=%.2f, CV=%.2f). Static face region — deepfake composite indicator.", mean, cv);
        } else if (spikeRatio > 4.0 && mads.size() >= 3) {
            score = 70;
            detail = String.format("Abrupt frame jump detected (max=%.2f, mean=%.2f, ratio=%.1fx). Stitching artifact.", maxMad, mean, spikeRatio);
        } else if (cv > 0.6 && mean > 3) {
            score = 20;
            detail = String.format("Naturally varied motion (MAD=%.2f, CV=%.2f). Consistent with real video.", mean, cv);
        } else if (mean > 15 && cv < 0.2) {
            score = 55;
            detail = String.format("High but unnaturally uniform frame difference (MAD=%.2f). Possible rendered/synthetic video.", mean, cv);
        } else {
            score = 35;
            detail = String.format("Normal temporal profile (MAD=%.2f, CV=%.2f).", mean, cv);
        }

        r.temporalScore  = clamp(score);
        r.temporalDetail = detail;
    }

    private double frameMad(Bitmap a, Bitmap b) {
        int W = Math.min(a.getWidth(), b.getWidth());
        int H = Math.min(a.getHeight(), b.getHeight());
        double sum = 0; int cnt = 0;
        for (int y = 0; y < H; y += 4) {
            for (int x = 0; x < W; x += 4) {
                double ga = gray(a.getPixel(x, y));
                double gb = gray(b.getPixel(x, y));
                sum += Math.abs(ga - gb);
                cnt++;
            }
        }
        return cnt > 0 ? sum / cnt : 0;
    }

    // ─── 3. NOISE CONSISTENCY ─────────────────────────────────────────────────
    // Real video: noise level constant per camera. Deepfakes: face noise ≠ BG noise.
    // We estimate frame-level noise using Laplacian σ, then compare across frames.

    private void runNoiseConsistency(List<Bitmap> frames, VideoResult r) {
        if (frames.isEmpty()) { r.noiseScore = 40; r.noiseDetail = "No frames."; return; }

        double[] noiseLevels = new double[frames.size()];
        for (int i = 0; i < frames.size(); i++) {
            noiseLevels[i] = frameNoise(frames.get(i));
        }

        double mean = 0;
        for (double v : noiseLevels) mean += v;
        mean /= noiseLevels.length;

        double sd = 0;
        for (double v : noiseLevels) sd += (v - mean) * (v - mean);
        sd = Math.sqrt(sd / noiseLevels.length);

        double cv = mean > 0 ? sd / mean : 0;

        int score;
        String detail;
        if (cv > 0.4) {
            // High variance in noise: different noise sources across frames → deepfake
            score = 72;
            detail = String.format("High noise variation across frames (mean σ=%.2f, CV=%.2f). Inconsistent noise source — typical of face-swapped video.", mean, cv);
        } else if (mean < 1.5 && cv < 0.25) {
            // Too smooth and consistent — AI generated frames
            score = 65;
            detail = String.format("Very low, uniform noise (σ=%.2f, CV=%.2f). Over-smooth frames — synthetic video indicator.", mean, cv);
        } else if (cv < 0.15 && mean > 2 && mean < 15) {
            // Good consistency: same camera all frames
            score = 15;
            detail = String.format("Consistent noise profile across frames (σ=%.2f, CV=%.2f). Single-source camera confirmed.", mean, cv);
        } else {
            score = 35;
            detail = String.format("Moderate noise variation (σ=%.2f, CV=%.2f). Inconclusive.", mean, cv);
        }

        r.noiseScore  = clamp(score);
        r.noiseDetail = detail;
    }

    private double frameNoise(Bitmap bmp) {
        int W = bmp.getWidth(), H = bmp.getHeight();
        List<Double> vals = new ArrayList<>();
        for (int y = 2; y < H - 2 && vals.size() < 400; y += 5) {
            for (int x = 2; x < W - 2 && vals.size() < 400; x += 5) {
                double c  = gray(bmp.getPixel(x, y));
                double t  = gray(bmp.getPixel(x, y-1));
                double b  = gray(bmp.getPixel(x, y+1));
                double l  = gray(bmp.getPixel(x-1, y));
                double rr = gray(bmp.getPixel(x+1, y));
                vals.add(Math.abs(t + b + l + rr - 4*c));
            }
        }
        double m = 0; for (double v : vals) m += v; m /= vals.size();
        double sd = 0; for (double v : vals) sd += (v-m)*(v-m);
        return Math.sqrt(sd / vals.size());
    }

    // ─── 4. ELA TEMPORAL ─────────────────────────────────────────────────────
    // Compute per-frame ELA mean. In a deepfake video, different frames may
    // have been encoded at different qualities, producing inconsistent ELA.

    private void runElaTemporal(List<Bitmap> frames, VideoResult r) {
        if (frames.isEmpty()) { r.elaScore = 40; r.elaDetail = "No frames."; return; }

        double[] elaScores = new double[frames.size()];
        for (int i = 0; i < frames.size(); i++) {
            elaScores[i] = frameEla(frames.get(i));
        }

        double mean = 0; for (double v : elaScores) mean += v; mean /= elaScores.length;
        double sd = 0; for (double v : elaScores) sd += (v-mean)*(v-mean);
        sd = Math.sqrt(sd / elaScores.length);
        double cv = mean > 0 ? sd / mean : 0;

        int score;
        String detail;
        if (cv > 0.45) {
            score = 68;
            detail = String.format("High ELA variance across frames (mean=%.2f, CV=%.2f). Inconsistent compression in different frames — deepfake re-encoding pattern.", mean, cv);
        } else if (mean < 2.5 && cv < 0.2) {
            score = 60;
            detail = String.format("Very low, uniform ELA (mean=%.2f). Over-smooth compression — may indicate synthetic or heavily processed video.", mean, cv);
        } else if (cv < 0.2 && mean > 3 && mean < 15) {
            score = 18;
            detail = String.format("Consistent ELA profile (mean=%.2f, CV=%.2f). Single encoder — consistent with authentic video.", mean, cv);
        } else {
            score = 38;
            detail = String.format("Moderate ELA variance (mean=%.2f, CV=%.2f). Inconclusive.", mean, cv);
        }

        r.elaScore  = clamp(score);
        r.elaDetail = detail;
    }

    private double frameEla(Bitmap bmp) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos);
            Bitmap rc = android.graphics.BitmapFactory.decodeByteArray(baos.toByteArray(), 0, baos.size());
            if (rc == null) return 5.0;
            int W = bmp.getWidth(), H = bmp.getHeight();
            double sum = 0; int cnt = 0;
            for (int y = 0; y < H; y += 4) {
                for (int x = 0; x < W; x += 4) {
                    int o = bmp.getPixel(x, y), rp = rc.getPixel(x, y);
                    sum += (Math.abs(Color.red(o)-Color.red(rp)) +
                            Math.abs(Color.green(o)-Color.green(rp)) +
                            Math.abs(Color.blue(o)-Color.blue(rp))) / 3.0;
                    cnt++;
                }
            }
            return cnt > 0 ? sum / cnt : 5.0;
        } catch (Exception e) { return 5.0; }
    }

    // ─── 5. LUMINANCE STABILITY ───────────────────────────────────────────────
    // Real video: continuous luminance changes with scene.
    // Deepfake: face luminance may jump abruptly between frames
    // (different base footage spliced with different lighting).

    private void runLuminanceStability(List<Bitmap> frames, VideoResult r) {
        if (frames.size() < 2) { r.lumaScore = 40; r.lumaDetail = "Insufficient frames."; return; }

        double[] lumas = new double[frames.size()];
        double[] temps = new double[frames.size()]; // color temperature proxy: R/B ratio
        for (int i = 0; i < frames.size(); i++) {
            double[] lt = frameLuma(frames.get(i));
            lumas[i] = lt[0];
            temps[i] = lt[1];
        }

        // Inter-frame luminance jumps
        List<Double> lumaJumps = new ArrayList<>();
        List<Double> tempJumps = new ArrayList<>();
        for (int i = 0; i < frames.size() - 1; i++) {
            lumaJumps.add(Math.abs(lumas[i+1] - lumas[i]));
            tempJumps.add(Math.abs(temps[i+1] - temps[i]));
        }

        double avgLumaJump = mean(lumaJumps);
        double maxLumaJump = max(lumaJumps);
        double avgTempJump = mean(tempJumps);
        double maxTempJump = max(tempJumps);

        int score;
        String detail;

        // Large abrupt luminance jump = scene cut OR face splice
        if (maxLumaJump > 40 && lumaJumps.size() > 2) {
            score = 65;
            detail = String.format("Abrupt luminance jump detected (max=%.1f, avg=%.1f). Possible lighting discontinuity at face splice point.", maxLumaJump, avgLumaJump);
        } else if (maxTempJump > 0.25 && tempJumps.size() > 2) {
            score = 60;
            detail = String.format("Color temperature shift across frames (max=%.2f). Face and background may be from different sources.", maxTempJump, avgTempJump);
        } else if (avgLumaJump > 20) {
            score = 45;
            detail = String.format("High average luminance variation (%.1f). High-motion scene or possible editing.", avgLumaJump);
        } else if (avgLumaJump < 2 && avgTempJump < 0.03) {
            // Very stable — could be static shot (normal) or pasted face (suspicious with other signals)
            score = 30;
            detail = String.format("Very stable luminance (avg jump=%.1f) and color temperature. Consistent single-scene video.", avgLumaJump);
        } else {
            score = 25;
            detail = String.format("Normal luminance variation (avg=%.1f). Lighting appears consistent.", avgLumaJump);
        }

        r.lumaScore  = clamp(score);
        r.lumaDetail = detail;
    }

    private double[] frameLuma(Bitmap bmp) {
        int W = bmp.getWidth(), H = bmp.getHeight();
        double sumL = 0, sumR = 0, sumB = 0; int cnt = 0;
        for (int y = 0; y < H; y += 4) {
            for (int x = 0; x < W; x += 4) {
                int c = bmp.getPixel(x, y);
                int R = Color.red(c), G = Color.green(c), B = Color.blue(c);
                sumL += 0.299*R + 0.587*G + 0.114*B;
                sumR += R; sumB += B;
                cnt++;
            }
        }
        double meanL = sumL / cnt;
        double meanRBratio = sumB > 0 ? sumR / sumB : 1.0;
        return new double[]{ meanL, meanRBratio };
    }

    // ─── 6. JPEG BLOCK ARTIFACT REGULARITY ───────────────────────────────────
    // Deepfake video frames that have been re-encoded often show inconsistent
    // 8-pixel boundary discontinuities (blockiness) compared to authentic camera frames.

    private void runBlockArtifacts(List<Bitmap> frames, VideoResult r) {
        if (frames.isEmpty()) { r.blockScore = 40; r.blockDetail = "No frames."; return; }

        double[] blockScores = new double[frames.size()];
        for (int i = 0; i < frames.size(); i++) {
            blockScores[i] = frameBlockiness(frames.get(i));
        }

        double mean = mean2(blockScores);
        double sd = sd2(blockScores, mean);
        double cv = mean > 0 ? sd / mean : 0;

        int score;
        String detail;
        if (cv > 0.5) {
            score = 65;
            detail = String.format("Highly inconsistent blockiness across frames (mean=%.2f, CV=%.2f). Re-encoding at different quality levels detected — deepfake indicator.", mean, cv);
        } else if (mean > 8 && cv < 0.2) {
            score = 55;
            detail = String.format("Consistently high blockiness (mean=%.2f). Heavy re-encoding artifacts across all frames.", mean, cv);
        } else if (mean < 2 && cv < 0.3) {
            score = 40;
            detail = String.format("Low blockiness (%.2f). Possibly lossless or very high bitrate source.", mean);
        } else if (cv < 0.25 && mean > 2 && mean < 8) {
            score = 15;
            detail = String.format("Consistent moderate blockiness (mean=%.2f, CV=%.2f). Single encoder — consistent with authentic camera recording.", mean, cv);
        } else {
            score = 32;
            detail = String.format("Moderate block artifact variation (mean=%.2f, CV=%.2f).", mean, cv);
        }

        r.blockScore  = clamp(score);
        r.blockDetail = detail;
    }

    private double frameBlockiness(Bitmap bmp) {
        int W = bmp.getWidth(), H = bmp.getHeight();
        double sum = 0; int cnt = 0;
        // Horizontal 8-pixel boundaries
        for (int y = 0; y < H; y += 2) {
            for (int x = 8; x < W - 1; x += 8) {
                double left  = gray(bmp.getPixel(x-1, y));
                double right = gray(bmp.getPixel(x,   y));
                double interior = 0;
                if (x > 1) interior = Math.abs(gray(bmp.getPixel(x-1,y)) - gray(bmp.getPixel(x-2,y)));
                double boundary = Math.abs(right - left);
                if (boundary > interior) { sum += boundary - interior; cnt++; }
            }
        }
        return cnt > 0 ? sum / cnt : 0;
    }

    // ─── VERDICT COMPUTATION ──────────────────────────────────────────────────

    private void computeVerdict(VideoResult r) {
        r.overallScore = clamp((int)(
            r.metaScore     * 0.18 +
            r.temporalScore * 0.28 +
            r.noiseScore    * 0.20 +
            r.elaScore      * 0.15 +
            r.lumaScore     * 0.12 +
            r.blockScore    * 0.07
        ));

        int[] scores = { r.metaScore, r.temporalScore, r.noiseScore, r.elaScore, r.lumaScore, r.blockScore };
        int highCount = 0, cleanCount = 0;
        for (int s : scores) { if (s >= 60) highCount++; if (s < 30) cleanCount++; }

        boolean isFake = r.overallScore >= 60 || highCount >= 4;
        boolean isReal = r.overallScore < 40 && cleanCount >= 4;

        if (isFake)       { r.verdict = "DEEPFAKE DETECTED";  r.verdictColor = 0xFFE74C3C; }
        else if (isReal)  { r.verdict = "LIKELY AUTHENTIC";    r.verdictColor = 0xFF2ECC71; }
        else              { r.verdict = "UNCERTAIN";           r.verdictColor = 0xFFF1C40F; }

        // Confidence
        double m = 0; for (int s : scores) m += s; m /= 6;
        double v = 0; for (int s : scores) v += (s-m)*(s-m); v = Math.sqrt(v/6);
        if      (v < 12 && (r.overallScore < 30 || r.overallScore > 70)) r.confidenceLabel = "HIGH";
        else if (v < 22) r.confidenceLabel = "MEDIUM";
        else             r.confidenceLabel = "LOW";

        // Key factors
        String[] names  = { "Metadata","Temporal","Noise","ELA","Luminance","Blocking" };
        String[] aiKeys = {
            "⚠  Low bitrate / missing creation date",
            "⚠  Abrupt inter-frame inconsistencies",
            "⚠  Inconsistent noise across frames",
            "⚠  Inconsistent ELA across frames",
            "⚠  Luminance or color temperature jumps",
            "⚠  Inconsistent block artifact levels"
        };
        String[] realKeys = {
            "✓  Metadata appears authentic",
            "✓  Natural temporal motion profile",
            "✓  Consistent noise — single camera source",
            "✓  Consistent ELA across all frames",
            "✓  Stable luminance and color temperature",
            "✓  Uniform block artifact profile"
        };

        for (int i = 0; i < scores.length && r.keyFactors.size() < 3; i++) {
            if (isFake && scores[i] >= 60)  r.keyFactors.add(aiKeys[i]);
            if (!isFake && scores[i] < 30)  r.keyFactors.add(realKeys[i]);
        }
        while (r.keyFactors.size() < 2) {
            r.keyFactors.add(isFake ? "⚠  Multiple anomalies detected" : "✓  Signals within normal range");
        }

        r.criteriaNote = "Analyzed " + r.framesAnalyzed + " frames | Score=" + r.overallScore +
                "% | " + highCount + "/6 high-risk signals | " + cleanCount + "/6 clean signals." +
                (r.overallScore >= 60 ? " Score ≥ 60 → DEEPFAKE." :
                 isReal ? " Score < 40 with 4+ clean → AUTHENTIC." : " Score 40–59 → UNCERTAIN.");
    }

    // ─── HELPERS ──────────────────────────────────────────────────────────────

    private Bitmap scaleTo(Bitmap src, int maxW) {
        if (src.getWidth() <= maxW) return src;
        float s = (float) maxW / src.getWidth();
        return Bitmap.createScaledBitmap(src, maxW, (int)(src.getHeight()*s), true);
    }

    private double gray(int px) {
        return 0.299*Color.red(px) + 0.587*Color.green(px) + 0.114*Color.blue(px);
    }

    private double mean(List<Double> l) { double s=0; for(double v:l) s+=v; return l.isEmpty()?0:s/l.size(); }
    private double max(List<Double> l)  { double m=0; for(double v:l) if(v>m) m=v; return m; }
    private double mean2(double[] a) { double s=0; for(double v:a) s+=v; return a.length>0?s/a.length:0; }
    private double sd2(double[] a, double m) {
        double s=0; for(double v:a) s+=(v-m)*(v-m); return a.length>1?Math.sqrt(s/a.length):0;
    }
    private String f(double d) { return String.format("%.2f", d); }
    private int clamp(int v)   { return Math.max(0, Math.min(100, v)); }

    public interface ProgressCallback { void onStep(String msg); }
}
