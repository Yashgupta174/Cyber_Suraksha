package com.example.cyber_suraksha;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.telecom.Call;
import android.telecom.CallScreeningService;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

public class IncomingCallScannerService extends CallScreeningService {

    private static final String TAG = "CallScanner";
    private static final String CALL_ALERT_CHANNEL_ID = "cyber_call_alerts";
    private static final int CALL_ALERT_ID = 8472;

    @Override
    public void onScreenCall(@NonNull Call.Details callDetails) {
        if (callDetails.getCallDirection() != Call.Details.DIRECTION_INCOMING) {
            return;
        }

        Uri handle = callDetails.getHandle();
        String incomingNumber = (handle != null) ? handle.getSchemeSpecificPart() : "Unknown";

        Log.i(TAG, "Incoming call from: " + incomingNumber);

        // Classify the incoming number
        CallScamClassifier.Result result = CallScamClassifier.classify(incomingNumber);

        CallResponse.Builder response = new CallResponse.Builder();

        if (result.isScam) {
            Log.w(TAG, "Scam Call BLOCKED! Reason: " + result.matchedReason);

            // Block the call
            response.setDisallowCall(true);
            response.setRejectCall(true);      // Automatically terminate it
            response.setSkipCallLog(false);    // Keep in dialer history so user sees it was blocked
            response.setSkipNotification(true); // Don't show system missed call notification

            // Show our custom Cyber Suraksha alert notification
            showBlockedCallNotification(incomingNumber, result.matchedReason);

            // Log it in the Dashboard so user can review it
            NotificationLog logEntry = new NotificationLog();
            logEntry.id = "call_" + System.currentTimeMillis();
            logEntry.packageName = "com.android.server.telecom";
            logEntry.appLabel = "Call Guard";
            logEntry.content = "Incoming call from " + incomingNumber;
            logEntry.verdict = "SCAM";
            logEntry.score = 100;
            logEntry.primaryReason = result.matchedReason;
            logEntry.timestamp = System.currentTimeMillis();
            logEntry.blocked = true;

            NotificationLogStore.get(this).save(logEntry);

            // Notify UI to refresh the log list
            Intent broadcast = new Intent(MyNotificationListenerService.ACTION_NOTIFICATION_ANALYZED);
            sendBroadcast(broadcast);
        } else {
            Log.i(TAG, "Call is genuine, allowing it to ring.");
            response.setDisallowCall(false); // Let it ring normally
        }

        respondToCall(callDetails, response.build());
    }

    private void showBlockedCallNotification(String number, String reason) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CALL_ALERT_CHANNEL_ID, "Blocked Calls Alerts",
                    NotificationManager.IMPORTANCE_HIGH);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }

        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder nb = new NotificationCompat.Builder(this, CALL_ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_warning) // standard warning icon
                .setContentTitle("🚨 Scam Call Blocked")
                .setContentText(number + " was blocked.")
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText("Incoming call from " + number + " was automatically blocked by CyberShield Pro.\nReason: " + reason))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi);

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(CALL_ALERT_ID + (int)(System.currentTimeMillis() % 1000), nb.build());
        }
    }
}
