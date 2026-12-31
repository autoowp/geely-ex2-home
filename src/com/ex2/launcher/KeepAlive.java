package com.ex2.launcher;

import static com.ex2.launcher.Logic.tr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/**
 * The car's own launcher removes every app 30 s after it left the screen, which kills the process (seen on the car
 * 2026-12-30, after a call opened Android Auto) unless it has a foreground service. Without the process YtmBridge is gone:
 * the wheel keys would stop working under a full-screen player.
 */
public class KeepAlive extends Service {
    private static final String CHANNEL = "keep";

    static void set(Context c, boolean on) {
        try { // plain startService: our uid (system) is never in the background, and stopping early must not crash
            Intent i = new Intent(c, KeepAlive.class);
            if (on) c.startService(i); else c.stopService(i);
        } catch (Throwable t) { Log.w("Ex2Home", "keep alive " + on, t); }
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationChannel ch = new NotificationChannel(CHANNEL, tr("ปุ่มเพลงบนพวงมาลัย", "Wheel music buttons"), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        startForeground(1, new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_music)
                .setContentTitle("EX2 Home").setContentText(tr("ดูแลปุ่มเพลงบนพวงมาลัย", "Keeps the wheel's music buttons working")).build());
        return START_NOT_STICKY; // after a real kill only the home page can bring the link back
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
