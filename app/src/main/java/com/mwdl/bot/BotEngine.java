package com.mwdl.bot;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.util.Locale;

/**
 * 刷图循环：root 截屏 -> 缩小灰度图 -> 归一化互相关匹配模板 -> 点按钮或拖摇杆。
 * 纯 UI 层输入，不读游戏内存、不改包、不拦截网络。
 */
public class BotEngine implements Runnable {
    private static final int SCALE = 5;

    private final Context ctx;
    private final File filesDir;
    private final File tplDir;
    private final RootShell shell = new RootShell();
    private volatile boolean running = true;
    private boolean motionOk = true;

    private static final class Rule {
        final String name;
        final String tpl;
        final double[] roi;
        final double threshold;
        final String action;
        final double[] point;
        final boolean countRun;
        final double cooldown;

        Rule(String name, String tpl, double[] roi, double threshold, String action,
             double[] point, boolean countRun, double cooldown) {
            this.name = name;
            this.tpl = tpl;
            this.roi = roi;
            this.threshold = threshold;
            this.action = action;
            this.point = point;
            this.countRun = countRun;
            this.cooldown = cooldown;
        }
    }

    private final Rule[] rules = {
            new Rule("弹窗确认", "dlg_ok", new double[]{0.10, 0.25, 0.90, 0.85}, 0.72, "tap", null, false, 1.2),
            new Rule("结算-再次挑战", "btn_again", new double[]{0.20, 0.55, 0.90, 0.98}, 0.74, "tap", null, true, 2.0),
            new Rule("结算-领取", "btn_claim", new double[]{0.20, 0.55, 0.90, 0.98}, 0.74, "tap", null, false, 1.5),
            new Rule("通关结算", "win", new double[]{0.10, 0.10, 0.90, 0.60}, 0.74, "point", new double[]{0.50, 0.80}, true, 1.5),
            new Rule("失败结算", "fail", new double[]{0.10, 0.10, 0.90, 0.60}, 0.74, "point", new double[]{0.50, 0.82}, true, 1.5),
            new Rule("主城-进入秘境", "btn_enter", new double[]{0.20, 0.55, 0.90, 0.98}, 0.72, "tap", null, false, 2.5),
            new Rule("选层-确认", "btn_layer", new double[]{0.20, 0.55, 0.90, 0.98}, 0.72, "tap", null, false, 2.5),
            new Rule("BOSS出现", "boss", new double[]{0.00, 0.00, 1.00, 0.35}, 0.76, "mark", null, false, 5.0)
    };

    private static final class Gray {
        final int w, h;
        final int[] p;

        Gray(int w, int h, int[] p) {
            this.w = w;
            this.h = h;
            this.p = p;
        }

        static Gray from(Bitmap b, int scale) {
            int w = Math.max(1, b.getWidth() / scale);
            int h = Math.max(1, b.getHeight() / scale);
            Bitmap s = (w == b.getWidth() && h == b.getHeight())
                    ? b : Bitmap.createScaledBitmap(b, w, h, true);
            int[] a = new int[w * h];
            s.getPixels(a, 0, w, 0, 0, w, h);
            int[] g = new int[w * h];
            for (int i = 0; i < a.length; i++) {
                int c = a[i];
                int r = (c >> 16) & 255;
                int gg = (c >> 8) & 255;
                int bb = c & 255;
                g[i] = (r * 77 + gg * 150 + bb * 29) >> 8;
            }
            if (s != b) s.recycle();
            return new Gray(w, h, g);
        }
    }

    private static final class Hit {
        double score;
        int cx, cy;
    }

    /** 积分图加速的归一化互相关，返回全屏像素坐标。 */
    private static final class Matcher {
        final Gray src;
        final int scale;
        final int W;
        final long[] s1, s2;
        double lastBest = -2; // 最近一次 match 的最高分，用于诊断

        Matcher(Gray src, int scale) {
            this.src = src;
            this.scale = scale;
            W = src.w + 1;
            s1 = new long[W * (src.h + 1)];
            s2 = new long[W * (src.h + 1)];
            for (int y = 0; y < src.h; y++) {
                long rs = 0, rq = 0;
                for (int x = 0; x < src.w; x++) {
                    int v = src.p[y * src.w + x];
                    rs += v;
                    rq += (long) v * v;
                    int k = (y + 1) * W + (x + 1);
                    // 标准积分图：累加“上一行同一列”，不是“同一行前一列”。
                    // 写成 k-1 会把行前缀反复叠加，导致方差/协方差失真、NCC 远超 1。
                    s1[k] = s1[k - W] + rs;
                    s2[k] = s2[k - W] + rq;
                }
            }
        }

