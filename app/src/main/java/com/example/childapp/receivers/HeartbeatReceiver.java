package com.example.childapp.receivers;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;

import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.LocationTelemetryHelper;
import com.example.childapp.utils.PrefsHelper;
import com.google.firebase.database.FirebaseDatabase;

import java.util.concurrent.atomic.AtomicBoolean;

public class HeartbeatReceiver extends BroadcastReceiver {

    public static final String ACTION_HEARTBEAT = "com.example.childapp.ACTION_DOZE_HEARTBEAT";
    private static final long INTERVAL_MS = 3 * 60 * 1000L;

    public static void scheduleNext(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(context.getApplicationContext(), HeartbeatReceiver.class);
            intent.setAction(ACTION_HEARTBEAT);
            PendingIntent pi = PendingIntent.getBroadcast(
                    context.getApplicationContext(), 2026, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            long triggerAt = SystemClock.elapsedRealtime() + INTERVAL_MS;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
                }
            } else {
                am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        scheduleNext(context);

        PrefsHelper prefs = new PrefsHelper(context);
        if (!prefs.isDeviceLinked()) return;
        String deviceId = prefs.getDeviceId();
        if (TextUtils.isEmpty(deviceId)) return;

        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = null;
        try {
            if (pm != null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YouTubeSync:HeartbeatWL");
                wl.acquire(15_000L);
            }
        } catch (Exception ignored) {}

        try { FirebaseDatabase.getInstance().goOnline(); } catch (Throwable ignored) {}
        FirebaseCommandService.startService(context);

        final PendingResult pendingResult = goAsync();
        final PowerManager.WakeLock finalWl = wl;
        final AtomicBoolean done = new AtomicBoolean(false);

        Runnable finishWork = () -> {
            if (done.compareAndSet(false, true)) {
                try { if (finalWl != null && finalWl.isHeld()) finalWl.release(); } catch (Exception ignored) {}
                try { pendingResult.finish(); } catch (Exception ignored) {}
            }
        };

        new Handler(Looper.getMainLooper()).postDelayed(finishWork, 10_000L);

        FirebaseHelper fh = new FirebaseHelper(context);
        fh.ensureSignedIn(ok -> {
            if (ok) {
                fh.updateLastSeen(deviceId);
                fh.setupRealtimePresence(deviceId);
                prefs.setLastSyncTime(System.currentTimeMillis());
                int bat = LocationTelemetryHelper.getBatteryPercent(context);
                boolean chg = LocationTelemetryHelper.isCharging(context);
                String net = LocationTelemetryHelper.getNetworkType(context);
                fh.uploadTelemetry(deviceId, bat, chg, net);
            }
            new Handler(Looper.getMainLooper()).postDelayed(finishWork, 2500L);
        });
    }
}
