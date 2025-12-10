package com.example.cyber_suraksha;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;
import android.util.Patterns;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Notification listener that:
 * - reads notification text
 * - finds URLs and OTPs
 * - runs on-device heuristics
 * - calls server /url-check for reputation
 * - cancels malicious notifications and shows phishing alert
 */
public class MyNotificationListenerService extends NotificationListenerService {

    private static final String TAG = "NotificationListener";
    public static final String ACTION_NOTIFICATION_ANALYZED =
            "com.example.cyber_suraksha.NOTIFICATION_ANALYZED";

    // ------- START: Toast debounce helpers -------
    private final Map<String, Long> toastCooldown = new ConcurrentHashMap<>();
    private static final long TOAST_COOLDOWN_MS = 60_000; // 60 seconds cooldown per key

    // Server endpoint (replace with your server)
    private static final String URL_CHECK_ENDPOINT = "https://YOUR_SERVER_URL/url-check";

    // suspicious keywords (for simple scoring)
    private static final Set<String> SUSPICIOUS_KEYWORDS = new HashSet<>(Arrays.asList(
            "urgent", "verify", "verification", "blocked", "suspend", "limit", "failed",
            "transaction", "payment", "credited", "refund", "winner", "congratulations",
            "loan", "pan", "aadhar", "kyc", "upi", "account", "otp", "password", "update",
            "transfer", "wire", "transfered", "customer care", "refund", "click here", "verify now"
    ));

    // OTP and URL patterns
    private static final Pattern OTP_PATTERN = Pattern.compile("\\b(\\d{4,6})\\b"); // 4-6 digits
    private static final Pattern URL_PATTERN = Patterns.WEB_URL;

    // OkHttp client
    private static final OkHttpClient httpClient = new OkHttpClient.Builder()
            .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    // Simple in-memory cache for URL verdicts
    private static final Map<String, CacheEntry> urlCache = new ConcurrentHashMap<>();
    private static final long CACHE_TTL_MS = 30L * 60L * 1000L; // 30 minutes
    public static String latestNotificationContent;

    private static class CacheEntry {
        final boolean safe;
        final float serverScore; // 0..1
        final long ts;
        CacheEntry(boolean safe, float serverScore, long ts) { this.safe = safe; this.serverScore = serverScore; this.ts = ts; }
    }

