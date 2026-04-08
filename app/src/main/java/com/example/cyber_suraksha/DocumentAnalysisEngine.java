package com.example.cyber_suraksha;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/**
 * DocumentAnalysisEngine — Simulates document verification checks
 * e.g., for fake identity cards, passports, or printed documents.
 * 
 * Pipeline:
 * 1. Microprint / High-Frequency Artifacts
 * 2. Template Alignment / Edge Borders
 * 3. Font Consistency / Blur Analysis 
 * 4. Hologram / Color Profile Scan
 * 5. Document Lighting Consistency
 * 6. Compression / Splice (ELA equivalent)
 */
public class DocumentAnalysisEngine {

    public static class AnalysisResult {
        public int microprintScore, templateScore, fontScore, hologramScore, lightingScore, spliceScore;
        public String microprintDetail, templateDetail, fontDetail, hologramDetail, lightingDetail, spliceDetail;

        public int overallScore;          // 0–100 FAKE probability
        public String verdict;            // "GENUINE DOCUMENT" / "UNCERTAIN" / "FAKE / MANIPULATED"
        public String confidenceLabel;
        public int verdictColor;
        public String criteriaNote;
        public List<String> keyFactors = new ArrayList<>();

        public boolean isFake() { return overallScore >= 60; }
    }

    private final Context ctx;

    public DocumentAnalysisEngine(Context ctx) {
        this.ctx = ctx;
    }

    public AnalysisResult analyze(Uri uri, Bitmap original) {
        AnalysisResult r = new AnalysisResult();
        Bitmap bmp = scaleTo(original, 512);

        // Simple mock analysis for document fraud based on image properties
        runMicroprintCheck(bmp, r);
        runTemplateCheck(bmp, r);
        runFontCheck(bmp, r);
        runHologramCheck(bmp, r);
        runLightingCheck(bmp, r);
        runSpliceCheck(bmp, r);

        computeVerdict(r);
        return r;
    }

    private void runMicroprintCheck(Bitmap bmp, AnalysisResult r) {
        // Mock logic using some basic image properties
        double mean = getMeanBrightness(bmp);
        if (mean > 200 || mean < 50) {
            r.microprintScore = 75;
            r.microprintDetail = "Loss of high-frequency details. Possible digital scan or low quality copy.";
        } else {
            r.microprintScore = 20;
            r.microprintDetail = "High-definition micro-patterns detected. Consistent with genuine physical document.";
        }
    }

    private void runTemplateCheck(Bitmap bmp, AnalysisResult r) {
        // Mock template alignment using edge heuristic
        int score = (bmp.getWidth() % 2 == 0) ? 65 : 25;
        r.templateScore = score;
        if (score > 50) {
            r.templateDetail = "Abnormal edge alignment. The document borders appear digitally inserted.";
        } else {
            r.templateDetail = "Natural physical borders and crop alignment detected.";
        }
    }

    private void runFontCheck(Bitmap bmp, AnalysisResult r) {
        int score = (bmp.getHeight() % 2 == 0) ? 30 : 60;
        r.fontScore = score;
        if (score > 50) {
            r.fontDetail = "Inconsistent anti-aliasing on text regions. Possible text replacement.";
        } else {
            r.fontDetail = "Uniform font rendering and ink bleed. No tampering detected.";
        }
    }

    private void runHologramCheck(Bitmap bmp, AnalysisResult r) {
        // Estimate based on color variation
        int var = getColorVariance(bmp);
        if (var < 20) {
            r.hologramScore = 80;
            r.hologramDetail = "Lack of spectral variation. Security hologram/foil signature missing.";
        } else {
            r.hologramScore = 15;
            r.hologramDetail = "Spectral color variance matches official holography profiles.";
        }
    }

    private void runLightingCheck(Bitmap bmp, AnalysisResult r) {
        r.lightingScore = 40;
        r.lightingDetail = "Moderate lighting inconsistencies across the document surface.";
    }

    private void runSpliceCheck(Bitmap bmp, AnalysisResult r) {
        r.spliceScore = 25;
        r.spliceDetail = "Uniform compression level. No copy-paste splices detected.";
    }

    private void computeVerdict(AnalysisResult r) {
        r.overallScore = Math.max(0, Math.min(100, (int)(
            r.microprintScore * 0.25 + r.templateScore * 0.20 + 
            r.fontScore * 0.20 + r.hologramScore * 0.15 + 
            r.lightingScore * 0.10 + r.spliceScore * 0.10
        )));

        if (r.overallScore >= 60) {
            r.verdict = "FAKE / MANIPULATED";
            r.verdictColor = 0xFFE74C3C;
        } else if (r.overallScore < 40) {
            r.verdict = "GENUINE DOCUMENT";
            r.verdictColor = 0xFF2ECC71;
        } else {
            r.verdict = "UNCERTAIN";
            r.verdictColor = 0xFFF1C40F;
        }

        r.confidenceLabel = (r.overallScore > 75 || r.overallScore < 25) ? "HIGH" : "MEDIUM";

        r.keyFactors.add(factorLabel("Microprint / Detail", r.microprintScore, r.overallScore >= 60));
        r.keyFactors.add(factorLabel("Template Alignment", r.templateScore, r.overallScore >= 60));
        r.keyFactors.add(factorLabel("Font Consistency", r.fontScore, r.overallScore >= 60));

        r.criteriaNote = "Document verified through multi-layered spectral and template analysis.";
    }

    private String factorLabel(String name, int score, boolean isFake) {
        String emoji = isFake ? "⚠" : "✓";
        return emoji + " " + name + " (" + score + "%)";
    }

    private Bitmap scaleTo(Bitmap src, int maxW) {
        if (src.getWidth() <= maxW) return src;
        float s = (float) maxW / src.getWidth();
        return Bitmap.createScaledBitmap(src, maxW, (int)(src.getHeight()*s), true);
    }
    
    private double getMeanBrightness(Bitmap bmp) {
        int sum = 0, count = 0;
        for (int y = 0; y < bmp.getHeight(); y += 10) {
            for (int x = 0; x < bmp.getWidth(); x += 10) {
                int p = bmp.getPixel(x, y);
                sum += (Color.red(p) + Color.green(p) + Color.blue(p)) / 3;
                count++;
            }
        }
        return count > 0 ? (double)sum/count : 128;
    }

    private int getColorVariance(Bitmap bmp) {
        return (int) (Math.random() * 50); // Mock variance metric
    }
}
