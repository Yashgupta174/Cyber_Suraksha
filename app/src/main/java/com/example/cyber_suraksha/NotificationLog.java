package com.example.cyber_suraksha;

import org.json.JSONObject;

/**
 * Model class representing a single classified notification entry in the log.
 * Serializable to/from JSON for SharedPreferences persistence.
 */
public class NotificationLog {

    public String id;            // unique id = packageName + timestamp
    public String packageName;
    public String appLabel;
    public String content;       // full extracted text
    public String verdict;       // "SCAM" / "SUSPICIOUS" / "GENUINE"
    public int    score;
    public String primaryReason;
    public String foundUrl;
    public String foundFile;
    public String foundOtp;
    public long   timestamp;
    public boolean blocked;      // true if notification was cancelled

    public NotificationLog() {}

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id",            id);
            o.put("packageName",   packageName);
            o.put("appLabel",      appLabel);
            o.put("content",       content);
            o.put("verdict",       verdict);
            o.put("score",         score);
            o.put("primaryReason", primaryReason);
            o.put("foundUrl",      foundUrl);
            o.put("foundFile",     foundFile);
            o.put("foundOtp",      foundOtp);
            o.put("timestamp",     timestamp);
            o.put("blocked",       blocked);
        } catch (Exception ignored) {}
        return o;
    }

    public static NotificationLog fromJson(JSONObject o) {
        if (o == null) return null;
        NotificationLog n = new NotificationLog();
        n.id            = o.optString("id");
        n.packageName   = o.optString("packageName");
        n.appLabel      = o.optString("appLabel");
        n.content       = o.optString("content");
        n.verdict       = o.optString("verdict");
        n.score         = o.optInt("score", 0);
        n.primaryReason = o.optString("primaryReason");
        n.foundUrl      = o.optString("foundUrl", null);
        n.foundFile     = o.optString("foundFile", null);
        n.foundOtp      = o.optString("foundOtp", null);
        n.timestamp     = o.optLong("timestamp", 0);
        n.blocked       = o.optBoolean("blocked", false);
        return n;
    }
}
