package com.example.cyber_suraksha;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * NotificationLogStore — persists classified notifications in SharedPreferences (JSON).
 * Keeps the 200 most-recent entries. Thread-safe via synchronized.
 */
public class NotificationLogStore {

    private static final String PREFS_NAME = "cyber_notification_log";
    private static final String KEY_LOG    = "log_entries";
    private static final int    MAX_ENTRIES = 200;

    // Live counters (reset on app kill, re-computed on load)
    public static volatile int totalScanned = 0;
    public static volatile int totalBlocked = 0;

    private static NotificationLogStore instance;
    private final SharedPreferences prefs;

    private NotificationLogStore(Context ctx) {
        prefs = ctx.getApplicationContext()
                   .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        // Recount from stored log on first load
        recount();
    }

    public static synchronized NotificationLogStore get(Context ctx) {
        if (instance == null) instance = new NotificationLogStore(ctx);
        return instance;
    }

    // ─── Write ────────────────────────────────────────────────────────────────

    public synchronized void save(NotificationLog entry) {
        List<NotificationLog> list = loadAll();
        list.add(0, entry); // newest first
        if (list.size() > MAX_ENTRIES) list = list.subList(0, MAX_ENTRIES);

        JSONArray arr = new JSONArray();
        for (NotificationLog n : list) arr.put(n.toJson());
        prefs.edit().putString(KEY_LOG, arr.toString()).apply();

        totalScanned++;
        if (entry.blocked) totalBlocked++;
    }

    // ─── Read ─────────────────────────────────────────────────────────────────

    public synchronized List<NotificationLog> loadAll() {
        List<NotificationLog> list = new ArrayList<>();
        try {
            String json = prefs.getString(KEY_LOG, "[]");
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                NotificationLog n = NotificationLog.fromJson(arr.optJSONObject(i));
                if (n != null) list.add(n);
            }
        } catch (Exception ignored) {}
        return list;
    }

    public synchronized List<NotificationLog> loadByVerdict(String verdict) {
        List<NotificationLog> all = loadAll();
        List<NotificationLog> filtered = new ArrayList<>();
        for (NotificationLog n : all) if (verdict.equals(n.verdict)) filtered.add(n);
        return filtered;
    }

    public synchronized void clearAll() {
        prefs.edit().remove(KEY_LOG).apply();
        totalScanned = 0;
        totalBlocked = 0;
    }

    // ─── Counters ─────────────────────────────────────────────────────────────

    private void recount() {
        List<NotificationLog> all = loadAll();
        totalScanned = all.size();
        totalBlocked = 0;
        for (NotificationLog n : all) if (n.blocked) totalBlocked++;
    }

    public int countByVerdict(String verdict) {
        int c = 0;
        for (NotificationLog n : loadAll()) if (verdict.equals(n.verdict)) c++;
        return c;
    }
}
