package com.example.cyber_suraksha;

import android.os.Parcelable;
import android.service.notification.StatusBarNotification;
import android.os.Bundle;
import android.app.Notification;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ScamClassifier — Multi-signal on-device scam/phishing classifier.
 *
 * Reads ALL notification content fields (title, bigText, messages, subText, infoText)
 * and scores the combined text across 6 signal groups.
 *
 * Score          Verdict
 * >= 65          SCAM → cancel notification + alert user
 * 40–64          SUSPICIOUS → add warning, preserve notification
 * < 40           GENUINE → pass through, log quietly
 */
public class ScamClassifier {

    public enum Verdict { SCAM, SUSPICIOUS, GENUINE }

    public static class Result {
        public Verdict verdict;
        public int score;                // 0–100
        public String fullContent;       // combined notification text
        public String packageName;
        public String appLabel;
        public String primaryReason;     // key factor for the verdict
        public String foundUrl;
        public String foundFile;         // Extracted harmful file like .apk/.exe
        public String foundOtp;
        public long timestamp;

        // Per-signal scores (0–max)
        public int urgencyScore;
        public int financialScore;
        public int threatScore;
        public int phishingScore;
        public int greedScore;
        public int urlScore;
        public int fileScore;
        public int trustBonus;           // negative = suspicious package
    }

    // ─── Signal 1: Urgency / Pressure ────────────────────────────────────────
    private static final String[] URGENCY_WORDS = {
        "urgent", "immediately", "act now", "last chance", "expire",
        "expiring", "expires today", "deadline", "final notice", "time sensitive",
        "limited time", "don't delay", "respond now", "quick action", "asap",
        "24 hours", "48 hours", "within hours", "before it's too late"
    };

    // ─── Signal 2: Financial Fraud / KYC / Account ───────────────────────────
    private static final String[] FINANCIAL_WORDS = {
        "otp", "one time password", "kyc", "pan card", "aadhar", "aadhaar",
        "account blocked", "account suspended", "account on hold",
        "card blocked", "card suspended", "upi blocked",
        "verify your account", "verify now", "re-verify", "re-activate",
        "update your details", "update kyc", "link aadhar",
        "net banking", "internet banking", "mobile banking",
        "credit card", "debit card", "cvv", "pin", "atm pin",
        "bank details", "account number", "ifsc", "financial fraud",
        "emi failed", "loan approved", "loan offer", "pre-approved loan",
        "insurance premium", "policy lapsed"
    };

    // ─── Signal 3: Threats / Fear ─────────────────────────────────────────────
    private static final String[] THREAT_WORDS = {
        "legal action", "legal notice", "court notice", "fir", "arrest",
        "police", "cybercrime", "complaint filed", "warrant", "seized",
        "penalty", "fine", "criminal", "prosecution", "case filed",
        "your account will be closed", "consequences", "government notice",
        "income tax notice", "gst notice", "tds refund blocked"
    };

    // ─── Signal 4: Phishing / Credential harvest ──────────────────────────────
    private static final String[] PHISHING_WORDS = {
        "click here", "click the link", "tap here", "open link",
        "verify via link", "login to verify", "sign in now",
        "update your password", "reset your credentials",
        "confirm your identity", "identity verification failed",
        "enter your details", "share your otp", "provide otp",
        "customer care", "helpline", "toll free",
        "whatsapp us", "call us immediately"
    };

    // ─── Signal 5: Too-Good-To-Be-True / Greed ───────────────────────────────
    private static final String[] GREED_WORDS = {
        "winner", "won", "selected", "lucky draw", "lottery",
        "prize", "reward", "gift card", "cash prize",
        "free money", "cashback", "refund of", "tax refund",
        "government scheme", "pm scheme", "free recharge",
        "free data", "free subscription", "₹", "lakh", "crore",
        "earn from home", "work from home income", "double your money",
        "investment return", "guaranteed return", "10x return"
    };

    // ─── Suspicious URL patterns ──────────────────────────────────────────────
    private static final String[] SUSPICIOUS_TLDS = {
        ".xyz", ".tk", ".ml", ".ga", ".cf", ".gq", ".top", ".click",
        ".download", ".loan", ".win", ".racing", ".icu", ".vip"
    };
    private static final String[] URL_SHORTENERS = {
        "bit.ly", "tinyurl", "goo.gl", "ow.ly", "t.co", "is.gd",
        "buff.ly", "adf.ly", "bc.vc", "rebrand.ly", "cutt.ly"
    };

    // ─── Suspicious File Extensions ───────────────────────────────────────────
    private static final String[] SUSPICIOUS_FILES = {
        ".apk", ".exe", ".bat", ".cmd", ".vbs", ".scr", ".msi",
        ".zip", ".rar", ".7z", ".tar.gz", ".js", ".wsf"
    };

