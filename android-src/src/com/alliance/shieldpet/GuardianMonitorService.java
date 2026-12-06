package com.alliance.shieldpet;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class GuardianMonitorService extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int tickCount = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotification();
        startLoop();
    }

    private void startForegroundNotification() {
        try {
            String channelId = "alliance_shield_channel";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                    channelId,
                    "Alliance Shield Active Protection",
                    NotificationManager.IMPORTANCE_LOW);
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.createNotificationChannel(ch);

                Intent intent = new Intent(this, MainActivity.class);
                PendingIntent pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);

                Notification n = new Notification.Builder(this, channelId)
                    .setContentTitle("🛡 Alliance Shield Pet Active (Live Sync)")
                    .setContentText("<2ms Blackout Shield & Remote Laptop Control Ready")
                    .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
                startForeground(7788, n);
            }
        } catch (Exception ignored) {}
    }

    private void startLoop() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                enforceActiveLockOnly();
                tickCount++;
                if (tickCount % 3 == 0) {
                    pollLaptopRemoteControl();
                }
                handler.postDelayed(this, 500);
            }
        }, 500);
    }

    private void pollLaptopRemoteControl() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
                String baseUrl = prefs.getString("laptop_url", MainActivity.laptopBaseUrl);

                // 1. Try Fast Local Wi-Fi Sync first
                boolean wifiOk = fetchAndApplySyncLine(prefs, baseUrl + "/api/phone-sync", 900);

                // 2. Also poll 5G / Global Cloud Relay (every 2nd poll or whenever Wi-Fi isn't connected)
                if (!wifiOk || (tickCount % 6 == 0)) {
                    fetchAndApplySyncLine(prefs, "https://ntfy.sh/alliance_shield_guardian_9c467628/raw?poll=1&since=12h", 2200);
                }
            }
        }).start();
    }

    private boolean fetchAndApplySyncLine(SharedPreferences prefs, String endpointUrl, int timeoutMs) {
        try {
            URL url = new URL(endpointUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            if (conn.getResponseCode() == 200) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                String line;
                String lastSyncLine = null;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.startsWith("SYNC|")) {
                        lastSyncLine = line;
                    }
                }
                reader.close();
                conn.disconnect();

                if (lastSyncLine != null) {
                    applyCompactSyncLine(prefs, lastSyncLine);
                }
                return true;
            }
            conn.disconnect();
        } catch (Exception ignored) {}
        return false;
    }

    private void applyCompactSyncLine(SharedPreferences prefs, String syncLine) {
        try {
            SharedPreferences.Editor editor = prefs.edit();
            boolean changed = false;
            long remoteLockToken = 0;
            int remoteLockMins = 15;

            String[] parts = syncLine.split("\\|");
            for (String part : parts) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String k = part.substring(0, eq).trim();
                String v = part.substring(eq + 1).trim();

                if (k.equals("UNLOCK")) {
                    long token = Long.parseLong(v);
                    long lastSeen = prefs.getLong("last_unlock_token", 0);
                    if (token > 0 && token != lastSeen) {
                        editor.putLong("last_unlock_token", token);
                        editor.putLong("lock_until", 0);
                        editor.putInt("auto_strike_count", 0);
                        editor.putLong("last_unlock_time", System.currentTimeMillis());
                        editor.putString("last_debug_log", "✓ Remotely Unlocked from Laptop (Wi-Fi / 5G Cloud)!");
                        changed = true;
                    }
                } else if (k.equals("PAUSE")) {
                    boolean pause = v.equals("1");
                    if (prefs.getBoolean("pause_protection", false) != pause) {
                        editor.putBoolean("pause_protection", pause);
                        changed = true;
                    }
                } else if (k.equals("BLUR")) {
                    boolean blur = v.equals("1");
                    if (prefs.getBoolean("enable_blur", true) != blur) {
                        editor.putBoolean("enable_blur", blur);
                        changed = true;
                    }
                } else if (k.equals("FIRST")) {
                    int f = Integer.parseInt(v);
                    if (prefs.getInt("first_strike_mins", 15) != f) {
                        editor.putInt("first_strike_mins", f);
                        changed = true;
                    }
                } else if (k.equals("SECOND")) {
                    int s = Integer.parseInt(v);
                    if (prefs.getInt("second_strike_mins", 30) != s) {
                        editor.putInt("second_strike_mins", s);
                        changed = true;
                    }
                } else if (k.equals("KWS")) {
                    String cur = prefs.getString("custom_keywords", "");
                    java.util.LinkedHashSet<String> mergedSet = new java.util.LinkedHashSet<String>();
                    if (cur != null && !cur.isEmpty()) {
                        for (String item : cur.split(",")) {
                            String clean = item.trim().toLowerCase(java.util.Locale.ROOT);
                            if (clean.length() >= 3) mergedSet.add(clean);
                        }
                    }
                    if (v != null && !v.isEmpty()) {
                        for (String item : v.split(",")) {
                            String clean = item.trim().toLowerCase(java.util.Locale.ROOT);
                            if (clean.length() >= 3) mergedSet.add(clean);
                        }
                    }
                    StringBuilder sb = new StringBuilder();
                    for (String item : mergedSet) {
                        if (sb.length() > 0) sb.append(",");
                        sb.append(item);
                    }
                    String merged = sb.toString();
                    if (!merged.equals(cur)) {
                        editor.putString("custom_keywords", merged);
                        changed = true;
                    }
                } else if (k.equals("LOCK_TOK")) {
                    remoteLockToken = Long.parseLong(v);
                } else if (k.equals("LOCK_MINS")) {
                    remoteLockMins = Integer.parseInt(v);
                }
            }

            long lastLockToken = prefs.getLong("last_remote_lock_token", 0);
            if (remoteLockToken > 0 && remoteLockToken != lastLockToken) {
                editor.putLong("last_remote_lock_token", remoteLockToken);
                if (Math.abs(System.currentTimeMillis() - remoteLockToken) < 45000L) {
                    editor.putLong("lock_until", System.currentTimeMillis() + (remoteLockMins * 60L * 1000L));
                    editor.putString("lock_reason", "Remote " + remoteLockMins + "m Lock from Laptop");
                }
                changed = true;
            }

            if (changed) {
                editor.apply();
            }
        } catch (Exception ignored) {}
    }

    private void enforceActiveLockOnly() {
        try {
            SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
            long lockUntil = prefs.getLong("lock_until", 0);
            long now = System.currentTimeMillis();

            // ONLY act when a Panic Lock is currently active (never false-trigger on class names!)
            if (now >= lockUntil) {
                return;
            }

            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;

            UsageEvents events = usm.queryEvents(now - 2500, now);
            UsageEvents.Event event = new UsageEvents.Event();
            String currentPkg = "";

            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    currentPkg = event.getPackageName() != null ? event.getPackageName().toLowerCase() : "";
                }
            }

            if (!currentPkg.isEmpty()
                    && !currentPkg.equals("com.alliance.shieldpet")
                    && !currentPkg.contains("systemui")) {
                bringShieldToFront();
            }
        } catch (Exception ignored) {}
    }

    private void bringShieldToFront() {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
