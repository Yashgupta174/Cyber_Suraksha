package com.example.cyber_suraksha;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class NotificationLogAdapter extends RecyclerView.Adapter<NotificationLogAdapter.VH> {

    private final List<NotificationLog> items;
    private OnItemClickListener listener;

    public interface OnItemClickListener {
        void onClick(NotificationLog item);
    }

    public NotificationLogAdapter(List<NotificationLog> items, OnItemClickListener l) {
        this.items    = items;
        this.listener = l;
    }

    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_notification_log, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos) {
        NotificationLog n = items.get(pos);

        // Verdict badge
        int badgeColor;
        switch (n.verdict) {
            case "SCAM":       badgeColor = 0xFFE74C3C; break;
            case "SUSPICIOUS": badgeColor = 0xFFFF6B35; break;
            default:           badgeColor = 0xFF2ECC71; break;
        }
        h.tvVerdictBadge.setText(n.verdict);
        h.tvVerdictBadge.setBackgroundColor(withAlpha(badgeColor, 80));
        h.tvVerdictBadge.setTextColor(badgeColor);

        // App label
        h.tvAppLabel.setText(n.appLabel != null && !n.appLabel.isEmpty() ? n.appLabel : n.packageName);

        // Time
        h.tvTime.setText(formatTime(n.timestamp));

        // Primary reason
        h.tvReason.setText(n.primaryReason != null ? n.primaryReason : "—");
        h.tvReason.setTextColor(badgeColor);

        // Content preview
        h.tvContent.setText(n.content != null ? n.content : "");

        // Score bar
        h.progressScore.setProgress(n.score);
        h.progressScore.setProgressTintList(ColorStateList.valueOf(badgeColor));
        h.tvScore.setText("Risk: " + n.score + "%");

        // Blocked badge
        h.tvBlocked.setVisibility(n.blocked ? View.VISIBLE : View.GONE);

        // Click
        h.itemView.setOnClickListener(v -> { if (listener != null) listener.onClick(n); });
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        TextView tvVerdictBadge, tvAppLabel, tvTime, tvReason, tvContent, tvScore, tvBlocked;
        ProgressBar progressScore;

        VH(View v) {
            super(v);
            tvVerdictBadge = v.findViewById(R.id.tvVerdictBadge);
            tvAppLabel     = v.findViewById(R.id.tvAppLabel);
            tvTime         = v.findViewById(R.id.tvTime);
            tvReason       = v.findViewById(R.id.tvReason);
            tvContent      = v.findViewById(R.id.tvContent);
            tvScore        = v.findViewById(R.id.tvScore);
            tvBlocked      = v.findViewById(R.id.tvBlocked);
            progressScore  = v.findViewById(R.id.progressScore);
        }
    }

    private static String formatTime(long ts) {
        if (ts == 0) return "—";
        return new SimpleDateFormat("HH:mm · dd MMM", Locale.getDefault()).format(new Date(ts));
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
