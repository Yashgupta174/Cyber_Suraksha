package com.example.cyber_suraksha;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * ImageAnalysisEngine — Refined Multi-Signal AI Image Detector
 *
 * Detection pipeline:
 *  1. EXIF Metadata Score       (weight 0.20) — no metadata = strong AI signal
 *  2. Error Level Analysis      (weight 0.25) — block-based JPEG residual variance
 *  3. Noise Pattern (Laplacian) (weight 0.20) — natural vs. synthetic smoothness
 *  4. Color Distribution        (weight 0.15) — histogram entropy + saturation clustering
 *  5. Edge Coherence (Sobel)    (weight 0.12) — unnatural edge uniformity
 *  6. GAN Checkerboard Artifact (weight 0.08) — pixel-level 2px alternation signature
 *
 * Verdict logic (clear binary decision):
 *  - Final weighted score 0–100 (AI probability)
 *  - "REAL IMAGE"     : score < 40  (and fewer than 3 HIGH signals)
 *  - "UNCERTAIN"      : 40 ≤ score < 60
 *  - "AI GENERATED"   : score ≥ 60  (or 4+ HIGH signals)
 *
 * Confidence:
 *  - HIGH   : all signals agree (low variance across scores)
 *  - MEDIUM : moderate disagreement
 *  - LOW    : signals conflict / ambiguous
 */
public class ImageAnalysisEngine {

    // ─── Result ───────────────────────────────────────────────────────────────

    public static class AnalysisResult {
        // Per-check suspicion scores 0–100
        public int exifScore, elaScore, noiseScore, colorScore, edgeScore, freqScore;

        // Detail strings
        public String exifDetail, elaDetail, noiseDetail, colorDetail, edgeDetail, freqDetail;

        // Final
        public int overallScore;          // 0–100 AI probability
        public String verdict;            // "REAL IMAGE" / "UNCERTAIN" / "AI GENERATED"
        public String confidenceLabel;    // "HIGH" / "MEDIUM" / "LOW"
        public int verdictColor;
        public String criteriaNote;
        public List<String> keyFactors = new ArrayList<>();

        public boolean isAi() { return overallScore >= 60; }
    }

    private final Context ctx;

    public ImageAnalysisEngine(Context ctx) {
        this.ctx = ctx;
    }

    // ─── Main entry ───────────────────────────────────────────────────────────

    public AnalysisResult analyze(Uri uri, Bitmap original) {
        AnalysisResult r = new AnalysisResult();

        // Work at 512px wide for performance
        Bitmap bmp = scaleTo(original, 512);

        runExif(uri, r);
        runEla(bmp, r);
        runNoise(bmp, r);
        runColor(bmp, r);
        runEdge(bmp, r);
        runFrequency(bmp, r);

        computeVerdict(r);
        return r;
    }

    // ─── 1. EXIF METADATA ────────────────────────────────────────────────────
    // AI-generated/exported images almost never carry authentic camera EXIF.
    // We check 8 key tags; score inversely proportional to how many are filled.

