package com.example.cyber_suraksha;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.util.Patterns;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * MyNotificationListenerService — Enhanced Scam Notification Guard
 *
 * For every incoming notification from any app:
 *   1. Extracts ALL content (title + body + bigText + messages + subText)
 *   2. Runs ScamClassifier (multi-signal on-device analysis)
 *   3. For URLs: also checks server-side reputation
 *   4. Takes action:
 *       SCAM       → cancel (block) the notification + show phishing alert + log
 *       SUSPICIOUS → show warning notification + log (original preserved)
 *       GENUINE    → pass through + log silently
 */
public class MyNotificationListenerService extends NotificationListenerService {

    private static final String TAG = "CyberSuraksha";

    // Broadcast action so MainActivity can refresh stats
    public static final String ACTION_NOTIFICATION_ANALYZED =
            "com.example.cyber_suraksha.NOTIFICATION_ANALYZED";

    // Server URL-check endpoint (optional — works fully on-device without this)
    private static final String URL_CHECK_ENDPOINT = "https://YOUR_SERVER_URL/url-check";

    private static final String ALERT_CHANNEL_ID = "cyber_suraksha_alerts";
    private static final int    ALERT_NOTIF_ID   = 2345;

    // Most recent notification content (for MainActivity display)
    public static volatile String latestNotificationContent = null;

    // Debounce same-package spamming
    private final Map<String, Long> lastAnalysisTime = new ConcurrentHashMap<>();
    private static final long DEBOUNCE_MS = 3000; // 3 seconds per package

    // HTTP client for URL check
    private static final OkHttpClient httpClient = new OkHttpClient.Builder()
            .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    // URL results cache
    private final Map<String, Boolean> urlSafeCache = new ConcurrentHashMap<>();

