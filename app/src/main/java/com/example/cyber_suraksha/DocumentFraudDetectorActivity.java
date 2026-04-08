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

public class DocumentFraudDetectorActivity extends AppCompatActivity {

    private MaterialCardView cardUpload;
    private ImageView ivSelectedImage;
    private View layoutPickPrompt, layoutAnalyzing;
    private TextView tvAnalyzingStep;

    private MaterialCardView cardVerdict;
    private TextView tvVerdictIcon, tvVerdictLabel, tvConfidenceLabel, tvAiPct;
    private TextView tvFactor1, tvFactor2, tvFactor3, tvCriteriaNote;

    private MaterialCardView cardOverall;
    private TextView tvVerdict, tvOverallPct, tvOverallDetail;
    private ProgressBar progressOverall;

    private MaterialCardView cardChecks;
    private View rowMicroprint, rowTemplate, rowFont, rowHologram, rowLighting, rowSplice;

    private MaterialButton btnAnalyze;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler   = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String> pickImage =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) startAnalysis(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_document_fraud_detector);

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
        rowMicroprint = findViewById(R.id.rowMicroprint);
        rowTemplate   = findViewById(R.id.rowTemplate);
        rowFont       = findViewById(R.id.rowFont);
        rowHologram   = findViewById(R.id.rowHologram);
        rowLighting   = findViewById(R.id.rowLighting);
        rowSplice     = findViewById(R.id.rowSplice);
        btnAnalyze    = findViewById(R.id.btnAnalyzeDocument);

        cardUpload.setOnClickListener(v -> pickImage.launch("image/*"));
        btnAnalyze.setOnClickListener(v -> pickImage.launch("image/*"));
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
    }

    private void startAnalysis(Uri uri) {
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
                DocumentAnalysisEngine engine = new DocumentAnalysisEngine(this);

                step("Scanning Microprint...",        350);
                step("Verifying Templates...",        400);
                step("Analyzing Fonts...",            350);
                step("Checking Holograms...",         300);
                step("Inspecting Lighting...",        300);
                step("Detecting Splices...",          300);

                DocumentAnalysisEngine.AnalysisResult result = engine.analyze(uri, bmp);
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

    private void showResults(DocumentAnalysisEngine.AnalysisResult r) {
        layoutAnalyzing.setVisibility(View.GONE);

        int c = r.verdictColor;

        String icon;
        if (r.verdict.equals("GENUINE DOCUMENT"))  icon = "✅";
        else if (r.verdict.equals("FAKE / MANIPULATED")) icon = "🚨";
        else                                       icon = "⚠️";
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
        fadeIn(cardVerdict, 0);

        tvVerdict.setText("Fraud Probability Score");
        tvVerdict.setTextColor(c);
        tvOverallPct.setText(r.overallScore + "%");
        tvOverallPct.setTextColor(c);
        progressOverall.setProgress(r.overallScore);
        progressOverall.setProgressTintList(ColorStateList.valueOf(c));

        tvOverallDetail.setText(
            r.isFake()
            ? r.overallScore >= 75
                ? "Multiple strong signals indicate severe document tampering."
                : "Majority of signals indicate possible manipulation or forgery."
            : r.overallScore < 40
                ? "Signals consistently indicate a genuine physical document."
                : "Signals are mixed — unable to determine authenticity with confidence."
        );
        fadeIn(cardOverall, 150);

        bindRow(rowMicroprint, "1. Microprint Detail",   r.microprintScore, r.microprintDetail);
        bindRow(rowTemplate,   "2. Template Alignment",  r.templateScore, r.templateDetail);
        bindRow(rowFont,       "3. Font Consistency",    r.fontScore, r.fontDetail);
        bindRow(rowHologram,   "4. Hologram Spectrum",   r.hologramScore, r.hologramDetail);
        bindRow(rowLighting,   "5. Lighting Variance",   r.lightingScore, r.lightingDetail);
        bindRow(rowSplice,     "6. Splice Detection",    r.spliceScore, r.spliceDetail);
        fadeIn(cardChecks, 300);

        btnAnalyze.setText("Analyze Another Document");
        btnAnalyze.setEnabled(true);
    }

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