    // Notification channel id for alerts
    private static final String ALERT_CHANNEL_ID = "cyber_suraksha_alerts";
    private static final int ALERT_NOTIFICATION_ID = 2345;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null || sbn.getNotification().extras == null) return;

        // Ignore notifications from our own app (prevent loops)
        try {
            String pkg = sbn.getPackageName();
            if (pkg != null && pkg.equals(getPackageName())) {
                Log.d(TAG, "Ignoring own app notification.");
                return;
            }
        } catch (Exception e) {
            // ignore
        }

        // get text (try multiple fields)
        CharSequence cs = sbn.getNotification().extras.getCharSequence("android.text");
        if (cs == null) cs = sbn.getNotification().extras.getCharSequence("android.bigText");
        if (cs == null) cs = sbn.getNotification().extras.getCharSequence("android.title");
        if (cs == null) return;

        String text = cs.toString();
        Log.d(TAG, "Notification text: " + text);

        // basic analysis
        analyzeNotification(sbn, text);
    }


    /**
     * Returns true if a toast should be shown for this key (and records the time).
     * Key can be a URL or package name. This prevents repeated toasts for same item.
     */
    private boolean shouldShowToastForKey(String key) {
        if (key == null) key = "global";
        long now = System.currentTimeMillis();
        Long last = toastCooldown.get(key);
        if (last == null || (now - last) > TOAST_COOLDOWN_MS) {
            toastCooldown.put(key, now);
            return true;
        }
        return false;
    }
    // ------- END: Toast debounce helpers -------
    private void analyzeNotification(StatusBarNotification sbn, String text) {
        if (TextUtils.isEmpty(text)) return;

        String normalized = text.toLowerCase(Locale.ROOT);

        // 1) Keyword score
        int matches = 0;
        for (String kw : SUSPICIOUS_KEYWORDS) {
            if (normalized.contains(kw)) matches++;
        }
        float keywordScore = Math.min(1.0f, matches / 3.0f); // 0..1 (higher means more suspicious)

        // 2) OTP detection
        Matcher otpMatcher = OTP_PATTERN.matcher(text);
        String foundOtp = null;
        if (otpMatcher.find()) foundOtp = otpMatcher.group(1);

        // 3) URL detection
        Matcher urlMatcher = URL_PATTERN.matcher(text);
        String foundUrl = null;
        if (urlMatcher.find()) {
            foundUrl = urlMatcher.group().trim();
            // strip trailing punctuation
            if (foundUrl.endsWith(".") || foundUrl.endsWith(",") || foundUrl.endsWith(";")) {
                foundUrl = foundUrl.substring(0, foundUrl.length()-1);
            }
        }

        // decide initial type (simple)
        String type = "clean";
        if (foundOtp != null) type = "otp";
        else if (foundUrl != null && keywordScore > 0) type = "phishing";
        else if (keywordScore >= 0.5) type = "suspicious";

        // base risk score (0..1), higher = more risky
        float baseRisk = keywordScore;
        if (foundUrl != null) baseRisk = Math.max(baseRisk, 0.6f);
        if (foundOtp != null) baseRisk = Math.max(baseRisk, 0.2f);

        // if a URL is present, run the URL safety flow (cache + server)
        if (foundUrl != null) {
            checkUrlThenAct(foundUrl, sbn, text, type, baseRisk, foundOtp);
        } else {
            // no URL -> proceed with existing behavior
            handleAfterAnalysis(type, sbn, text, baseRisk, foundOtp, null);
        }
    }

    /**
     * Check cache first, then server. Combine device heuristics and server score to decide.
     */
    private void checkUrlThenAct(String url, StatusBarNotification sbn, String text, String initialType, float baseRisk, String foundOtp) {
        if (TextUtils.isEmpty(url)) {
            handleAfterAnalysis(initialType, sbn, text, baseRisk, foundOtp, null);
            return;
        }

        // normalize
        url = url.trim();

        // compute device-side safety (0..1) quickly
        float deviceSafety = computeDeviceSafety(url); // 0..1 (1 safe, 0 unsafe)
        Log.d(TAG, "Device safety for url=" + url + " => " + deviceSafety);

        // if device says very unsafe, act immediately (but also fire async server check)
        if (deviceSafety < 0.25f) {
            Log.d(TAG, "Device heuristics mark URL as very unsafe -> act immediately.");
            // we will still call server in background to cache result, but block now
            String finalUrl = url;
            asyncServerCheck(url, (serverSafe, serverScore)-> {
                // cache server result
                urlCache.put(finalUrl, new CacheEntry(serverSafe, serverScore, System.currentTimeMillis()));
            });
            onDeterminedUnsafe(url, sbn, text, Math.max(baseRisk, 0.7f));
            return;
        }

        // check cache
        CacheEntry ce = urlCache.get(url);
        long now = System.currentTimeMillis();
        if (ce != null && (now - ce.ts) < CACHE_TTL_MS) {
            Log.d(TAG, "URL cache hit: " + url + " safe=" + ce.safe + " score=" + ce.serverScore);
            // blend scores: deviceSafety and serverScore
            float finalSafety = blendScores(deviceSafety, ce.serverScore);
            actOnFinalSafety(finalSafety, url, sbn, text, baseRisk, foundOtp);
            return;
        }

        // no cache -> call server async. While waiting, if deviceSafety is high, do nothing (non-blocking).
        String finalUrl1 = url;
        asyncServerCheck(url, (serverSafe, serverScore) -> {
            // cache
            urlCache.put(finalUrl1, new CacheEntry(serverSafe, serverScore, System.currentTimeMillis()));
            float finalSafety = blendScores(deviceSafety, serverScore);
            actOnFinalSafety(finalSafety, finalUrl1, sbn, text, baseRisk, foundOtp);
        });

        // if device safety is low-medium (between 0.25 and 0.6), show a non-blocking toast/warning until server replies.
        if (deviceSafety < 0.6f) {
            String toastMsg = "Possible suspicious link detected — verifying...";
            String toastKey = (url != null && !url.isEmpty()) ? url : "verifying";
            if (shouldShowToastForKey(toastKey)) {
                new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(getApplicationContext(), toastMsg, Toast.LENGTH_SHORT).show()
                );
            } else {
                Log.d(TAG, "Skipped verifying toast for: " + toastKey);
            }
        }

    }

    // Blend device safety and server score. Both in 0..1 (1 safe). We weight server a bit higher.
    private float blendScores(float deviceSafety, float serverScore) {
        // if serverScore unknown (-1), rely more on deviceSafety
        if (serverScore < 0f) {
            return deviceSafety;
        }
        float finalSafety = 0.45f * deviceSafety + 0.55f * serverScore;
        if (finalSafety < 0f) finalSafety = 0f;
        if (finalSafety > 1f) finalSafety = 1f;
        Log.d(TAG, "blendScores -> device=" + deviceSafety + " server=" + serverScore + " final=" + finalSafety);
        return finalSafety;
    }

    // Act according to finalSafety (0..1). threshold: >=0.8 safe, 0.5-0.8 uncertain, <0.5 unsafe
    private void actOnFinalSafety(float finalSafety, String url, StatusBarNotification sbn, String text, float baseRisk, String foundOtp) {
        if (finalSafety >= 0.8f) {
            // safe -> treat as normal (broadcast if suspicious)
            handleAfterAnalysis("clean", sbn, text, baseRisk, foundOtp, url);
            return;
        } else if (finalSafety >= 0.5f) {
            // uncertain -> show warning notification (non-blocking)
            sendWarningNotification(url, "Possible suspicious link. Open with caution.");
            handleAfterAnalysis("suspicious", sbn, text, baseRisk, foundOtp, url);
            return;
        } else {
            // unsafe -> cancel and alert
            onDeterminedUnsafe(url, sbn, text, Math.max(baseRisk, 0.7f));
            return;
        }
    }

    // Called when URL is determined unsafe
    private void onDeterminedUnsafe(String url, StatusBarNotification sbn, String text, float riskScore) {
        Log.d(TAG, "URL determined unsafe: " + url);

        // cancel original notification (only if not from our own package)
        try {
            if (sbn != null && !getPackageName().equals(sbn.getPackageName())) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    String key = sbn.getKey();
                    if (key != null) cancelNotification(key);
                } else {
                    // older API fallback (rare) - try cancel by package
                    cancelNotification(sbn.getPackageName(), null, sbn.getId());
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to cancel notification: " + e.getMessage());
        }

        // Broadcast analysis
        Intent broadcast = new Intent(ACTION_NOTIFICATION_ANALYZED);
        broadcast.putExtra("text", text);
        broadcast.putExtra("type", "phishing");
        broadcast.putExtra("riskScore", riskScore);
        broadcast.putExtra("url", url);
        sendBroadcast(broadcast);

        // show toast
        String toastMsg = "Suspicious link detected";
// Use URL as key if available, else package
        String toastKey = (url != null && !url.isEmpty()) ? url : ("pkg:" + (sbn != null ? sbn.getPackageName() : "unknown"));
        if (shouldShowToastForKey(toastKey)) {
            new Handler(Looper.getMainLooper()).post(() ->
                    Toast.makeText(getApplicationContext(), toastMsg, Toast.LENGTH_SHORT).show()
            );
        } else {
            Log.d(TAG, "Toast suppressed for unsafe url: " + toastKey);
        }


        // send a user-visible alert notification that opens PhishingAlertActivity
        sendPhishingAlertNotification(text, url, riskScore);
    }

    // Handle default after-analysis behavior (broadcast + toast)
    private void handleAfterAnalysis(String type, StatusBarNotification sbn, String text, float riskScore, String foundOtp, String foundUrl) {
        Intent broadcast = new Intent(ACTION_NOTIFICATION_ANALYZED);
        broadcast.putExtra("text", text);
        broadcast.putExtra("type", type);
        broadcast.putExtra("riskScore", riskScore);
        if (foundOtp != null) broadcast.putExtra("otp", foundOtp);
        if (foundUrl != null) broadcast.putExtra("url", foundUrl);
        sendBroadcast(broadcast);

        String toastMsg = "Detected: " + type + " (score: " + String.format(Locale.ROOT,"%.2f", riskScore) + ")";
// choose a key: prefer URL if present, otherwise package
        String toastKey = (foundUrl != null && !foundUrl.isEmpty()) ? foundUrl : ("pkg:" + (sbn != null ? sbn.getPackageName() : "unknown"));

// Only show toast for real phishing (or you can change condition to "suspicious" if you prefer)
        if ("phishing".equals(type) && shouldShowToastForKey(toastKey)) {
            new Handler(Looper.getMainLooper()).post(() ->
                    Toast.makeText(getApplicationContext(), toastMsg, Toast.LENGTH_SHORT).show()
            );
        } else {
            // for non-phishing events, just log (no toast)
            Log.d(TAG, "Skipped toast: " + toastMsg);
        }


        Log.d(TAG, "Analysis -> type: " + type + ", score: " + riskScore + ", otp: " + foundOtp + ", url: " + foundUrl);
    }

    // compute device-side safety score (0..1). 1 = safe, 0 = unsafe
    private float computeDeviceSafety(String urlStr) {
        try {
            String lower = urlStr.toLowerCase(Locale.ROOT);
            float safety = 1.0f;

            // scheme check
            if (!lower.startsWith("https://")) safety -= 0.25f;

            // shorteners
            String[] shorteners = new String[]{"bit.ly","t.co","tinyurl.com","goo.gl","ow.ly","is.gd","buff.ly","bitly.com"};
            for (String s : shorteners) if (lower.contains(s)) { safety -= 0.20f; break; }

            // punycode / idn
            if (lower.contains("xn--")) safety -= 0.30f;

            // contains IP address
            if (lower.matches(".*https?://\\d+\\.\\d+\\.\\d+\\.\\d+.*")) safety -= 0.20f;

            // many dashes or very long host
            int hostLen = extractHost(lower).length();
            if (hostLen > 30) safety -= 0.10f;
            if (lower.contains("--") || lower.split("\\.").length > 4) safety -= 0.08f;

            // suspicious path keywords
            String[] suspiciousPath = new String[]{"verify","update","login","secure","account","otp","password","confirm","banking","confirm-payment"};
            for (String k : suspiciousPath) if (lower.contains("/" + k) || lower.contains(k + "=")) { safety -= 0.15f; break; }

            // clamp
            if (safety < 0f) safety = 0f;
            if (safety > 1f) safety = 1f;
            return safety;
        } catch (Exception ex) {
            return 0.5f; // unknown => uncertain
        }
    }

    private String extractHost(String url) {
        try {
            String u = url;
            if (!u.startsWith("http")) u = "http://" + u;
            java.net.URI uri = new java.net.URI(u);
            String host = uri.getHost();
            if (host == null) return "";
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (Exception e) {
            return "";
        }
    }

    // Asynchronously call server /url-check. callback receives (safe, serverScore 0..1)
    private interface UrlCheckCallback { void onResult(boolean safe, float serverScore); }

    private void asyncServerCheck(String url, UrlCheckCallback cb) {
        if (TextUtils.isEmpty(URL_CHECK_ENDPOINT)) {
            cb.onResult(true, 1.0f);
            return;
        }

        // build JSON
        JSONObject root = new JSONObject();
        try { root.put("url", url); } catch (Exception ignored) {}

        RequestBody body = RequestBody.create(root.toString(), MediaType.get("application/json; charset=utf-8"));
        Request req = new Request.Builder().url(URL_CHECK_ENDPOINT).post(body).build();

        httpClient.newCall(req).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) {
                Log.w(TAG, "url-check failed: " + e.getMessage());
                // on failure, return unknown (-1) as serverScore so blending ignores it
                cb.onResult(true, -1f);
            }
            @Override public void onResponse(Call call, Response response) throws IOException {
                boolean safe = true;
                float serverScore = -1f;
                try {
                    String s = response.body() != null ? response.body().string() : "";
                    JSONObject r = new JSONObject(s);
                    safe = r.optBoolean("safe", true);
                    serverScore = (float) r.optDouble("score", safe ? 1.0 : 0.0);
                } catch (Exception ex) {
                    Log.w(TAG, "url-check parse error: " + ex.getMessage());
                    cb.onResult(true, -1f);
                    return;
                }
                cb.onResult(safe, serverScore);
            }
        });
    }

    // send a warning notification (uncertain) with option to open
    private void sendWarningNotification(String url, String reason) {
        try {
            Intent i = new Intent(this, PhishingAlertActivity.class);
            i.putExtra("text", "Possible suspicious link: " + url);
            i.putExtra("type", "warning");
            i.putExtra("riskScore", 0.5f);
            i.putExtra("url", url);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 1002, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            NotificationCompat.Builder nb = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle("Possible suspicious link")
                    .setContentText(reason)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(ALERT_NOTIFICATION_ID + 1, nb.build());
        } catch (Exception e) {
            Log.w(TAG, "sendWarningNotification failed: " + e.getMessage());
        }
    }

    // send phishing alert notification that opens PhishingAlertActivity
    private void sendPhishingAlertNotification(String text, String url, float riskScore) {
        try {
            Intent i = new Intent(this, PhishingAlertActivity.class);
            i.putExtra("text", text);
            i.putExtra("type", "phishing");
            i.putExtra("riskScore", riskScore);
            i.putExtra("url", url);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

            PendingIntent pi = PendingIntent.getActivity(this, 1001, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            NotificationCompat.Builder nb = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle("Phishing link blocked")
                    .setContentText("A suspicious link was detected and blocked.")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(ALERT_NOTIFICATION_ID, nb.build());
        } catch (Exception e) {
            Log.w(TAG, "sendPhishingAlertNotification failed: " + e.getMessage());
        }
    }

    // create channel for alerts (Android O+)
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                NotificationChannel channel = new NotificationChannel(ALERT_CHANNEL_ID,
                        "Cyber Suraksha Alerts", NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription("Alerts for suspicious notifications and links");
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                nm.createNotificationChannel(channel);
            } catch (Exception e) {
                Log.w(TAG, "createNotificationChannel failed: " + e.getMessage());
            }
        }
    }
}