    // ─── Trusted package prefixes (always genuine)───────────────────────────
    private static final String[] TRUSTED_PACKAGES = {
        "com.android.", "com.google.android.gms",
        "com.google.android.dialer", "com.samsung.android",
        "com.oneplus.", "com.miui.", "com.coloros.", "com.oppo.",
        "android", "com.google.android.apps.messaging",
        "com.android.mms", "com.google.android.calendar"
    };

    // ─── Known banking/fintech apps (trust bonus) ────────────────────────────
    private static final String[] TRUSTED_FINANCE_PACKAGES = {
        "com.sbi.", "com.icici.", "com.hdfc.", "com.axis.",
        "net.one97.paytm", "com.phonepe.", "in.amazon.mshop",   // major apps
        "com.google.android.apps.nbu.paisa",                    // GPay
        "com.whatsapp", "com.instagram.android",
        "com.twitter.android", "com.facebook.katana",
        "com.flipkart.", "com.amazon.",
        "com.zomato", "com.swiggy", "com.myntra",
        "com.snapchat.", "com.linkedin.", "com.netflix.",
        "com.spotify.", "com.youtube."
    };

    private static final Pattern URL_PATTERN = Pattern.compile(
            "https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern OTP_PATTERN = Pattern.compile(
            "\\b(\\d{4,8})\\b");

    // ─── Main classify method ─────────────────────────────────────────────────

    public static Result classify(StatusBarNotification sbn) {
        Result r = new Result();
        r.timestamp   = System.currentTimeMillis();
        r.packageName = sbn.getPackageName();

        // ── Extract ALL content from notification ──
        r.fullContent = extractFullContent(sbn);
        if (r.fullContent == null || r.fullContent.trim().isEmpty()) {
            r.verdict      = Verdict.GENUINE;
            r.score        = 0;
            r.primaryReason = "Empty notification — no content to analyze.";
            return r;
        }

        String lower = r.fullContent.toLowerCase(Locale.ROOT);

        // ── Package trust check ──
        r.trustBonus = computeTrustBonus(r.packageName);

        // If it's a core system package, skip analysis → always genuine
        if (isSystemPackage(r.packageName)) {
            r.verdict       = Verdict.GENUINE;
            r.score         = 0;
            r.primaryReason = "System app — trusted.";
            return r;
        }

        // ── Score each signal ──
        r.urgencyScore   = scoreKeywords(lower, URGENCY_WORDS,   30);
        r.financialScore = scoreKeywords(lower, FINANCIAL_WORDS, 35);
        r.threatScore    = scoreKeywords(lower, THREAT_WORDS,    28);
        r.phishingScore  = scoreKeywords(lower, PHISHING_WORDS,  25);
        r.greedScore     = scoreKeywords(lower, GREED_WORDS,     22);
        r.urlScore       = scoreUrl(lower, r);
        r.fileScore      = scoreFile(lower, r);

        // Detect OTP
        Matcher otpM = OTP_PATTERN.matcher(r.fullContent);
        if (otpM.find()) r.foundOtp = otpM.group(1);

        // Raw score = sum of individual signals
        // (Max possible sum is ~180 if all signals hit 100%)
        int raw = r.urgencyScore +
                  r.financialScore +
                  r.threatScore +
                  r.phishingScore +
                  r.greedScore +
                  r.urlScore +
                  r.fileScore;

        // Apply trust bonus (trusted apps get -10 to -20, unknown get +5 to +10)
        r.score = Math.max(0, Math.min(100, raw + r.trustBonus));

        // ── Determine primary reason ──
        r.primaryReason = determinePrimaryReason(r);

        // ── Verdict ──
        if (r.score >= 65) {
            r.verdict = Verdict.SCAM;
        } else if (r.score >= 40) {
            r.verdict = Verdict.SUSPICIOUS;
        } else {
            r.verdict = Verdict.GENUINE;
        }

        return r;
    }

    // ─── Full content extraction ──────────────────────────────────────────────
    // Reads EVERY content field including bigText, messages (WhatsApp/Telegram style), sub-text

    public static String extractFullContent(StatusBarNotification sbn) {
        if (sbn.getNotification() == null || sbn.getNotification().extras == null) return "";
        Bundle extras = sbn.getNotification().extras;
        StringBuilder sb = new StringBuilder();

        appendIfPresent(sb, extras, Notification.EXTRA_TITLE);
        appendIfPresent(sb, extras, Notification.EXTRA_TEXT);
        appendIfPresent(sb, extras, Notification.EXTRA_BIG_TEXT);
        appendIfPresent(sb, extras, Notification.EXTRA_SUB_TEXT);
        appendIfPresent(sb, extras, Notification.EXTRA_INFO_TEXT);
        appendIfPresent(sb, extras, Notification.EXTRA_SUMMARY_TEXT);
        appendIfPresent(sb, extras, "android.title.big");

        // Messaging-style notifications (WhatsApp, Telegram, Gmail preview)
        try {
            Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages != null) {
                for (Parcelable p : messages) {
                    if (p instanceof Bundle) {
                        CharSequence msgText = ((Bundle) p).getCharSequence("text");
                        if (msgText != null) sb.append(" ").append(msgText);
                    }
                }
            }
        } catch (Exception ignored) {}