    // Background executor for URL checks
    private ExecutorService executor;

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    @Override
    public void onCreate() {
        super.onCreate();
        executor = Executors.newCachedThreadPool();
        createNotificationChannel();
        Log.i(TAG, "Notification listener service started.");
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executor != null) executor.shutdownNow();
    }

    // ─── Core: notification posted ────────────────────────────────────────────

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;

        String pkg = sbn.getPackageName();

        // Skip our own app (prevent infinite loops)
        if (pkg != null && pkg.equals(getPackageName())) return;

        // Debounce: skip if we analyzed this package within 3s (prevents storms)
        long now = System.currentTimeMillis();
        Long last = lastAnalysisTime.get(pkg);
        if (last != null && (now - last) < DEBOUNCE_MS) return;
        lastAnalysisTime.put(pkg, now);

        // Run classification in background (never block the listener thread)
        executor.execute(() -> {
            try {
                analyzeAndAct(sbn);
            } catch (Exception e) {
                Log.e(TAG, "Analysis error: " + e.getMessage());
            }
        });
    }

    // ─── Analysis + Action ────────────────────────────────────────────────────

    private void analyzeAndAct(StatusBarNotification sbn) {
        // Step 1: Classify
        ScamClassifier.Result result = ScamClassifier.classify(sbn);

        if (result.fullContent == null || result.fullContent.isEmpty()) return;

        // Step 2: Resolve app label
        result.appLabel = getAppLabel(sbn.getPackageName());
        latestNotificationContent = result.fullContent;

        // Step 3: If URL found, run additional URL reputation check (async, non-blocking)
        if (result.foundUrl != null && !result.foundUrl.isEmpty()) {
            runUrlCheck(result.foundUrl, sbn, result);
            // Continue with on-device result immediately (don't wait for server)
        }

        // Step 4: Act based on verdict
        actOnVerdict(sbn, result);
    }

    private void actOnVerdict(StatusBarNotification sbn, ScamClassifier.Result result) {
        // Log it
        NotificationLog log = buildLog(result, sbn);
        NotificationLogStore.get(this).save(log);

        // Broadcast for MainActivity stats refresh
        Intent broadcast = new Intent(ACTION_NOTIFICATION_ANALYZED);
        broadcast.putExtra("verdict", result.verdict.name());
        broadcast.putExtra("score",   result.score);
        broadcast.putExtra("pkg",     result.packageName);
        sendBroadcast(broadcast);

        switch (result.verdict) {
            case SCAM:
                // BLOCK: cancel the notification
                cancelScamNotification(sbn);
                // Show our alert notification + optionally open PhishingAlertActivity
                showScamAlertNotification(result, sbn);
                Log.w(TAG, "SCAM BLOCKED from " + result.packageName + " score=" + result.score);
                break;

            case SUSPICIOUS:
                // WARN: leave original, show a subtle warning notification
                showSuspiciousWarningNotification(result, sbn);
                Log.w(TAG, "SUSPICIOUS from " + result.packageName + " score=" + result.score);
                break;

            case GENUINE:
                // PASS: do nothing, already logged
                Log.d(TAG, "GENUINE from " + result.packageName + " score=" + result.score);
                break;
        }
    }

    // ─── Cancel (block) scam notification ────────────────────────────────────

    private void cancelScamNotification(StatusBarNotification sbn) {
        try {
            cancelNotification(sbn.getKey());
        } catch (Exception e) {
            Log.w(TAG, "Failed to cancel notification: " + e.getMessage());
        }
    }

    // ─── Alert notifications ──────────────────────────────────────────────────

    private void showScamAlertNotification(ScamClassifier.Result result, StatusBarNotification sbn) {
        try {
            Intent intent = new Intent(this, PhishingAlertActivity.class);
            intent.putExtra("text",       result.fullContent);
            intent.putExtra("type",       "scam");
            intent.putExtra("riskScore",  result.score / 100f);
            intent.putExtra("url",        result.foundUrl);
            intent.putExtra("from_pkg",   result.packageName);
            intent.putExtra("app_label",  result.appLabel);
            intent.putExtra("reason",     result.primaryReason);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

            PendingIntent pi = PendingIntent.getActivity(this, ALERT_NOTIF_ID,
                    intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            String shortContent = result.fullContent.length() > 80
                    ? result.fullContent.substring(0, 80) + "…"
                    : result.fullContent;

            NotificationCompat.Builder nb = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle("🚨 Scam Notification Blocked")
                    .setContentText("From: " + result.appLabel + " — " + result.primaryReason)
                    .setStyle(new NotificationCompat.BigTextStyle()
                            .setBigContentTitle("🚨 Scam blocked from " + result.appLabel)
                            .bigText(result.primaryReason + "\n\n" + shortContent))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .addAction(android.R.drawable.ic_menu_view, "View Details", pi);

            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(ALERT_NOTIF_ID + (int)(System.currentTimeMillis() % 1000), nb.build());

        } catch (Exception e) {
            Log.w(TAG, "showScamAlertNotification failed: " + e.getMessage());
        }
    }

    private void showSuspiciousWarningNotification(ScamClassifier.Result result, StatusBarNotification sbn) {
        try {
            Intent intent = new Intent(this, PhishingAlertActivity.class);
            intent.putExtra("text",       result.fullContent);
            intent.putExtra("type",       "suspicious");
            intent.putExtra("riskScore",  result.score / 100f);
            intent.putExtra("url",        result.foundUrl);
            intent.putExtra("reason",     result.primaryReason);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

            PendingIntent pi = PendingIntent.getActivity(this, ALERT_NOTIF_ID + 1,
                    intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            NotificationCompat.Builder nb = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle("⚠ Suspicious notification — stay alert")
                    .setContentText("From: " + result.appLabel + " · Risk score: " + result.score + "%")
                    .setStyle(new NotificationCompat.BigTextStyle()
                            .bigText(result.primaryReason))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(ALERT_NOTIF_ID + 2 + (int)(System.currentTimeMillis() % 500), nb.build());

        } catch (Exception e) {
            Log.w(TAG, "showSuspiciousWarningNotification failed: " + e.getMessage());
        }
    }

    // ─── URL server check (async, doesn't block main flow) ───────────────────

    private void runUrlCheck(String url, StatusBarNotification sbn, ScamClassifier.Result result) {
        // Check cache first
        Boolean cached = urlSafeCache.get(url);
        if (cached != null) {
            if (!cached) {
                // Cache says unsafe — upgrade verdict to SCAM if not already
                if (result.verdict == ScamClassifier.Verdict.SUSPICIOUS) {
                    result.verdict = ScamClassifier.Verdict.SCAM;
                    result.primaryReason = "URL blacklisted by server: " + url;
                    actOnVerdict(sbn, result);
                }
            }
            return;
        }

        // Server check
        try {
            JSONObject body = new JSONObject();
            body.put("url", url);
            RequestBody rb = RequestBody.create(body.toString(),
                    MediaType.get("application/json; charset=utf-8"));
            Request req = new Request.Builder().url(URL_CHECK_ENDPOINT).post(rb).build();

            httpClient.newCall(req).enqueue(new Callback() {
                @Override public void onFailure(Call call, IOException e) {
                    // Server unavailable — rely on on-device result only
                    urlSafeCache.put(url, true);
                }
                @Override public void onResponse(Call call, Response resp) throws IOException {
                    try {
                        String s = resp.body() != null ? resp.body().string() : "{}";
                        JSONObject r = new JSONObject(s);
                        boolean safe = r.optBoolean("safe", true);
                        urlSafeCache.put(url, safe);
                        if (!safe && result.verdict != ScamClassifier.Verdict.SCAM) {
                            result.verdict = ScamClassifier.Verdict.SCAM;
                            result.primaryReason = "URL flagged as phishing by server";
                            actOnVerdict(sbn, result);
                        }
                    } catch (Exception ignored) {
                        urlSafeCache.put(url, true);
                    }
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "URL check error: " + e.getMessage());
        }
    }

    // ─── Log builder ─────────────────────────────────────────────────────────

    private NotificationLog buildLog(ScamClassifier.Result result, StatusBarNotification sbn) {
        NotificationLog log = new NotificationLog();
        log.id            = result.packageName + "_" + result.timestamp;
        log.packageName   = result.packageName;
        log.appLabel      = result.appLabel;
        log.content       = result.fullContent;
        log.verdict       = result.verdict.name();
        log.score         = result.score;
        log.primaryReason = result.primaryReason;
        log.foundUrl      = result.foundUrl;
        log.foundFile     = result.foundFile;
        log.foundOtp      = result.foundOtp;
        log.timestamp     = result.timestamp;
        log.blocked       = (result.verdict == ScamClassifier.Verdict.SCAM);
        return log;
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private String getAppLabel(String pkg) {
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            return getPackageManager().getApplicationLabel(ai).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    ALERT_CHANNEL_ID, "Cyber Suraksha Alerts",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Alerts for scam and phishing notifications");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(ch);
        }
    }
}