        long rect(long[] t, int x, int y, int x2, int y2) {
            return t[y2 * W + x2] - t[y * W + x2] - t[y2 * W + x] + t[y * W + x];
        }

        Hit match(Gray t, double[] roi, double threshold) {
            int tw = t.w, th = t.h;
            int x1 = Math.max(0, (int) (roi[0] * src.w));
            int y1 = Math.max(0, (int) (roi[1] * src.h));
            int x2 = Math.min(src.w, (int) (roi[2] * src.w));
            int y2 = Math.min(src.h, (int) (roi[3] * src.h));
            int maxX = Math.min(src.w - tw, x2 - tw);
            int maxY = Math.min(src.h - th, y2 - th);
            if (maxX < x1 || maxY < y1) return null;

            int n = tw * th;
            long ts = 0, tq = 0;
            for (int v : t.p) {
                ts += v;
                tq += (long) v * v;
            }
            double mt = ts / (double) n;
            double vt = tq / (double) n - mt * mt;
            // 纯色/近纯色模板方差过小会让 NCC 分母趋零、分数虚高，直接拒绝。
            if (vt < 16) return null;

            double best = -2;
            int bx = -1, by = -1;
            for (int y = y1; y <= maxY; y++) {
                int row = y * src.w;
                for (int x = x1; x <= maxX; x++) {
                    long ss = rect(s1, x, y, x + tw, y + th);
                    double ms = ss / (double) n;
                    long sq = rect(s2, x, y, x + tw, y + th);
                    double vs = sq / (double) n - ms * ms;
                    if (vs < 4) continue;
                    long st = 0;
                    for (int ty = 0; ty < th; ty++) {
                        int si = row + ty * src.w + x;
                        int ti = ty * tw;
                        for (int tx = 0; tx < tw; tx++) {
                            st += src.p[si + tx] * t.p[ti + tx];
                        }
                    }
                    double cov = st / (double) n - ms * mt;
                    double ncc = cov / Math.sqrt(vs * vt);
                    // 保险钳制：NCC 理论范围 [-1,1]，越界说明数值异常，不参与比较。
                    if (ncc < -1 || ncc > 1 || Double.isNaN(ncc)) continue;
                    if (ncc > best) {
                        best = ncc;
                        bx = x;
                        by = y;
                    }
                }
            }
            lastBest = best;
            if (best < threshold) return null;
            Hit h = new Hit();
            h.score = best;
            h.cx = (int) ((bx + tw / 2.0) * scale);
            h.cy = (int) ((by + th / 2.0) * scale);
            return h;
        }
    }

