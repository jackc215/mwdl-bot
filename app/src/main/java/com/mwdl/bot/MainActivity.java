package com.mwdl.bot;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

public class MainActivity extends Activity {
    private EditText jx, jy, maxRuns, maxMin, tplName;
    private TextView log;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            String s = BotService.logText();
            if (!s.equals(log.getText().toString())) log.setText(s);
            handler.postDelayed(this, 600);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        jx = (EditText) findViewById(R.id.jx);
        jy = (EditText) findViewById(R.id.jy);
        maxRuns = (EditText) findViewById(R.id.maxRuns);
        maxMin = (EditText) findViewById(R.id.maxMin);
        tplName = (EditText) findViewById(R.id.tplName);
        log = (TextView) findViewById(R.id.log);

        SharedPreferences p = getSharedPreferences("cfg", Context.MODE_PRIVATE);
        jx.setText(p.getString("jx", "0.20"));
        jy.setText(p.getString("jy", "0.78"));
        maxRuns.setText(p.getString("maxRuns", "200"));
        maxMin.setText(p.getString("maxMin", "180"));

        Button btnRoot = (Button) findViewById(R.id.btnRoot);
        btnRoot.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(MainActivity.this, "检测中…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        RootShell sh = new RootShell();
                        final boolean ok = sh.init();
                        sh.close();
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                Toast.makeText(MainActivity.this,
                                        ok ? "root 已授权" : "未获取 root：请在 Magisk 里授权本应用",
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }).start();
            }
        });

        Button btnCrop = (Button) findViewById(R.id.btnCrop);
        btnCrop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePrefs();
                final String name = tplName.getText().toString().trim();
                if (name.length() == 0) {
                    Toast.makeText(MainActivity.this, "先输入模板名", Toast.LENGTH_SHORT).show();
                    return;
                }
                Toast.makeText(MainActivity.this, "正在准备悬浮抓图…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        // 有 root 就静默授予悬浮窗权限，省去手动跳设置页
                        if (!Settings.canDrawOverlays(MainActivity.this)) {
                            RootShell sh = new RootShell();
                            if (sh.init()) {
                                sh.exec("pm grant " + getPackageName()
                                        + " android.permission.SYSTEM_ALERT_WINDOW");
                            }
                            sh.close();
                        }
                        final boolean ok = Settings.canDrawOverlays(MainActivity.this);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!ok) {
                                    Toast.makeText(MainActivity.this,
                                            "请允许「显示在其他应用上层」，然后重试",
                                            Toast.LENGTH_LONG).show();
                                    Intent pi = new Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:" + getPackageName()));
                                    startActivity(pi);
                                    return;
                                }
                                getSharedPreferences("cfg", Context.MODE_PRIVATE)
                                        .edit().putString("tplName", name).apply();
                                Intent i = new Intent(MainActivity.this, CaptureService.class);
                                i.putExtra("name", name);
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    startForegroundService(i);
                                } else {
                                    startService(i);
                                }
                                Toast.makeText(MainActivity.this,
                                        "请切到游戏，点悬浮「抓图」按钮", Toast.LENGTH_LONG).show();
                                // 给 Toast 显示时间，再自动退到后台
                                handler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        moveTaskToBack(true);
                                    }
                                }, 900);
                            }
                        });
                    }
                }, "mwdl-prepare-capture").start();
            }
        });

        Button btnStart = (Button) findViewById(R.id.btnStart);
        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePrefs();
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
                }
                BotService.clearLog();
                // 关掉悬浮抓图窗，避免遮挡游戏、也避免两个前台服务互相干扰
                stopService(new Intent(MainActivity.this, CaptureService.class));
                Intent i = new Intent(MainActivity.this, BotService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(i);
                } else {
                    startService(i);
                }
                Toast.makeText(MainActivity.this, "已启动，3 秒后自动切到游戏", Toast.LENGTH_SHORT).show();
                // 脚本有 3 秒启动缓冲，这里也延迟 3 秒退到后台，直接把游戏露出来
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        moveTaskToBack(true);
                    }
                }, 3000);
            }
        });

        Button btnStop = (Button) findViewById(R.id.btnStop);
        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, BotService.class));
                Toast.makeText(MainActivity.this, "已停止", Toast.LENGTH_SHORT).show();
            }
        });

        handler.post(poll);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(poll);
        super.onDestroy();
    }

    private void savePrefs() {
        SharedPreferences p = getSharedPreferences("cfg", Context.MODE_PRIVATE);
        p.edit()
                .putString("jx", jx.getText().toString().trim())
                .putString("jy", jy.getText().toString().trim())
                .putString("maxRuns", maxRuns.getText().toString().trim())
                .putString("maxMin", maxMin.getText().toString().trim())
                .apply();
    }
}
