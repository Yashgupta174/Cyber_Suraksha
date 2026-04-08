package com.example.cyber_suraksha;

public class CallScamClassifier {

    public static class Result {
        public boolean isScam;
        public String matchedReason;
    }

    public static Result classify(String incomingNumber) {
        Result r = new Result();
        if (incomingNumber == null || incomingNumber.isEmpty()) {
            r.isScam = false;
            r.matchedReason = "Hidden Number";
            return r; // Note: You can change this to true if you want to block all Private numbers
        }

        // Clean the number format for easier checking
        String cleanNum = incomingNumber.replaceAll("[^0-9+]", "");

        // Mock Blocklist Rules
        
        // 1. Known high-risk Country Codes / Routing Prefixes (e.g., Wangiri / One-ring scams)
        if (cleanNum.startsWith("+88") || cleanNum.startsWith("+234") || cleanNum.startsWith("+252")) {
            r.isScam = true;
            r.matchedReason = "High-risk international/toll scam prefix";
            return r;
        }

        // 2. India-specific Telemarketing/Spam series (140xxxxxx)
        if (cleanNum.startsWith("+91140") || cleanNum.startsWith("140")) {
            r.isScam = true;
            r.matchedReason = "Registered telemarketing/spam prefix";
            return r;
        }

        // 3. Simulated testing rule: Any number ending in "666" or "0000"
        if (cleanNum.endsWith("666") || cleanNum.endsWith("0000")) {
            r.isScam = true;
            r.matchedReason = "Known scam caller database match (Simulated)";
            return r;
        }

        // 4. Tech Support Fraud toll-free patterns (Mock)
        if (cleanNum.contains("1800") && cleanNum.contains("9999")) {
            r.isScam = true;
            r.matchedReason = "Flagged tech support fraud center";
            return r;
        }

        r.isScam = false;
        r.matchedReason = "Number appears safe";
        return r;
    }
}