        // Historic messages (Android 9+)
        try {
            Parcelable[] historic = extras.getParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES);
            if (historic != null) {
                for (Parcelable p : historic) {
                    if (p instanceof Bundle) {
                        CharSequence msgText = ((Bundle) p).getCharSequence("text");
                        if (msgText != null) sb.append(" ").append(msgText);
                    }
                }
            }
        } catch (Exception ignored) {}

        return sb.toString().trim();
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private static void appendIfPresent(StringBuilder sb, Bundle extras, String key) {
        CharSequence cs = extras.getCharSequence(key);
        if (cs != null && cs.length() > 0) sb.append(" ").append(cs);
    }

    private static int scoreKeywords(String lower, String[] keywords, int maxPoints) {
        int hits = 0;
        for (String kw : keywords) {
            if (lower.contains(kw)) hits++;
        }
        if (hits == 0) return 0;
        // Scale: 1 hit = 25% of max, 2 = 55%, 3+ = 100%
        float ratio = Math.min(1.0f, hits / 3.0f) * 0.7f + (hits >= 1 ? 0.3f : 0f);
        return Math.min(maxPoints, (int)(maxPoints * ratio));
    }

    private static int scoreUrl(String lower, Result r) {
        Matcher urlM = URL_PATTERN.matcher(lower);
        if (!urlM.find()) return 0;
        r.foundUrl = urlM.group();

        int score = 0;
        // Suspicious TLD
        for (String tld : SUSPICIOUS_TLDS) if (lower.contains(tld)) { score += 15; break; }
        // URL shortener
        for (String s : URL_SHORTENERS) if (lower.contains(s)) { score += 12; break; }
        // HTTP (not HTTPS)
        if (r.foundUrl.startsWith("http://")) score += 10;
        // IP address URL
        if (r.foundUrl.matches(".*https?://\\d+\\.\\d+\\.\\d+\\.\\d+.*")) score += 18;
        // Suspicious path keywords
        String[] suspPaths = { "verify", "update", "login", "otp", "confirm", "secure", "banking" };
        for (String k : suspPaths) if (lower.contains("/" + k) || lower.contains(k + "=")) { score += 8; break; }

        return Math.min(40, score);
    }

    private static int scoreFile(String lower, Result r) {
        int score = 0;
        for (String ext : SUSPICIOUS_FILES) {
            int idx = lower.indexOf(ext);
            if (idx != -1) {
                // Approximate file name extraction
                int start = lower.lastIndexOf(" ", idx);
                int nl = lower.lastIndexOf("\n", idx);
                start = Math.max(start, nl);
                if (start == -1) start = 0;
                
                String fileStr = lower.substring(start, idx + ext.length()).trim();
                if (fileStr.length() > ext.length()) { // Valid file name length
                    r.foundFile = fileStr;
                    score += 45; // High baseline score for executable/archive attachment notation
                    if (ext.equals(".apk") || ext.equals(".exe")) score += 35; // Direct APK/EXE shared is highly suspicious
                    break;
                }
            }
        }
        return Math.min(80, score); // Max 80 to ensure it gets flagged effectively if paired with other minimal signals
    }

    private static int computeTrustBonus(String pkg) {
        if (pkg == null) return 5;
        // Trusted finance apps
        for (String tp : TRUSTED_FINANCE_PACKAGES) if (pkg.startsWith(tp) || pkg.equals(tp)) return -15;
        // Generic trusted packages
        for (String tp : TRUSTED_PACKAGES) if (pkg.startsWith(tp)) return -20;
        // Unknown third-party
        return 5;
    }

    private static boolean isSystemPackage(String pkg) {
        if (pkg == null) return false;
        return pkg.equals("android") ||
               pkg.equals("com.android.systemui") ||
               pkg.startsWith("com.android.") && (
                   pkg.contains("phone") || pkg.contains("settings") ||
                   pkg.contains("bluetooth") || pkg.contains("wifi") ||
                   pkg.contains("nfc") || pkg.contains("calendar")
               );
    }

    private static String determinePrimaryReason(Result r) {
        if (r.fileScore >= 45)      return "Harmful file attachment/download detected (" + r.foundFile + ")";
        if (r.urlScore >= 20)       return "Suspicious URL detected in notification";
        if (r.financialScore >= 25) return "Financial fraud / KYC manipulation detected";
        if (r.threatScore >= 20)    return "Threatening language detected (legal/police threat)";
        if (r.phishingScore >= 18)  return "Phishing pattern detected (credential harvest)";
        if (r.urgencyScore >= 20)   return "High urgency / pressure tactics detected";
        if (r.greedScore >= 15)     return "Too-good-to-be-true offer detected";
        if (r.score >= 40)          return "Multiple low-level scam signals detected";
        return "No significant scam signals found";
    }
}