    public BotEngine(Context c) {
        ctx = c.getApplicationContext();
        filesDir = ctx.getFilesDir();
        tplDir = new File(filesDir, "templates");
        if (!tplDir.exists()) tplDir.mkdirs();
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        BotService.log("启动中：正在获取 root…");
        if (!shell.init()) {
            BotService.log("获取 root 失败。请在 Magisk 里授权「迷雾挂机」后重新开始。");
            return;
        }
        BotService.log("root 已授权。3 秒后开始，请切到游戏界面。");
        StringBuilder missing = new StringBuilder();
        String[] need = {"btn_enter", "btn_layer", "btn_again"};
        for (String n : need) {
            if (!new File(tplDir, n + ".png").exists()) {
                if (missing.length() > 0) missing.append(' ');
                missing.append(n);
            }
        }
        if (missing.length() > 0) {
            BotService.log("注意：缺少模板 " + missing + "，循环会不完整，请补抓");
        }
        sleep(3000);

        int runs = 0;
        long start = System.currentTimeMillis();
        long nextBeat = start + 30000;
        long lastRule = start;
        int fails = 0;

        while (running) {
            SharedPreferences p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE);
            int maxRuns = parseInt(p.getString("maxRuns", "200"), 200);
            double maxMin = parseDouble(p.getString("maxMin", "180"), 180);
            if (maxRuns > 0 && runs >= maxRuns) {
                BotService.log("达到最大轮数 " + maxRuns + "，停止");
                break;
            }
            if (maxMin > 0 && (System.currentTimeMillis() - start) / 60000.0 >= maxMin) {
                BotService.log("达到最大时长，停止");
                break;
            }
            if (System.currentTimeMillis() - lastRule > 240000) {
                BotService.log("超过 240 秒无界面命中，按返回键恢复");
                shell.exec("input keyevent 4");
                lastRule = System.currentTimeMillis();
            }

            File cap = new File(filesDir, "cap.png");
            String path = cap.getAbsolutePath();
            shell.exec("screencap -p " + path + " && chmod 0644 " + path);
            Bitmap bmp = BitmapFactory.decodeFile(path);
            if (bmp == null) {
                fails++;
                BotService.log("截图失败 " + fails + "/3");
                if (fails >= 3) {
                    BotService.log("连续截图失败，停止");
                    break;
                }
                sleep(2000);
                continue;
            }
            fails = 0;

            Gray src = Gray.from(bmp, SCALE);
            Matcher matcher = new Matcher(src, SCALE);
            boolean fired = false;
            StringBuilder diag = new StringBuilder();
            for (Rule r : rules) {
                File tf = new File(tplDir, r.tpl + ".png");
                if (!tf.exists()) continue;
                Bitmap tb = BitmapFactory.decodeFile(tf.getAbsolutePath());
                if (tb == null) continue;
                Gray t = Gray.from(tb, SCALE);
                Hit hit = matcher.match(t, r.roi, r.threshold);
                if (diag.length() > 0) diag.append(' ');
                diag.append(r.tpl).append('=').append(String.format(Locale.US, "%.2f", matcher.lastBest));
                if (hit == null) continue;
                BotService.log("命中 " + r.name + " score=" + String.format(Locale.US, "%.3f", hit.score));
                if ("tap".equals(r.action)) {
                    shell.exec("input tap " + hit.cx + " " + hit.cy);
                } else if ("point".equals(r.action) && r.point != null) {
                    int x = (int) (r.point[0] * bmp.getWidth());
                    int y = (int) (r.point[1] * bmp.getHeight());
                    shell.exec("input tap " + x + " " + y);
                }
                if (r.countRun) {
                    runs++;
                    BotService.log("=== 已完成第 " + runs + " 轮 ===");
                }
                lastRule = System.currentTimeMillis();
                fired = true;
                sleep((long) (r.cooldown * 1000 * (0.9 + Math.random() * 0.25)));
                break;
            }
            if (!fired) joystick(p, bmp.getWidth(), bmp.getHeight());
            bmp.recycle();

            if (System.currentTimeMillis() > nextBeat) {
                double min = (System.currentTimeMillis() - start) / 60000.0;
                BotService.log("心跳 | " + String.format(Locale.US, "%.1f", min) + " 分钟 | " + runs + " 轮");
                BotService.log("候选分 " + (diag.length() > 0 ? diag.toString() : "无模板"));
                nextBeat = System.currentTimeMillis() + 30000;
            }
        }
        shell.close();
        BotService.log("脚本已停止");
    }

    private void joystick(SharedPreferences p, int w, int h) {
        double jx = parseDouble(p.getString("jx", "0.20"), 0.20);
        double jy = parseDouble(p.getString("jy", "0.78"), 0.78);
        int cx = (int) (jx * w), cy = (int) (jy * h);
        int r = (int) (0.09 * Math.min(w, h) * (0.85 + Math.random() * 0.15));

        double[][] dirs = {{1, 0}, {0.85, -0.45}, {0.85, 0.45}, {0.25, 0.9}, {0.25, -0.9}, {-1, 0}};
        int[] weights = {6, 2, 2, 1, 1, 1};
        int total = 0;
        for (int x : weights) total += x;
        int pick = (int) (Math.random() * total);
        int idx = 0;
        for (int i = 0; i < weights.length; i++) {
            pick -= weights[i];
            if (pick < 0) {
                idx = i;
                break;
            }
        }
        double dx = dirs[idx][0], dy = dirs[idx][1];
        double norm = Math.sqrt(dx * dx + dy * dy);
        int tx = (int) (cx + r * dx / norm + (Math.random() * 8 - 4));
        int ty = (int) (cy + r * dy / norm + (Math.random() * 8 - 4));

        if (motionOk) {
            StringBuilder cmd = new StringBuilder("input motionevent DOWN ").append(cx).append(' ').append(cy);
            for (int i = 1; i <= 4; i++) {
                double f = i / 4.0;
                cmd.append("; sleep 0.2; input motionevent MOVE ")
                        .append((int) (cx + (tx - cx) * f)).append(' ')
                        .append((int) (cy + (ty - cy) * f));
            }
            cmd.append("; input motionevent UP ").append(tx).append(' ').append(ty);
            String out = shell.exec(cmd.toString()).toLowerCase(Locale.US);
            if (out.contains("usage") || out.contains("unknown")) {
                motionOk = false;
                BotService.log("motionevent 不可用，改用 swipe");
            }
        } else {
            int hold = 900 + (int) (Math.random() * 900);
            shell.exec("input swipe " + cx + " " + cy + " " + tx + " " + ty + " " + hold);
        }
        sleep(80 + (int) (Math.random() * 180));
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static double parseDouble(String s, double def) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
