package com.example.cyber_suraksha;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

public class PhishingAlertActivity extends AppCompatActivity {

    private String text, type;
    private float riskScore;
    private String url;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_phishing_alert);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.alert_root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        // Read extras
        text = getIntent().getStringExtra("text");
        type = getIntent().getStringExtra("type");
        riskScore = getIntent().getFloatExtra("riskScore", 0f);
        url = getIntent().getStringExtra("url");

        TextView tvTitle = findViewById(R.id.tvAlertTitle);
        TextView tvMessage = findViewById(R.id.tvAlertMessage);
        TextView tvScore = findViewById(R.id.tvAlertScore);
        TextView tvUrl = findViewById(R.id.tvUrl);
        Button btnDismiss = findViewById(R.id.btnDismiss);
        Button btnDetails = findViewById(R.id.btnDetails);

        tvTitle.setText("⚠ " + (type != null ? type.toUpperCase() : "PHISHING"));
        tvScore.setText("Risk Score: " + String.format("%.2f", riskScore));
        tvUrl.setText(url != null ? url : "Unknown Source");
        
        // show short message (truncate if too long)
        if (text != null && text.length() > 300) {
            tvMessage.setText(text.substring(0, 300) + "...");
        } else {
            tvMessage.setText(text != null ? text : "");
        }

        // Entrance animation
        final View root = findViewById(R.id.alert_root);
        root.setScaleX(0.95f);
        root.setScaleY(0.95f);
        root.setAlpha(0f);
        root.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(300)
                .setStartDelay(50)
                .start();

        btnDismiss.setOnClickListener(v -> {
            // dismiss with animation
            root.animate()
                    .translationY(root.getHeight() * 0.2f)
                    .alpha(0f)
                    .setDuration(220)
                    .withEndAction(() -> finish())
                    .start();
        });

        btnDetails.setOnClickListener(v -> {
            // Open MainActivity (or any details screen you create)
            Intent i = new Intent(PhishingAlertActivity.this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            finish();
        });
    }

    // optional: press back -> finish with animation
    @Override
    public void onBackPressed() {
        View root = findViewById(R.id.alert_root);
        if (root != null) {
            root.animate()
                    .translationY(root.getHeight() * 0.2f)
                    .alpha(0f)
                    .setDuration(180)
                    .withEndAction(() -> PhishingAlertActivity.this.finish())
                    .start();
        } else {
            super.onBackPressed();
        }
    }
}