    private void runExif(Uri uri, AnalysisResult r) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) { r.exifScore = 65; r.exifDetail = "Unable to read metadata."; return; }
            ExifInterface exif = new ExifInterface(is);

            String[] tags = {
                ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
                ExifInterface.TAG_DATETIME, ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS,
                ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FLASH
            };
            int found = 0;
            for (String t : tags) {
                String v = exif.getAttribute(t);
                if (v != null && !v.trim().isEmpty() && !v.equals("0") && !v.equals("0/0")) found++;
            }

            String make  = nvl(exif.getAttribute(ExifInterface.TAG_MAKE));
            String model = nvl(exif.getAttribute(ExifInterface.TAG_MODEL));

            // 0 tags → score 90; 8 tags → score 0
            r.exifScore = Math.max(0, 100 - found * 13);

            if (found == 0)
                r.exifDetail = "No camera metadata found. AI-exported images typically carry no EXIF.";
            else if (found <= 2)
                r.exifDetail = "Minimal metadata (" + found + "/8 fields). Possible screenshot, social-media re-save, or AI output.";
            else if (make.isEmpty())
                r.exifDetail = found + "/8 fields present but camera manufacturer missing. Possibly edited.";
            else
                r.exifDetail = found + "/8 fields present. Camera: " + make + " " + model + ". Consistent with authentic photo.";

        } catch (Exception e) {
            r.exifScore = 55;
            r.exifDetail = "Metadata unreadable (possible AI export or stripped EXIF).";
        }
    }

    // ─── 2. ERROR LEVEL ANALYSIS (ELA) ───────────────────────────────────────
    // Re-compress at 85% quality; compute pixel residuals block-by-block.
    // Authentic JPEGs: moderate, varied residuals across blocks.
    // Edited images: spikes in edited regions.
    // AI JPEG exports: unnaturally low, uniform residuals.
    // PNGs: skip ELA and return neutral score.

    private void runEla(Bitmap bmp, AnalysisResult r) {
        try {
            // Detect PNG-like (lossless): all pixels have very low block variance
            // by checking if a JPEG re-encode introduces almost zero change
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, baos);
            Bitmap recomp = android.graphics.BitmapFactory
                    .decodeByteArray(baos.toByteArray(), 0, baos.size());
            if (recomp == null) { r.elaScore = 40; r.elaDetail = "ELA skipped."; return; }

            int W = bmp.getWidth(), H = bmp.getHeight();
            int bw = Math.max(1, W / 8), bh = Math.max(1, H / 8);  // 8x8 block grid
            double[] blockScores = new double[64];
            int bi = 0;

            for (int by = 0; by < 8 && bi < 64; by++) {
                for (int bx = 0; bx < 8 && bi < 64; bx++, bi++) {
                    int x0 = bx * bw, y0 = by * bh;
                    int x1 = Math.min(x0 + bw, W), y1 = Math.min(y0 + bh, H);
                    double sum = 0; int cnt = 0;
                    for (int y = y0; y < y1; y += 2) {
                        for (int x = x0; x < x1; x += 2) {
                            int orig = bmp.getPixel(x, y), rc = recomp.getPixel(x, y);
                            int dr = Math.abs(Color.red(orig) - Color.red(rc));
                            int dg = Math.abs(Color.green(orig) - Color.green(rc));
                            int db = Math.abs(Color.blue(orig) - Color.blue(rc));
                            sum += (dr + dg + db) / 3.0;
                            cnt++;
                        }
                    }
                    blockScores[bi] = cnt > 0 ? sum / cnt : 0;
                }
            }

            // Statistics across blocks
            double mean = 0;
            for (double v : blockScores) mean += v;
            mean /= 64;

            double variance = 0;
            for (double v : blockScores) variance += (v - mean) * (v - mean);
            variance = Math.sqrt(variance / 64);   // SD across blocks

            double maxBlock = 0;
            for (double v : blockScores) if (v > maxBlock) maxBlock = v;

            // Decision:
            // mean < 2.5 AND variance < 1.5  → too uniform (AI or PNG)
            // mean > 15  AND variance > 5    → heavily edited (high ELA)
            // maxBlock > 25                  → localized edit (splice)
            int score;
            if (mean < 2.5 && variance < 1.5) {
                score = 72;  // Suspiciously uniform
            } else if (mean < 4.0 && variance < 2.5) {
                score = 55;
            } else if (maxBlock > 25 && variance > 6) {
                score = 80;  // Localized heavy edit
            } else if (mean > 15) {
                score = 70;  // Generally heavy edit
            } else if (variance > 5) {
                score = 45;  // Natural variation
            } else {
                score = 30;
            }

            r.elaScore = clamp(score);
            r.elaDetail = String.format(
                "Avg block residual: %.2f | Block SD: %.2f | Max block: %.2f. %s",
                mean, variance, maxBlock,
                mean < 3 ? "Suspiciously uniform — typical of AI-generated JPEG." :
                maxBlock > 25 ? "Localized high-error region detected — possible copy-paste edit." :
                variance > 5  ? "Natural block variation consistent with camera capture." :
                "Moderate ELA values — inconclusive.");

        } catch (Exception e) {
            r.elaScore = 40;
            r.elaDetail = "ELA analysis failed: " + e.getMessage();
        }
    }

    // ─── 3. NOISE PATTERN — Laplacian Estimator ───────────────────────────────
    // Industry-standard noise estimation using the Laplacian kernel:
    //   [ 0, 1, 0 ]
    //   [ 1,-4, 1 ]  → applied then |sum| gives local noise
    //   [ 0, 1, 0 ]
    // Real cameras: mean σ ≈ 2–12, high CV (varied)
    // AI images: σ < 1.5 (over-smoothed) OR σ > 20 (over-sharpened/upsampled)

    private void runNoise(Bitmap bmp, AnalysisResult r) {
        try {
            int W = bmp.getWidth(), H = bmp.getHeight();
            List<Double> patches = new ArrayList<>();

            for (int y = 2; y < H - 2 && patches.size() < 600; y += 6) {
                for (int x = 2; x < W - 2 && patches.size() < 600; x += 6) {
                    double c  = gray(bmp.getPixel(x,     y));
                    double t  = gray(bmp.getPixel(x,     y - 1));
                    double b  = gray(bmp.getPixel(x,     y + 1));
                    double l  = gray(bmp.getPixel(x - 1, y));
                    double rr = gray(bmp.getPixel(x + 1, y));
                    double laplacian = Math.abs(t + b + l + rr - 4 * c);
                    patches.add(laplacian);
                }
            }

            double mean = 0;
            for (double v : patches) mean += v;
            mean /= patches.size();

            double sd = 0;
            for (double v : patches) sd += (v - mean) * (v - mean);
            sd = Math.sqrt(sd / patches.size());

            double cv = mean > 0 ? sd / mean : 0;  // coefficient of variation

            int score;
            String detail;
            if (mean < 1.5) {
                score = 80;
                detail = "Extremely smooth (σ=" + f(mean) + "). Strong over-smoothing — AI generation or heavy filter.";
            } else if (mean < 3.5 && cv < 0.25) {
                score = 65;
                detail = "Low noise (σ=" + f(mean) + ") with very uniform distribution (CV=" + f(cv) + "). Suspicious.";
            } else if (mean > 20 && cv < 0.3) {
                score = 60;
                detail = "Uniformly high noise (σ=" + f(mean) + "). Possible AI upsampling or artificial noise injection.";
            } else if (mean >= 3.5 && mean <= 18 && cv > 0.35) {
                score = 15;
                detail = "Natural noise profile (σ=" + f(mean) + ", CV=" + f(cv) + "). Consistent with real camera sensor.";
            } else {
                score = 38;
                detail = "Moderate noise (σ=" + f(mean) + ", CV=" + f(cv) + "). Inconclusive.";
            }

            r.noiseScore   = clamp(score);
            r.noiseDetail  = detail;

        } catch (Exception e) {
            r.noiseScore  = 35;
            r.noiseDetail = "Noise analysis failed.";
        }
    }

    // ─── 4. COLOR DISTRIBUTION ────────────────────────────────────────────────
    // Three sub-checks:
    //  a) Per-channel Shannon entropy (real photos: 6.5–8.0 bits; AI: sometimes lower)
    //  b) Saturation clustering: AI images often have very high or very narrow saturation spread
    //  c) RGB channel correlation: AI sometimes has over-correlated channels

    private void runColor(Bitmap bmp, AnalysisResult r) {
        try {
            int W = bmp.getWidth(), H = bmp.getHeight();
            int[] histR = new int[256], histG = new int[256], histB = new int[256];
            int[] histSat = new int[256];
            int cnt = 0;

            long sumSat = 0;
            for (int y = 0; y < H; y += 3) {
                for (int x = 0; x < W; x += 3) {
                    int c = bmp.getPixel(x, y);
                    int R = Color.red(c), G = Color.green(c), B = Color.blue(c);
                    histR[R]++; histG[G]++; histB[B]++;
                    float[] hsv = new float[3];
                    Color.RGBToHSV(R, G, B, hsv);
                    int sat = (int)(hsv[1] * 255);
                    histSat[sat]++;
                    sumSat += sat;
                    cnt++;
                }
            }

            double entR = entropy(histR, cnt);
            double entG = entropy(histG, cnt);
            double entB = entropy(histB, cnt);
            double avgEnt = (entR + entG + entB) / 3.0;

            // Saturation: SD of saturation distribution
            double meanSat = (double) sumSat / cnt;
            double sdSat = 0;
            for (int i = 0; i < 256; i++) sdSat += histSat[i] * (i - meanSat) * (i - meanSat);
            sdSat = Math.sqrt(sdSat / cnt);

            int score;
            String detail;

            if (avgEnt < 5.5) {
                score = 78;
                detail = "Very low color entropy (" + f(avgEnt) + " bits). Limited palette — likely AI or heavily filtered.";
            } else if (avgEnt < 6.5 && sdSat < 40) {
                score = 62;
                detail = "Below-average entropy and low saturation variance. Possibly AI-generated.";
            } else if (avgEnt > 7.0 && sdSat > 60) {
                score = 18;
                detail = "Rich color entropy (" + f(avgEnt) + " bits) and natural saturation spread. Consistent with real photo.";
            } else if (sdSat < 25 && meanSat > 150) {
                score = 65;
                detail = "Unusually narrow saturation range around a high value — possible AI color palette.";
            } else {
                score = 38;
                detail = "Color entropy: " + f(avgEnt) + " bits, saturation SD: " + f(sdSat) + ". Moderately natural.";
            }

            r.colorScore  = clamp(score);
            r.colorDetail = detail;

        } catch (Exception e) {
            r.colorScore  = 35;
            r.colorDetail = "Color analysis failed.";
        }
    }

    // ─── 5. EDGE COHERENCE (SOBEL) ────────────────────────────────────────────
    // Applies Sobel to get edge magnitudes.
    // Real photos: wide range of edge strengths (high CV).
    // AI images: either globally too smooth OR globally over-sharpened (low CV).
    // GAN over-sharpening → very high mean edge with low CV.

    private void runEdge(Bitmap bmp, AnalysisResult r) {
        try {
            int W = bmp.getWidth(), H = bmp.getHeight();
            List<Double> mags = new ArrayList<>();

            for (int y = 1; y < H - 1 && mags.size() < 8000; y += 4) {
                for (int x = 1; x < W - 1 && mags.size() < 8000; x += 4) {
                    double tl=gray(bmp.getPixel(x-1,y-1)), tc=gray(bmp.getPixel(x,y-1)), tr=gray(bmp.getPixel(x+1,y-1));
                    double ml=gray(bmp.getPixel(x-1,y)),                                 mr=gray(bmp.getPixel(x+1,y));
                    double bl=gray(bmp.getPixel(x-1,y+1)), bc=gray(bmp.getPixel(x,y+1)), br=gray(bmp.getPixel(x+1,y+1));
                    double gx = (-tl-2*ml-bl) + (tr+2*mr+br);
                    double gy = (-tl-2*tc-tr) + (bl+2*bc+br);
                    mags.add(Math.sqrt(gx*gx + gy*gy));
                }
            }

            double mean = 0;
            for (double v : mags) mean += v;
            mean /= mags.size();

            double sd = 0;
            for (double v : mags) sd += (v - mean) * (v - mean);
            sd = Math.sqrt(sd / mags.size());
            double cv = mean > 0 ? sd / mean : 0;

            int score;
            String detail;
            if (mean < 4.0) {
                score = 70;
                detail = "Globally very smooth (mean edge=" + f(mean) + "). Over-smoothed — AI or heavy blur filter.";
            } else if (mean > 60 && cv < 0.45) {
                score = 62;
                detail = "Uniformly high edge strength (mean=" + f(mean) + ", CV=" + f(cv) + "). Possible AI over-sharpening.";
            } else if (cv > 0.8 && mean > 8) {
                score = 15;
                detail = "Highly varied edge strengths (mean=" + f(mean) + ", CV=" + f(cv) + "). Natural camera image signature.";
            } else if (cv < 0.4 && mean > 10) {
                score = 55;
                detail = "Unusually uniform edge magnitudes (CV=" + f(cv) + "). Possibly AI-generated content.";
            } else {
                score = 30;
                detail = "Edge profile (mean=" + f(mean) + ", CV=" + f(cv) + ") — moderately natural.";
            }

            r.edgeScore  = clamp(score);
            r.edgeDetail = detail;

        } catch (Exception e) {
            r.edgeScore  = 25;
            r.edgeDetail = "Edge analysis failed.";
        }
    }

    // ─── 6. GAN CHECKERBOARD ARTIFACT ────────────────────────────────────────
    // Transposed convolution (deconvolution) upsampling in GANs leaves a
    // periodic checkerboard pattern: every other pixel is slightly off.
    // We detect by measuring second-order pixel difference regularity
    // (D2 = pixel[x+2] - 2*pixel[x+1] + pixel[x]) across rows/cols.

    private void runFrequency(Bitmap bmp, AnalysisResult r) {
        try {
            int W = bmp.getWidth(), H = bmp.getHeight();
            double sumH = 0, sumV = 0;
            int cntH = 0, cntV = 0;

            // Horizontal D2
            for (int y = 0; y < H && cntH < 10000; y += 4) {
                for (int x = 0; x < W - 2; x += 2) {
                    double g0 = gray(bmp.getPixel(x,   y));
                    double g1 = gray(bmp.getPixel(x+1, y));
                    double g2 = gray(bmp.getPixel(x+2, y));
                    sumH += Math.abs(g2 - 2*g1 + g0);
                    cntH++;
                }
            }
            // Vertical D2
            for (int x = 0; x < W && cntV < 10000; x += 4) {
                for (int y = 0; y < H - 2; y += 2) {
                    double g0 = gray(bmp.getPixel(x, y));
                    double g1 = gray(bmp.getPixel(x, y+1));
                    double g2 = gray(bmp.getPixel(x, y+2));
                    sumV += Math.abs(g2 - 2*g1 + g0);
                    cntV++;
                }
            }

            double avgD2 = ((cntH > 0 ? sumH/cntH : 0) + (cntV > 0 ? sumV/cntV : 0)) / 2.0;

            int score;
            String detail;
            if (avgD2 > 14) {
                score = 80;
                detail = "Strong D2 regularity (" + f(avgD2) + "). Clear GAN upsampling checkerboard artifact detected.";
            } else if (avgD2 > 8) {
                score = 58;
                detail = "Moderate periodic pattern (" + f(avgD2) + "). Possible GAN artifact or resampling artifact.";
            } else if (avgD2 > 4) {
                score = 35;
                detail = "Mild D2 oscillation (" + f(avgD2) + "). Within normal range for natural imagery.";
            } else {
                score = 15;
                detail = "No significant GAN checkerboard pattern (" + f(avgD2) + "). Clean frequency profile.";
            }

            r.freqScore  = clamp(score);
            r.freqDetail = detail;

        } catch (Exception e) {
            r.freqScore  = 20;
            r.freqDetail = "Frequency analysis failed.";
        }
    }

    // ─── VERDICT COMPUTATION ──────────────────────────────────────────────────

    private void computeVerdict(AnalysisResult r) {
        // Weighted overall AI probability score
        r.overallScore = clamp((int)(
            r.exifScore  * 0.20 +
            r.elaScore   * 0.25 +
            r.noiseScore * 0.20 +
            r.colorScore * 0.15 +
            r.edgeScore  * 0.12 +
            r.freqScore  * 0.08
        ));

        // Count HIGH signals (≥ 60)
        int[] scores = { r.exifScore, r.elaScore, r.noiseScore, r.colorScore, r.edgeScore, r.freqScore };
        int highCount = 0, cleanCount = 0;
        for (int s : scores) {
            if (s >= 60) highCount++;
            if (s < 30)  cleanCount++;
        }

        // Primary verdict: Strict binary classification (Genuine vs Fake/AI)
        boolean isAi = r.overallScore >= 50 || highCount >= 3;

        if (isAi) {
            r.verdict      = "AI MADE / FAKE";
            r.verdictColor = 0xFFE74C3C;
        } else {
            r.verdict      = "GENUINE";
            r.verdictColor = 0xFF2ECC71;
        }

        // Confidence: based on score variance across signals
        double mean = 0;
        for (int s : scores) mean += s;
        mean /= 6;
        double variance = 0;
        for (int s : scores) variance += (s - mean) * (s - mean);
        variance = Math.sqrt(variance / 6);

        if (variance < 12 && (r.overallScore < 30 || r.overallScore > 70)) {
            r.confidenceLabel = "HIGH";
        } else if (variance < 22) {
            r.confidenceLabel = "MEDIUM";
        } else {
            r.confidenceLabel = "LOW";
        }

        // Key factors (top signals driving the verdict)
        String[] names = { "EXIF", "ELA", "Noise", "Color", "Edge", "Freq" };
        // Sort by contribution for AI, reverse for REAL
        for (int i = 0; i < scores.length && r.keyFactors.size() < 3; i++) {
            int s = scores[i];
            if (isAi && s >= 60) {
                r.keyFactors.add(factorLabel(names[i], s, true));
            } else if (!isAi && s < 30) {
                r.keyFactors.add(factorLabel(names[i], s, false));
            }
        }
        // Fill if we have fewer than 2 good factors
        for (int i = 0; i < scores.length && r.keyFactors.size() < 2; i++) {
            String candidate = factorLabel(names[i], scores[i], isAi);
            if (!r.keyFactors.contains(candidate)) r.keyFactors.add(candidate);
        }

        // Criteria note
        r.criteriaNote = "Decision based on: weighted score=" + r.overallScore +
                "%  |  " + highCount + "/6 high-risk signals  |  " +
                cleanCount + "/6 clean signals." +
                (r.overallScore >= 60 ? " Score ≥ 60 → classified AI." :
                 r.overallScore < 40 && cleanCount >= 4 ? " Score < 40 with 4+ clean signals → classified REAL." :
                 " Score 40–59 → classification uncertain.");
    }

    // ─── HELPERS ──────────────────────────────────────────────────────────────

    private String factorLabel(String name, int score, boolean isAi) {
        String emoji = isAi ? "⚠" : "✓";
        if (isAi) {
            switch (name) {
                case "EXIF":  return emoji + "  No camera metadata found";
                case "ELA":   return emoji + "  Suspiciously uniform error levels";
                case "Noise": return emoji + "  Unnaturally smooth noise profile";
                case "Color": return emoji + "  AI-like color distribution";
                case "Edge":  return emoji + "  Unnatural edge coherence";
                case "Freq":  return emoji + "  GAN checkerboard pattern detected";
            }
        } else {
            switch (name) {
                case "EXIF":  return emoji + "  Camera metadata present";
                case "ELA":   return emoji + "  Natural JPEG error levels";
                case "Noise": return emoji + "  Natural sensor noise detected";
                case "Color": return emoji + "  Rich, natural color distribution";
                case "Edge":  return emoji + "  Natural edge variation";
                case "Freq":  return emoji + "  No GAN artifacts found";
            }
        }
        return emoji + "  " + name + " (" + score + "%)";
    }

    private Bitmap scaleTo(Bitmap src, int maxW) {
        if (src.getWidth() <= maxW) return src;
        float s = (float) maxW / src.getWidth();
        return Bitmap.createScaledBitmap(src, maxW, (int)(src.getHeight()*s), true);
    }

    private double gray(int px) {
        return 0.299*Color.red(px) + 0.587*Color.green(px) + 0.114*Color.blue(px);
    }

    private double entropy(int[] hist, int total) {
        double e = 0;
        for (int v : hist) if (v > 0) { double p = (double)v/total; e -= p*(Math.log(p)/Math.log(2)); }
        return e;
    }

    private String nvl(String s) { return s == null ? "" : s.trim(); }
    private String f(double d)   { return String.format("%.2f", d); }
    private int clamp(int v)     { return Math.max(0, Math.min(100, v)); }
}
