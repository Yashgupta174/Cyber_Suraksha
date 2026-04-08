package com.example.cyber_suraksha;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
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

public class DeepfakeDetectorActivity extends AppCompatActivity {

    // Upload zone
    private MaterialCardView cardUpload;
    private ImageView ivVideoThumb, ivPlayOverlay;
    private View layoutPickPrompt, layoutAnalyzing;
    private TextView tvAnalyzingStep;

    // Video info bar
    private MaterialCardView cardVideoInfo;
    private TextView tvVideoRes, tvVideoDur, tvVideoCodec, tvVideoBitrate, tvFrameCount;

    // Verdict banner
    private MaterialCardView cardVerdict;
    private TextView tvVerdictIcon, tvVerdictLabel, tvConfidenceLabel, tvAiPct;
    private TextView tvFactor1, tvFactor2, tvFactor3, tvCriteriaNote;

    // Overall card
    private MaterialCardView cardOverall;
    private TextView tvOverallPct, tvOverallDetail;
    private ProgressBar progressOverall;

    // Signal rows
    private MaterialCardView cardChecks;
    private View rowMeta, rowTemporal, rowNoise, rowEla, rowLuma, rowBlock;

    private MaterialButton btnAnalyze;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler   = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String> pickVideo =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) startAnalysis(uri);
            });

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_deepfake_detector);

        cardUpload      = findViewById(R.id.cardUpload);
        ivVideoThumb    = findViewById(R.id.ivVideoThumb);
        ivPlayOverlay   = findViewById(R.id.ivPlayOverlay);
        layoutPickPrompt= findViewById(R.id.layoutPickPrompt);
        layoutAnalyzing = findViewById(R.id.layoutAnalyzing);
        tvAnalyzingStep = findViewById(R.id.tvAnalyzingStep);

        cardVideoInfo   = findViewById(R.id.cardVideoInfo);
        tvVideoRes      = findViewById(R.id.tvVideoRes);
        tvVideoDur      = findViewById(R.id.tvVideoDur);
        tvVideoCodec    = findViewById(R.id.tvVideoCodec);
        tvVideoBitrate  = findViewById(R.id.tvVideoBitrate);
        tvFrameCount    = findViewById(R.id.tvFrameCount);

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
        tvOverallPct     = findViewById(R.id.tvOverallPct);
        tvOverallDetail  = findViewById(R.id.tvOverallDetail);
        progressOverall  = findViewById(R.id.progressOverall);

        cardChecks  = findViewById(R.id.cardChecks);
        rowMeta     = findViewById(R.id.rowMeta);
        rowTemporal = findViewById(R.id.rowTemporal);
        rowNoise    = findViewById(R.id.rowNoise);
        rowEla      = findViewById(R.id.rowEla);
        rowLuma     = findViewById(R.id.rowLuma);
        rowBlock    = findViewById(R.id.rowBlock);
        btnAnalyze  = findViewById(R.id.btnAnalyzeVideo);

        cardUpload.setOnClickListener(v -> pickVideo.launch("video/*"));
        btnAnalyze.setOnClickListener(v -> pickVideo.launch("video/*"));
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
    }

    // ─── Analysis flow ────────────────────────────────────────────────────────

    private void startAnalysis(Uri uri) {
        // Show thumbnail
        try {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            mmr.setDataSource(this, uri);
            Bitmap thumb = mmr.getFrameAtTime(500_000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            mmr.release();
            if (thumb != null) {
                ivVideoThumb.setImageBitmap(thumb);
                ivVideoThumb.setVisibility(View.VISIBLE);
                ivPlayOverlay.setVisibility(View.VISIBLE);
                layoutPickPrompt.setVisibility(View.GONE);
            }
        } catch (Exception ignored) {}

        layoutAnalyzing.setVisibility(View.VISIBLE);
        cardVideoInfo.setVisibility(View.GONE);
        cardVerdict.setVisibility(View.GONE);
        cardOverall.setVisibility(View.GONE);
        cardChecks.setVisibility(View.GONE);
        btnAnalyze.setEnabled(false);

        executor.execute(() -> {
            try {
                VideoAnalysisEngine engine = new VideoAnalysisEngine(this);
                VideoAnalysisEngine.VideoResult result = engine.analyze(uri, msg ->
                        mainHandler.post(() -> tvAnalyzingStep.setText(msg)));
                mainHandler.post(() -> showResults(result));
            } catch (Exception e) {
                mainHandler.post(() -> {
                    layoutAnalyzing.setVisibility(View.GONE);
                    btnAnalyze.setEnabled(true);
                    tvAnalyzingStep.setText("Analysis failed: " + e.getMessage());
                });
            }
        });
    }

    // ─── Render results ───────────────────────────────────────────────────────

    private void showResults(VideoAnalysisEngine.VideoResult r) {
        layoutAnalyzing.setVisibility(View.GONE);
        ivPlayOverlay.setVisibility(View.GONE);

        // ── Video info bar ──
        tvVideoRes.setText(r.resolution != null ? r.resolution : "—");
        tvVideoDur.setText(r.durationMs > 0 ? formatDur(r.durationMs) : "—");
        tvVideoCodec.setText(r.codec != null ? r.codec.replace("video/", "") : "—");
        tvVideoBitrate.setText(r.bitrate != null ? r.bitrate : "—");
        tvFrameCount.setText(r.framesAnalyzed + " frames");
        fadeIn(cardVideoInfo, 0);

        // ── Verdict banner ──
        int c = r.verdictColor;
        String icon;
        switch (r.verdict) {
            case "DEEPFAKE DETECTED": icon = "🤖"; break;
            case "LIKELY AUTHENTIC":  icon = "✅"; break;
            default:                  icon = "⚠️"; break;
        }
        tvVerdictIcon.setText(icon);
        tvVerdictLabel.setText(r.verdict);
        tvVerdictLabel.setTextColor(c);
        tvConfidenceLabel.setText(r.confidenceLabel);
        tvConfidenceLabel.setTextColor(c);
        tvAiPct.setText(r.overallScore + "%");
        tvAiPct.setTextColor(c);
        tvAiPct.setBackgroundColor(withAlpha(c, 50));
        cardVerdict.setStrokeColor(c);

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
        fadeIn(cardVerdict, 80);

        // ── Overall bar ──
        tvOverallPct.setText(r.overallScore + "%");
        tvOverallPct.setTextColor(c);
        progressOverall.setProgress(r.overallScore);
        progressOverall.setProgressTintList(ColorStateList.valueOf(c));
        tvOverallDetail.setText(
            r.isDeepfake()
                ? r.overallScore >= 75
                    ? "Multiple strong independent signals confirm deepfake manipulation."
                    : "Majority of signals indicate AI face-swap or video manipulation."
                : r.overallScore < 40
                    ? "All signals are consistent with authentic, unaltered video footage."
                    : "Results are mixed — unable to determine origin with confidence."
        );
        fadeIn(cardOverall, 200);

        // ── Signal breakdown ──
        bindRow(rowMeta,     "1. Video Metadata",          r.metaScore,     r.metaDetail);
        bindRow(rowTemporal, "2. Temporal Consistency",    r.temporalScore, r.temporalDetail);
        bindRow(rowNoise,    "3. Noise Consistency",       r.noiseScore,    r.noiseDetail);
        bindRow(rowEla,      "4. ELA Temporal Analysis",   r.elaScore,      r.elaDetail);
        bindRow(rowLuma,     "5. Luminance Stability",     r.lumaScore,     r.lumaDetail);
        bindRow(rowBlock,    "6. Block Artifact Pattern",  r.blockScore,    r.blockDetail);
        fadeIn(cardChecks, 350);

        btnAnalyze.setText("Analyze Another Video");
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

        int color; String label;
        if      (score >= 70) { color = 0xFFE74C3C; label = "HIGH  "; }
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

    private String formatDur(long ms) {
        long secs = ms / 1000;
        return String.format("%d:%02d", secs / 60, secs % 60);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
