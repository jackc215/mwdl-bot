package com.mwdl.bot;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;

public class CropActivity extends Activity {
    private Bitmap bitmap;
    private CropView view;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_crop);
        File cap = new File(getFilesDir(), "cap.png");
        bitmap = BitmapFactory.decodeFile(cap.getAbsolutePath());
        view = (CropView) findViewById(R.id.cropView);
        view.setBitmap(bitmap);
        Button save = (Button) findViewById(R.id.save);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveCrop();
            }
        });
    }

    @Override
    protected void onDestroy() {
        // 框选结束（保存或取消）后，让悬浮抓图按钮重新出现，方便连续抓多个模板
        sendBroadcast(new Intent(CaptureService.ACTION_DONE));
        super.onDestroy();
    }

    /** 采样计算灰度方差，用于判断模板是否含足够图案信息。 */
    private static double grayVariance(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int step = Math.max(1, (int) Math.sqrt((double) (w * h) / 4000));
        long sum = 0, sumSq = 0;
        int cnt = 0;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int c = b.getPixel(x, y);
                int g = (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
                sum += g;
                sumSq += (long) g * g;
                cnt++;
            }
        }
        if (cnt == 0) return 0;
        double mean = sum / (double) cnt;
        return sumSq / (double) cnt - mean * mean;
    }

    private void saveCrop() {
        if (bitmap == null) {
            Toast.makeText(this, "没有截图，请先抓图", Toast.LENGTH_SHORT).show();
            return;
        }
        String name = getIntent().getStringExtra("name");
        if (name == null || name.length() == 0) name = "tpl";
        name = name.replaceAll("[^a-zA-Z0-9_]", "_");
        int[] r = view.cropRect();
        if (r[2] - r[0] < 8 || r[3] - r[1] < 8) {
            Toast.makeText(this, "框太小，请拖选按钮区域", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Bitmap crop = Bitmap.createBitmap(bitmap, r[0], r[1], r[2] - r[0], r[3] - r[1]);
            // 纯色/空白区域没有匹配价值，且会让模板匹配分母趋零而误判，拒绝保存。
            double var = grayVariance(crop);
            if (var < 16) {
                Toast.makeText(this, "框内几乎是纯色，请只框按钮本体（带文字/图案）", Toast.LENGTH_LONG).show();
                return;
            }
            File dir = new File(getFilesDir(), "templates");
            if (!dir.exists()) dir.mkdirs();
            FileOutputStream os = new FileOutputStream(new File(dir, name + ".png"));
            crop.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
            Toast.makeText(this, "已保存 " + name + ".png", Toast.LENGTH_SHORT).show();
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
