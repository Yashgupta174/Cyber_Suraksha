package com.example.cyber_suraksha;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.List;

public class NotificationLogActivity extends AppCompatActivity {

    private RecyclerView recycler;
    private NotificationLogAdapter adapter;
    private List<NotificationLog> displayedList = new ArrayList<>();

    private TextView tvEmpty;
    private TextView tvStatScanned, tvStatBlocked, tvStatSuspicious;
    private TabLayout tabLayout;

    private final BroadcastReceiver refreshReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            refreshList(getCurrentTab());
            refreshStats();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_notification_log);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        tvStatScanned   = findViewById(R.id.tvStatScanned);
        tvStatBlocked   = findViewById(R.id.tvStatBlocked);
        tvStatSuspicious= findViewById(R.id.tvStatSuspicious);
        tvEmpty         = findViewById(R.id.tvEmpty);
        recycler        = findViewById(R.id.recyclerLog);
        tabLayout       = findViewById(R.id.tabLayout);

        recycler.setLayoutManager(new LinearLayoutManager(this));
        adapter = new NotificationLogAdapter(displayedList, this::showDetail);
        recycler.setAdapter(adapter);

        // Tabs: ALL / SCAM / SUSPICIOUS / GENUINE
        tabLayout.addTab(tabLayout.newTab().setText("All"));
        tabLayout.addTab(tabLayout.newTab().setText("Scam"));
        tabLayout.addTab(tabLayout.newTab().setText("Suspicious"));
        tabLayout.addTab(tabLayout.newTab().setText("Genuine"));

        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) { refreshList(tab.getPosition()); }
            @Override public void onTabUnselected(TabLayout.Tab tab) {}
            @Override public void onTabReselected(TabLayout.Tab tab) {}
        });

        // Clear button
        MaterialButton btnClear = findViewById(R.id.btnClear);
        if (btnClear != null) {
            btnClear.setOnClickListener(v -> confirmClear());
        }

        refreshList(0);
        refreshStats();

        // Register broadcast to auto-refresh when new notifications come in
        IntentFilter filter = new IntentFilter(MyNotificationListenerService.ACTION_NOTIFICATION_ANALYZED);
        registerReceiver(refreshReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(refreshReceiver); } catch (Exception ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList(getCurrentTab());
        refreshStats();
    }

    private void refreshList(int tab) {
        NotificationLogStore store = NotificationLogStore.get(this);
        List<NotificationLog> data;
        switch (tab) {
            case 1: data = store.loadByVerdict("SCAM");       break;
            case 2: data = store.loadByVerdict("SUSPICIOUS"); break;
            case 3: data = store.loadByVerdict("GENUINE");    break;
            default: data = store.loadAll();
        }
        displayedList.clear();
        displayedList.addAll(data);
        adapter.notifyDataSetChanged();
        tvEmpty.setVisibility(displayedList.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void refreshStats() {
        NotificationLogStore store = NotificationLogStore.get(this);
        List<NotificationLog> all = store.loadAll();
        int scanned    = all.size();
        int blocked    = store.countByVerdict("SCAM");
        int suspicious = store.countByVerdict("SUSPICIOUS");
        tvStatScanned.setText(String.valueOf(scanned));
        tvStatBlocked.setText(String.valueOf(blocked));
        tvStatSuspicious.setText(String.valueOf(suspicious));
    }

    private int getCurrentTab() {
        return tabLayout.getSelectedTabPosition();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
            .setTitle("Clear Log")
            .setMessage("Delete all notification history?")
            .setPositiveButton("Clear", (d, w) -> {
                NotificationLogStore.get(this).clearAll();
                refreshList(0);
                refreshStats();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void showDetail(NotificationLog n) {
        // Show full content in a dialog
        new AlertDialog.Builder(this)
            .setTitle((n.blocked ? "🚨 " : "ℹ ") + (n.appLabel != null ? n.appLabel : n.packageName))
            .setMessage(
                "Verdict: " + n.verdict + " (" + n.score + "% risk)\n\n" +
                "Reason: " + n.primaryReason + "\n\n" +
                "Full content:\n" + n.content +
                (n.foundUrl  != null ? "\n\nURL: "  + n.foundUrl  : "") +
                (n.foundOtp  != null ? "\n\nOTP: "  + n.foundOtp  : "")
            )
            .setPositiveButton("OK", null)
            .show();
    }
}
