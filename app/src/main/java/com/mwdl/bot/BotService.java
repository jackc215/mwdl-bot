package com.mwdl.bot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** 前台服务：切到游戏后脚本仍能持续运行。 */
public class BotService extends Service {
    private static final String CHANNEL = "mwdl";
    private static final StringBuilder LOG = new StringBuilder();
    private Thread thread;
    private BotEngine engine;

    public static void log(String s) {
        synchronized (LOG) {
            LOG.append(s).append('\n');
            if (LOG.length() > 20000) LOG.delete(0, LOG.length() - 20000);
        }
    }

    public static String logText() {
        synchronized (LOG) {
            return LOG.toString();
        }
    }

    public static void clearLog() {
        synchronized (LOG) {
            LOG.setLength(0);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch =
                    new NotificationChannel(CHANNEL, "迷雾挂机", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification());
        if (thread == null) {
            engine = new BotEngine(this);
            thread = new Thread(engine, "mwdl-bot");
            thread.setDaemon(true);
            thread.start();
        }
        return START_STICKY;
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flag);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        return b.setContentTitle("迷雾挂机运行中")
                .setContentText("切到游戏即可刷图，回此应用点停止")
                .setSmallIcon(android.R.drawable.ic_menu_play_clip)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        if (engine != null) engine.stop();
        thread = null;
        engine = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
