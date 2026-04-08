package com.example.cyber_suraksha;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.JsonObjectRequest;
import com.android.volley.toolbox.Volley;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.Text.Line;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MainActivity — full flow:
 * - capture image
 * - preprocess -> OCR
 * - extract amount, paidTo, txnId, utr
 * - show result dialog
 * - send to Supabase function (Volley)
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";

    // TODO: replace these with your actual Supabase function URL and anon key
    private static final String SUPABASE_FUNCTION_URL = "https://jigmhtygkhpclaebrtcw.supabase.co/functions/v1/verify-payment";
    private static final String SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImppZ21odHlna2hwY2xhZWJydGN3Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3NjUyODYzODQsImV4cCI6MjA4MDg2MjM4NH0.HxwiukePD7BteJN-zcjoCBn51zRrOMwxELb7pXc2Z08";

    private View featureScannerView;
    private Button btnScanReceipt;

    private ActivityResultLauncher<Uri> takePictureLauncher;
    private ActivityResultLauncher<String> requestCameraPermissionLauncher;
    private ActivityResultLauncher<Intent> callScreeningRoleLauncher;

    private Uri photoUri;
    private File photoFile;

    private RequestQueue queue;

    // small helper class to keep line text and bounding positions
    private static class LineItem {
        String text;
        int left, right, top, bottom, centerY;
        LineItem(String text, int left, int right, int top, int bottom) {
            this.text = text;
            this.left = left;
            this.right = right;
            this.top = top;
            this.bottom = bottom;
            this.centerY = (top + bottom) / 2;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        // window insets padding
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        // initialize Volley queue
        queue = Volley.newRequestQueue(this);

        // show last notification if available (keeps prior behavior)
        try {
            String latestNotification = MyNotificationListenerService.latestNotificationContent;
            if (latestNotification != null && !latestNotification.isEmpty())
                Toast.makeText(this, latestNotification, Toast.LENGTH_LONG).show();
        } catch (Exception ignored) {}

        featureScannerView = findViewById(R.id.feature_scanner);
        btnScanReceipt = findViewById(R.id.btnScanReceipt);

        // permission launcher for camera
        requestCameraPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isGranted -> {
                    if (isGranted) startHighResCapture();
                    else Toast.makeText(this, "Camera permission is required.", Toast.LENGTH_SHORT).show();
                }
        );

        // launcher to take picture to Uri (high-res)
        takePictureLauncher = registerForActivityResult(
                new ActivityResultContracts.TakePicture(),
                success -> {
                    if (success && photoFile != null) {
                        try {
                            Bitmap bmp = loadBitmapFromFile(photoFile);
                            if (bmp == null) {
                                Toast.makeText(this, "Failed to read captured image.", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            int rot = getExifRotation(photoFile.getAbsolutePath());
                            if (rot != 0) bmp = rotateBitmap(bmp, rot);
                            Bitmap pre = preprocessBitmap(bmp);
                            runTextRecognition(pre);
                        } catch (Exception e) {
                            Log.e(TAG, "process error: " + e.getMessage());
                            Toast.makeText(this, "Failed to process image.", Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        Toast.makeText(this, "Capture cancelled.", Toast.LENGTH_SHORT).show();
                    }
                }
        );

        // Launcher for call screening role request
        callScreeningRoleLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        Toast.makeText(this, "Call Guard Activated! Scam calls will be blocked.", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "Call Guard activation cancelled.", Toast.LENGTH_SHORT).show();
                    }
                }
        );

        View.OnClickListener openCameraListener = v -> {
            if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA);
            } else {
                startHighResCapture();
            }
        };

        if (featureScannerView != null) featureScannerView.setOnClickListener(openCameraListener);
        if (btnScanReceipt != null) btnScanReceipt.setOnClickListener(openCameraListener);

        // AI Detection feature card listeners
        View cardDeepfakeVideo = findViewById(R.id.feature_deepfake_video);
        if (cardDeepfakeVideo != null) {
            cardDeepfakeVideo.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, DeepfakeDetectorActivity.class);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            });
        }

        View cardAiImage = findViewById(R.id.feature_ai_image);
        if (cardAiImage != null) {
            cardAiImage.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, AiImageDetectorActivity.class);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            });
        }

        View cardDocumentDetector = findViewById(R.id.feature_document_detector);
        if (cardDocumentDetector != null) {
            cardDocumentDetector.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, DocumentFraudDetectorActivity.class);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            });
        }

        View featureCallGuard = findViewById(R.id.feature_call_guard);
        if (featureCallGuard != null) {
            featureCallGuard.setOnClickListener(v -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    android.app.role.RoleManager roleManager = (android.app.role.RoleManager) getSystemService(Context.ROLE_SERVICE);
                    if (roleManager != null && roleManager.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
                        if (roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
                            Toast.makeText(this, "Call Guard is already active!", Toast.LENGTH_SHORT).show();
                        } else {
                            Intent intent = roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING);
                            callScreeningRoleLauncher.launch(intent);
                        }
                    } else {
                        Toast.makeText(this, "Call Guard not supported on this device.", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    Toast.makeText(this, "Call Guard requires Android 10 or higher.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        // Stats Hub click listener to open the Notification Log
        View cardThreatsBlocked = findViewById(R.id.cardThreatsBlocked);
        if (cardThreatsBlocked != null) {
            cardThreatsBlocked.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, NotificationLogActivity.class);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            });
        }

        View cardThreatsScanned = findViewById(R.id.cardThreatsScanned);
        if (cardThreatsScanned != null) {
            cardThreatsScanned.setOnClickListener(v -> {
                // Also opens the log (but could default to a different tab if implemented)
                Intent intent = new Intent(MainActivity.this, NotificationLogActivity.class);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateDashboardStats();
    }

    private void updateDashboardStats() {
        TextView tvBlocked = findViewById(R.id.tvBlocked);
        TextView tvScanned = findViewById(R.id.tvScanned);
        
        if (tvBlocked != null && tvScanned != null) {
            NotificationLogStore store = NotificationLogStore.get(this);
            int totalScanned = store.loadAll().size();
            int totalBlocked = store.countByVerdict("SCAM");
            
            tvScanned.setText(String.valueOf(totalScanned));
            tvBlocked.setText(String.valueOf(totalBlocked));
        }
    }

    // ---------- camera helpers ----------
    private void startHighResCapture() {
        try {
            photoFile = createImageFile();
            String authority = getPackageName() + ".provider";
            photoUri = FileProvider.getUriForFile(this, authority, photoFile);
            takePictureLauncher.launch(photoUri);
        } catch (Exception e) {
            Log.e(TAG, "startHighResCapture error: " + e.getMessage());
            Toast.makeText(this, "Unable to start camera.", Toast.LENGTH_SHORT).show();
        }
    }

    private File createImageFile() throws Exception {
        String name = "receipt_" + System.currentTimeMillis();
        File storageDir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if (storageDir == null) storageDir = getCacheDir();
        return File.createTempFile(name, ".jpg", storageDir);
    }

    private Bitmap loadBitmapFromFile(File file) {
        try (InputStream is = new FileInputStream(file)) {
            return android.graphics.BitmapFactory.decodeStream(is);
        } catch (Exception e) {
            Log.e(TAG, "loadBitmapFromFile failed: " + e.getMessage());
            return null;
        }
    }

    private int getExifRotation(String path) {
        try {
            ExifInterface exif = new ExifInterface(path);
            int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (o) {
                case ExifInterface.ORIENTATION_ROTATE_90: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270: return 270;
                default: return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    private Bitmap rotateBitmap(Bitmap src, int degrees) {
        if (degrees == 0) return src;
        Matrix m = new Matrix();
        m.postRotate(degrees);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    // ---------- preprocess ----------
    private Bitmap preprocessBitmap(Bitmap src) {
        if (src == null) return null;
        int maxDim = 2200;
        int w = src.getWidth(), h = src.getHeight();
        if (Math.max(w, h) > maxDim) {
            float scale = maxDim / (float)Math.max(w, h);
            src = Bitmap.createScaledBitmap(src, (int)(w*scale), (int)(h*scale), true);
        }

        Bitmap bmp = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint paint = new Paint();
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0f);
        float contrast = 1.3f;
        float translate = (-0.5f * contrast + 0.5f) * 255f;
        ColorMatrix cm2 = new ColorMatrix(new float[]{
                contrast,0,0,0,translate,
                0,contrast,0,0,translate,
                0,0,contrast,0,translate,
                0,0,0,1,0
        });
        cm.postConcat(cm2);
        paint.setColorFilter(new ColorMatrixColorFilter(cm));
        c.drawBitmap(src, 0, 0, paint);

        // simple thresholding to improve OCR contrast
        Bitmap mono = Bitmap.createBitmap(bmp.getWidth(), bmp.getHeight(), Bitmap.Config.ARGB_8888);
        for (int y = 0; y < bmp.getHeight(); y++) {
            for (int x = 0; x < bmp.getWidth(); x++) {
                int p = bmp.getPixel(x, y);
                int gray = (Color.red(p) + Color.green(p) + Color.blue(p)) / 3;
                int v = gray > 120 ? 255 : 0;
                mono.setPixel(x, y, Color.rgb(v, v, v));
            }
        }
        return mono;
    }

    // ---------- OCR ----------
    private void runTextRecognition(Bitmap bitmap) {
        if (bitmap == null) {
            Toast.makeText(this, "Image not available.", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Scanning receipt...", Toast.LENGTH_SHORT).show();
        try {
            InputImage image = InputImage.fromBitmap(bitmap, 0);
            TextRecognition.getClient(new TextRecognizerOptions.Builder().build())
                    .process(image)
                    .addOnSuccessListener(result -> {
                        Log.d(TAG, "OCR full text:\n" + result.getText());
                        Map<String, String> out = extractPaymentFields(result);
                        String amount = out.get("amount");
                        String paidTo = out.get("paidTo");
                        String txn = out.get("transactionId");
                        String utr = out.get("utr");
                        showResultDialog(amount, paidTo, txn, utr, result.getText());
                    })
                    .addOnFailureListener(e -> {
                        Log.e(TAG, "OCR failed: " + e.getMessage());
                        Toast.makeText(MainActivity.this, "Text recognition failed.", Toast.LENGTH_SHORT).show();
                    });
        } catch (Exception e) {
            Log.e(TAG, "runTextRecognition error: " + e.getMessage());
            Toast.makeText(this, "OCR error.", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- extraction ----------
    private Map<String, String> extractPaymentFields(Text result) {
        Map<String,String> out = new HashMap<>();
        out.put("amount", null);
        out.put("paidTo", null);
        out.put("transactionId", null);
        out.put("utr", null);

        List<LineItem> lines = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Line line : block.getLines()) {
                Rect r = line.getBoundingBox();
                int left = (r != null) ? r.left : 0;
                int right = (r != null) ? r.right : 0;
                int top = (r != null) ? r.top : 0;
                int bottom = (r != null) ? r.bottom : 0;
                lines.add(new LineItem(line.getText(), left, right, top, bottom));
            }
        }

        String full = result.getText();

        // 1) Amount detection (prefer currency-marked lines)
        String amount = null;
        double bestVal = -1;
        int bestRight = -1;
        for (LineItem li : lines) {
            String t = li.text;
            if (t == null) continue;
            String tn = t.replace('\u00A0', ' ').replace("\u200B", "");
            if (tn.contains("\u20B9") || tn.toLowerCase().contains("rs") || tn.toLowerCase().contains("inr")) {
                String val = searchNumberInText(tn);
                if (val != null) {
                    int r = li.right;
                    try {
                        double dv = Double.parseDouble(val.replaceAll("[,\\s]", ""));
                        if (r > bestRight || (r == bestRight && dv > bestVal)) {
                            bestRight = r;
                            bestVal = dv;
                            amount = val;
                        }
                    } catch (Exception e) {
                        if (amount == null) amount = val;
                    }
                }
            }
        }
        if (amount == null) {
            StringBuilder sb = new StringBuilder();
            for (LineItem li : lines) sb.append(li.text).append("\n");
            amount = searchNumberInText(sb.toString());
        }
        out.put("amount", amount);

        // 2) Paid to (prefer top-most human-readable name)
        String paidTo = null;
        lines.sort(Comparator.comparingInt(li -> li.centerY));
        for (LineItem li : lines) {
            String t = li.text.trim();
            if (t.length() < 3) continue;
            String lower = t.toLowerCase();
            if (lower.contains("transaction") || lower.contains("transfer") || lower.contains("paid to") || lower.contains("transfer details")) continue;
            if (!t.matches(".*\\d.*")) {
                String[] parts = t.split("\\s+");
                int wordCount = 0;
                for (String p: parts) if (p.trim().length()>1) wordCount++;
                if (wordCount >= 2 && t.matches(".*[A-Za-z].*")) {
                    paidTo = t;
                    break;
                }
            }
        }
        if (paidTo == null) {
            for (LineItem li : lines) {
                String lower = li.text.toLowerCase();
                if (lower.contains("paid to")) {
                    paidTo = li.text.replaceAll("(?i)paid to[:\\s]*", "").trim();
                    break;
                }
            }
        }
        out.put("paidTo", paidTo);

        // 3) Transaction ID
        String transactionId = findTokenAfterKeyword(full, "(?i)transaction\\s*id[:\\s]*([A-Za-z0-9\\-]{6,40})");
        if (transactionId == null) transactionId = findTokenAfterKeyword(full, "(?i)txn[:\\s]*([A-Za-z0-9\\-]{6,40})");
        if (transactionId == null) {
            Pattern pT = Pattern.compile("\\b(T[0-9A-Za-z\\-]{6,40})\\b");
            Matcher mT = pT.matcher(full);
            if (mT.find()) transactionId = mT.group(1);
        }
        out.put("transactionId", transactionId);

        // 4) UTR detection
        String utr = findTokenAfterKeyword(full, "(?i)utr[:\\s]*([A-Za-z0-9]{6,30})");
        if (utr == null) utr = findTokenAfterKeyword(full, "(?i)utr\\s*[:\\-]?\\s*([0-9]{6,30})");
        if (utr == null) {
            Pattern pNum = Pattern.compile("\\b(\\d{9,24})\\b");
            Matcher mNum = pNum.matcher(full.replaceAll("[\\n\\r]", " "));
            if (mNum.find()) utr = mNum.group(1);
        }
        out.put("utr", utr);

        return out;
    }

    private String findTokenAfterKeyword(String text, String regex) {
        try {
            Pattern p = Pattern.compile(regex);
            Matcher m = p.matcher(text);
            if (m.find()) return m.group(1).trim();
        } catch (Exception ignored) {}
        return null;
    }

    // improved amount extraction regex
    private String searchNumberInText(String text) {
        if (text == null) return null;
        text = text.replace('\u00A0', ' ').replace("\u200B", "");

        Pattern p1 = Pattern.compile("(?:\\u20B9|Rs\\.?|INR)\\s*([0-9]{1,3}(?:[,\\s][0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)", Pattern.CASE_INSENSITIVE);
        Pattern p2 = Pattern.compile("\\b([0-9]{1,6}(?:\\.[0-9]{1,2})?)\\b");

        Matcher m1 = p1.matcher(text);
        String bestStr = null;
        double bestVal = -1;
        while (m1.find()) {
            String s = m1.group(1);
            try {
                String cleaned = s.replaceAll("[,\\s]", "");
                double v = Double.parseDouble(cleaned);
                if (v > bestVal) {
                    bestVal = v;
                    bestStr = String.format(Locale.ROOT, "%.2f", v);
                }
            } catch (Exception ignored) {}
        }
        if (bestStr != null) return bestStr;

        Matcher m2 = p2.matcher(text);
        List<Double> found = new ArrayList<>();
        while (m2.find()) {
            String s = m2.group(1);
            try {
                double v = Double.parseDouble(s.replaceAll(",", ""));
                found.add(v);
            } catch (Exception ignored) {}
        }
        if (!found.isEmpty()) {
            double max = -1; int idx = -1;
            for (int i = 0; i < found.size(); i++) {
                if (found.get(i) > max) { max = found.get(i); idx = i; }
            }
            if (idx >= 0) return String.format(Locale.ROOT, "%.2f", found.get(idx));
        }
        return null;
    }

    // ---------- UI: show read-only extraction and verify ----------
    private void showResultDialog(String amount, String paidTo, String transactionId, String utr, String ocrPreview) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(14 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        TextView tAmount = new TextView(this);
        tAmount.setText("Amount: " + (amount != null ? "₹" + amount : "Not found"));
        layout.addView(tAmount);

        TextView tPaid = new TextView(this);
        tPaid.setText("Paid to: " + (paidTo != null ? paidTo : "Not found"));
        layout.addView(tPaid);

        TextView tTxn = new TextView(this);
        tTxn.setText("Transaction ID: " + (transactionId != null ? transactionId : "Not found"));
        layout.addView(tTxn);

        TextView tUtr = new TextView(this);
        tUtr.setText("UTR: " + (utr != null ? utr : "Not found"));
        layout.addView(tUtr);

        TextView tPreview = new TextView(this);
        tPreview.setText("\nOCR preview:\n" + (ocrPreview != null ? (ocrPreview.length()>500 ? ocrPreview.substring(0,500)+"..." : ocrPreview) : ""));
        layout.addView(tPreview);

        new AlertDialog.Builder(this)
                .setTitle("Receipt Data (auto-extracted)")
                .setView(layout)
                .setPositiveButton("Verify (send to server)", (d, w) -> {
                    // call verification API with extracted values
                    sendVerificationToServer(utr, transactionId, amount);
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------- network: send to Supabase Edge Function ----------
    private void sendVerificationToServer(String utr, String txnId, String amount) {
        if (SUPABASE_FUNCTION_URL.contains("YOUR-PROJECT") || SUPABASE_ANON_KEY.contains("YOUR_")) {
            showSimpleAlert("Config error", "Replace SUPABASE_FUNCTION_URL and SUPABASE_ANON_KEY with real values.");
            return;
        }

        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        boolean hasNet = false;
        if (cm != null) {
            Network nw = cm.getActiveNetwork();
            if (nw != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(nw);
                hasNet = caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
            }
        }
        if (!hasNet) {
            showSimpleAlert("No internet", "Please enable Wi-Fi or mobile data and try again.");
            return;
        }

        try {
            JSONObject payload = new JSONObject();
            payload.put("utr", utr != null ? utr : JSONObject.NULL);
            payload.put("amount", amount != null ? amount : JSONObject.NULL);
            payload.put("transaction_id", txnId != null ? txnId : JSONObject.NULL);

            JsonObjectRequest request = new JsonObjectRequest(
                    Request.Method.POST,
                    SUPABASE_FUNCTION_URL,
                    payload,
                    response -> {
                        // parse server response
                        boolean success = response.optBoolean("success", false);
                        String reason = response.optString("reason", "").toLowerCase(Locale.ROOT);

                        if (success) {
                            // Payment verified -> open verified activity
                            Intent intent = new Intent(MainActivity.this, result_payment_verified.class);
                            intent.putExtra("amount", amount);
                            intent.putExtra("transaction_id", txnId);
                            intent.putExtra("utr", utr);
                            startActivity(intent);
                        } else {
                            // Any non-success -> treat as "not verified / fraud"
                            // (also check reason text if needed)
                            Intent intent = new Intent(MainActivity.this, activity_payment_result_fraud.class);
                            intent.putExtra("amount", amount);
                            intent.putExtra("transaction_id", txnId);
                            intent.putExtra("utr", utr);
                            intent.putExtra("reason", reason);
                            startActivity(intent);
                        }
                    },
                    error -> {
                        // network / HTTP error handler
                        int status = -1;
                        String body = null;
                        if (error.networkResponse != null) {
                            status = error.networkResponse.statusCode;
                            try {
                                body = new String(error.networkResponse.data, "UTF-8");
                            } catch (Exception ignored) {}
                        }

                        // If server returned a JSON body, try parse it and decide
                        if (body != null) {
                            try {
                                JSONObject obj = new JSONObject(body);
                                boolean success = obj.optBoolean("success", false);
                                String reason = obj.optString("reason", "").toLowerCase(Locale.ROOT);
                                if (!success) {
                                    // server indicates not found / mismatch -> open fraud
                                    Intent intent = new Intent(MainActivity.this, activity_payment_result_fraud.class);
                                    intent.putExtra("amount", amount);
                                    intent.putExtra("transaction_id", txnId);
                                    intent.putExtra("utr", utr);
                                    intent.putExtra("reason", reason);
                                    startActivity(intent);
                                    return;
                                }
                            } catch (Exception ex) {
                                // ignore parse error and continue to show network message
                            }
                        }

                        // otherwise show user-friendly network error
                        String userMsg = "Failed to reach server.";
                        if (status == 401) userMsg = "Unauthorized (check anon key).";
                        else if (status == 404) userMsg = "Endpoint not found (check URL).";
                        else if (status == 500) userMsg = "Server error (check function logs).";
                        else if (error instanceof com.android.volley.NoConnectionError) userMsg = "No internet / DNS failure.";

                        showSimpleAlert("Network error", userMsg + (body != null ? ("\nServer: " + body) : ""));
                    }
            ) {
                @Override
                public Map<String, String> getHeaders() {
                    Map<String, String> h = new HashMap<>();
                    h.put("Content-Type", "application/json");
                    h.put("Authorization", "Bearer " + SUPABASE_ANON_KEY);
                    return h;
                }
            };

            queue.add(request);


            queue.add(request);
            Toast.makeText(this, "Verifying...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Log.e(TAG, "sendVerificationToServer error: " + e.getMessage());
            showSimpleAlert("Error", "Failed to build request.");
        }
    }

    private void showSimpleAlert(String title, String message) {
        runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show());
    }
}
