package com.mwdl.bot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * 悬浮抓图服务：点「抓模板」后本应用退到后台，用户切到游戏，点悬浮「抓图」按钮
 * 才能截到真正的游戏画面，然后打开框选界面保存模板。
 */
public class CaptureService extends Service {
    public static final String ACTION_DONE = "com.mwdl.bot.CAPTURE_DONE";
    private static final String CHANNEL = "mwdl";

    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private LinearLayout overlay;
    private String templateName = "tpl";
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean capturing = false;

    private final BroadcastReceiver doneReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            showOverlay();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch =
                    new NotificationChannel(CHANNEL, "迷雾挂机", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        registerReceiver(doneReceiver, new IntentFilter(ACTION_DONE));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(2, buildNotification());
        if (intent != null) {
            String n = intent.getStringExtra("name");
            if (n != null && n.length() > 0) templateName = n;
        }
        showOverlay();
        return START_STICKY;
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 1, open, flag);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        return b.setContentTitle("悬浮抓图已就绪")
                .setContentText("切到游戏，点屏幕上的「抓图」按钮")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void showOverlay() {
        if (overlay != null || capturing) return;
        if (!Settings.canDrawOverlays(this)) return;

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.HORIZONTAL);

        TextView grab = makeButton("抓图");
        TextView close = makeButton("×");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        overlay.addView(grab, lp);
        overlay.addView(close, lp);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 30;
        params.y = 320;

        attachDragClick(grab, new Runnable() {
            @Override
            public void run() {
                capture();
            }
        });
        attachDragClick(close, new Runnable() {
            @Override
            public void run() {
                stopSelf();
            }
        });

        try {
            wm.addView(overlay, params);
        } catch (Exception e) {
            overlay = null;
            Toast.makeText(this, "悬浮窗添加失败，请检查权限", Toast.LENGTH_LONG).show();
        }
    }

    private TextView makeButton(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setBackgroundColor(0xDD222222);
        tv.setTextSize(15);
        tv.setPadding(22, 14, 22, 14);
        return tv;
    }

    /** 悬浮按钮：按住拖动，轻点触发动作。 */
    private void attachDragClick(final View v, final Runnable action) {
        v.setOnTouchListener(new View.OnTouchListener() {
            int startX, startY;
            float downX, downY;
            boolean moved;

            @Override
            public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    startX = params.x;
                    startY = params.y;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    moved = false;
                    return true;
                }
                if (a == MotionEvent.ACTION_MOVE) {
                    int dx = (int) (e.getRawX() - downX);
                    int dy = (int) (e.getRawY() - downY);
                    if (Math.abs(dx) + Math.abs(dy) > 10) moved = true;
                    params.x = startX + dx;
                    params.y = startY + dy;
                    try {
                        wm.updateViewLayout(overlay, params);
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                if (a == MotionEvent.ACTION_UP) {
                    if (!moved) action.run();
                    return true;
                }
                if (a == MotionEvent.ACTION_CANCEL) return true;
                return true;
            }
        });
    }

    private void hideOverlay() {
        if (overlay != null) {
            try {
                wm.removeView(overlay);
            } catch (Exception ignored) {
            }
            overlay = null;
        }
    }

    private void capture() {
        capturing = true;
        hideOverlay();
        Toast.makeText(this, "抓图中…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                RootShell sh = new RootShell();
                try {
                    if (sh.init()) {
                        File cap = new File(getFilesDir(), "cap.png");
                        String path = cap.getAbsolutePath();
                        sh.exec("screencap -p " + path + " && chmod 0644 " + path);
                        ok = cap.exists() && cap.length() > 0;
                    }
                } finally {
                    sh.close();
                }
                final boolean result = ok;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!result) {
                            capturing = false;
                            Toast.makeText(CaptureService.this,
                                    "截图失败，请确认已授权 root", Toast.LENGTH_LONG).show();
                            showOverlay();
                            return;
                        }
                        Intent i = new Intent(CaptureService.this, CropActivity.class);
                        i.putExtra("name", templateName);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    }
                });
            }
        }, "mwdl-capture").start();
    }

    @Override
    public void onDestroy() {
        hideOverlay();
        try {
            unregisterReceiver(doneReceiver);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
