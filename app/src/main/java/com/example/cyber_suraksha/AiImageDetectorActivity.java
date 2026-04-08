package com.example.cyber_suraksha;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AiImageDetectorActivity extends AppCompatActivity {

    // Upload zone
    private MaterialCardView cardUpload;
    private ImageView ivSelectedImage;
    private View layoutPickPrompt, layoutAnalyzing;
    private TextView tvAnalyzingStep;

    // Verdict banner
    private MaterialCardView cardVerdict;
    private TextView tvVerdictIcon, tvVerdictLabel, tvConfidenceLabel, tvAiPct;
    private TextView tvFactor1, tvFactor2, tvFactor3, tvCriteriaNote;

    // Overall card
    private MaterialCardView cardOverall;
    private TextView tvVerdict, tvOverallPct, tvOverallDetail;
    private ProgressBar progressOverall;

    // Signal breakdown rows
    private MaterialCardView cardChecks;
    private View rowExif, rowEla, rowNoise, rowColor, rowEdge, rowFreq;

    private MaterialButton btnAnalyze;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler   = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String> pickImage =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) startAnalysis(uri);
            });

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_image_detector);

        cardUpload       = findViewById(R.id.cardUpload);
        ivSelectedImage  = findViewById(R.id.ivSelectedImage);
        layoutPickPrompt = findViewById(R.id.layoutPickPrompt);
        layoutAnalyzing  = findViewById(R.id.layoutAnalyzing);
        tvAnalyzingStep  = findViewById(R.id.tvAnalyzingStep);

        cardVerdict       = findViewById(R.id.cardVerdict);
        tvVerdictIcon     = findViewById(R.id.tvVerdictIcon);
        tvVerdictLabel    = findViewById(R.id.tvVerdictLabel);
        tvConfidenceLabel = findViewById(R.id.tvConfidenceLabel);
        tvAiPct           = findViewById(R.id.tvAiPct);
        tvFactor1         = findViewById(R.id.tvFactor1);
        tvFactor2         = findViewById(R.id.tvFactor2);
        tvFactor3         = findViewById(R.id.tvFactor3);
        tvCriteriaNote    = findViewById(R.id.tvCriteriaNote);

        cardOverall      = findViewById(R.id.cardOverall);
        tvVerdict        = findViewById(R.id.tvVerdict);
        tvOverallPct     = findViewById(R.id.tvOverallPct);
        tvOverallDetail  = findViewById(R.id.tvOverallDetail);
        progressOverall  = findViewById(R.id.progressOverall);

        cardChecks = findViewById(R.id.cardChecks);
        rowExif    = findViewById(R.id.rowExif);
        rowEla     = findViewById(R.id.rowEla);
        rowNoise   = findViewById(R.id.rowNoise);
        rowColor   = findViewById(R.id.rowColor);
        rowEdge    = findViewById(R.id.rowEdge);
        rowFreq    = findViewById(R.id.rowFreq);
        btnAnalyze = findViewById(R.id.btnAnalyzeImage);

        cardUpload.setOnClickListener(v -> pickImage.launch("image/*"));
        btnAnalyze.setOnClickListener(v -> pickImage.launch("image/*"));
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
    }

    // ─── Analysis flow ────────────────────────────────────────────────────────

    private void startAnalysis(Uri uri) {
        // Show image preview with analyzing overlay
        try {
            Bitmap bmp = getSafeScaledBitmap(uri, 1024);
            if (bmp != null) {
                ivSelectedImage.setImageBitmap(bmp);
                ivSelectedImage.setVisibility(View.VISIBLE);
            }
            layoutPickPrompt.setVisibility(View.GONE);
        } catch (Exception ignored) {}

        layoutAnalyzing.setVisibility(View.VISIBLE);
        cardVerdict.setVisibility(View.GONE);
        cardOverall.setVisibility(View.GONE);
        cardChecks.setVisibility(View.GONE);
        btnAnalyze.setEnabled(false);

        executor.execute(() -> {
            try {
                Bitmap bmp = getSafeScaledBitmap(uri, 1024);
                if (bmp == null) return;
                ImageAnalysisEngine engine = new ImageAnalysisEngine(this);

                // Narrate each step
                step("Checking EXIF metadata...",        350);
                step("Running Error Level Analysis...",  400);
                step("Analyzing noise pattern...",       350);
                step("Checking color distribution...",   300);
                step("Running edge coherence test...",   300);
                step("Detecting GAN artifacts...",       300);

                ImageAnalysisEngine.AnalysisResult result = engine.analyze(uri, bmp);
                mainHandler.post(() -> showResults(result));

            } catch (Exception e) {
                mainHandler.post(() -> {
                    layoutAnalyzing.setVisibility(View.GONE);
                    btnAnalyze.setEnabled(true);
                });
            }
        });
    }

    private void step(String text, long ms) {
        mainHandler.post(() -> tvAnalyzingStep.setText(text));
        try { Thread.sleep(ms); } catch (Exception ignored) {}
    }

    // ─── Render results ───────────────────────────────────────────────────────

    private void showResults(ImageAnalysisEngine.AnalysisResult r) {
        layoutAnalyzing.setVisibility(View.GONE);

        // ── Verdict banner ──
        int c = r.verdictColor;

        // Icon
        String icon;
        if (r.verdict.equals("GENUINE"))      icon = "✅";
        else                                  icon = "⚠️";
        tvVerdictIcon.setText(icon);

        tvVerdictLabel.setText(r.verdict);
        tvVerdictLabel.setTextColor(c);

        tvConfidenceLabel.setText(r.confidenceLabel);
        tvConfidenceLabel.setTextColor(c);

        tvAiPct.setText(r.overallScore + "%");
        tvAiPct.setTextColor(c);
        tvAiPct.setBackgroundColor(withAlpha(c, 50));

        // Dynamic stroke color on verdict card
        cardVerdict.setStrokeColor(c);

        // Key factors (up to 3)
        TextView[] ftvs = { tvFactor1, tvFactor2, tvFactor3 };
        for (int i = 0; i < ftvs.length; i++) {
            if (i < r.keyFactors.size()) {
                ftvs[i].setText(r.keyFactors.get(i));
                ftvs[i].setTextColor(c);
                ftvs[i].setVisibility(View.VISIBLE);
            } else {
                ftvs[i].setVisibility(View.GONE);
            }
        }
        tvCriteriaNote.setText(r.criteriaNote);

        fadeIn(cardVerdict, 0);

        // ── Overall bar card ──
        tvVerdict.setText("AI Probability Score");
        tvVerdict.setTextColor(c);
        tvOverallPct.setText(r.overallScore + "%");
        tvOverallPct.setTextColor(c);
        progressOverall.setProgress(r.overallScore);
        progressOverall.setProgressTintList(ColorStateList.valueOf(c));

        tvOverallDetail.setText(
            r.isAi()
            ? r.overallScore >= 75
                ? "Multiple strong signals independently confirm AI generation."
                : "Majority of signals indicate AI generation or heavy editing."
            : r.overallScore < 40
                ? "Signals consistently indicate an authentic photographic image."
                : "Signals are mixed — unable to determine origin with confidence."
        );
        fadeIn(cardOverall, 150);

        // ── Signal breakdown ──
        bindRow(rowExif,  "1. EXIF Metadata",        r.exifScore,  r.exifDetail);
        bindRow(rowEla,   "2. Error Level Analysis",  r.elaScore,   r.elaDetail);
        bindRow(rowNoise, "3. Noise Pattern",         r.noiseScore, r.noiseDetail);
        bindRow(rowColor, "4. Color Distribution",    r.colorScore, r.colorDetail);
        bindRow(rowEdge,  "5. Edge Coherence",        r.edgeScore,  r.edgeDetail);
        bindRow(rowFreq,  "6. GAN Artifact Scan",     r.freqScore,  r.freqDetail);
        fadeIn(cardChecks, 300);

        btnAnalyze.setText("Analyze Another Image");
        btnAnalyze.setEnabled(true);
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private void bindRow(View row, String name, int score, String detail) {
        if (row == null) return;
        TextView tvName   = row.findViewById(R.id.tvCheckName);
        TextView tvScore  = row.findViewById(R.id.tvCheckScore);
        TextView tvDetail = row.findViewById(R.id.tvCheckDetail);
        ProgressBar bar   = row.findViewById(R.id.progressCheck);

        if (tvName != null)   tvName.setText(name);
        if (tvDetail != null) tvDetail.setText(detail);

        int color;
        String label;
        if (score >= 70)      { color = 0xFFE74C3C; label = "HIGH  "; }
        else if (score >= 50) { color = 0xFFFF6B35; label = "MED   "; }
        else if (score >= 30) { color = 0xFFF1C40F; label = "LOW   "; }
        else                  { color = 0xFF2ECC71; label = "CLEAN "; }

        if (tvScore != null) {
            tvScore.setText(label + score + "%");
            tvScore.setTextColor(color);
        }
        if (bar != null) {
            bar.setProgress(score);
            bar.setProgressTintList(ColorStateList.valueOf(color));
        }
    }

    private void fadeIn(View v, long delay) {
        v.setAlpha(0f);
        v.setVisibility(View.VISIBLE);
        v.animate().alpha(1f).setDuration(400).setStartDelay(delay).start();
    }

    private int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    private Bitmap getSafeScaledBitmap(Uri uri, int maxDim) {
        try {
            java.io.InputStream is = getContentResolver().openInputStream(uri);
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeStream(is, null, o);
            is.close();

            int scale = 1;
            while ((o.outWidth / scale / 2) >= maxDim || (o.outHeight / scale / 2) >= maxDim) {
                scale *= 2;
            }

            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = scale;
            is = getContentResolver().openInputStream(uri);
            Bitmap bmp = android.graphics.BitmapFactory.decodeStream(is, null, o2);
            is.close();
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
