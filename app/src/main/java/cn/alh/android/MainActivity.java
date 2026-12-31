package cn.alh.android;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class MainActivity extends Activity {
    static final int PICK_IMAGE = 1, PICK_VIDEO = 2;
    static final int PURPLE = 0xFF6750A4, LIGHT = 0xFFEADDFF, BG = 0xFFF6F2FA, CARD = 0xFFFFFFFF, INK = 0xFF1D1B20, SUB = 0xFF625B71;
    ExecutorService exec = Executors.newSingleThreadExecutor();
    TextView status, info;
    ProgressBar progress;
    ImageView preview;
    Button tabImg, tabVid, pickBtn, goBtn, selfBtn, copyBtn, shareBtn;
    TextView reportView;
    volatile String lastReport = "";
    LinearLayout modelRow;
    Button[] modelBtns = new Button[3];
    int mode = 0; // 0 image 1 video
    int model = 1;
    Uri picked;
    Bitmap pickedBmp;
    volatile boolean busy = false;
    String modelDir;

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    GradientDrawable round(int color, int r) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(r)); return d; }
    TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    Button pill(String s) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(15);
        b.setPadding(dp(16), dp(10), dp(16), dp(10)); return b;
    }
    void styleTab() {
        tabImg.setBackground(round(mode == 0 ? PURPLE : LIGHT, 24)); tabImg.setTextColor(mode == 0 ? Color.WHITE : INK);
        tabVid.setBackground(round(mode == 1 ? PURPLE : LIGHT, 24)); tabVid.setTextColor(mode == 1 ? Color.WHITE : INK);
        modelRow.setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
        pickBtn.setText(mode == 0 ? "选择图片" : "选择视频");
        goBtn.setText(mode == 0 ? "开始超分" : "开始补帧（帧率翻倍）");
        info.setText(mode == 0 ? "Real-ESRGAN 本地超分，处理不上传。原图很大时输出会非常大，建议先裁剪。"
                : "RIFE v4.6 本地补帧，帧率翻倍。分辨率自动压到 854 宽以内，手机上比较慢，短视频先试。音频会保留。");
        for (int i = 0; i < 3; i++) {
            modelBtns[i].setBackground(round(model == i ? PURPLE : LIGHT, 20));
            modelBtns[i].setTextColor(model == i ? Color.WHITE : INK);
        }
    }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        ScrollView scroll = new ScrollView(this); scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        scroll.addView(root);

        root.addView(text("ALH 安卓版", 28, INK, true));
        TextView sub = text("图片超分 · 视频补帧 · 全本地处理", 14, SUB, false);
        sub.setPadding(0, dp(4), 0, dp(18)); root.addView(sub);

        LinearLayout tabs = new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(round(LIGHT, 28)); tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabImg = pill("图片超分"); tabVid = pill("视频补帧");
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        tabs.addView(tabImg, half); tabs.addView(tabVid, half);
        root.addView(tabs);
        tabImg.setOnClickListener(v -> { mode = 0; picked = null; preview.setImageBitmap(null); styleTab(); });
        tabVid.setOnClickListener(v -> { mode = 1; picked = null; preview.setImageBitmap(null); styleTab(); });

        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD, 24)); card.setPadding(dp(18), dp(18), dp(18), dp(18));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2); cp.topMargin = dp(18);
        root.addView(card, cp);

        info = text("", 14, SUB, false); card.addView(info);
        preview = new ImageView(this); preview.setAdjustViewBounds(true); preview.setMaxHeight(dp(320));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2); pp.topMargin = dp(14);
        card.addView(preview, pp);

        modelRow = new LinearLayout(this); modelRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"快速 2x", "快速 4x", "动漫 4x"};
        for (int i = 0; i < 3; i++) {
            modelBtns[i] = pill(names[i]); final int idx = i;
            modelBtns[i].setOnClickListener(v -> { model = idx; styleTab(); });
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1);
            mp.leftMargin = i == 0 ? 0 : dp(8); modelRow.addView(modelBtns[i], mp);
        }
        LinearLayout.LayoutParams mrp = new LinearLayout.LayoutParams(-1, -2); mrp.topMargin = dp(14);
        card.addView(modelRow, mrp);

        pickBtn = pill("选择图片");
        pickBtn.setBackground(round(LIGHT, 24)); pickBtn.setTextColor(INK);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2); bp.topMargin = dp(14);
        card.addView(pickBtn, bp);
        pickBtn.setOnClickListener(v -> {
            Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            it.addCategory(Intent.CATEGORY_OPENABLE);
            it.setType(mode == 0 ? "image/*" : "video/*");
            startActivityForResult(it, mode == 0 ? PICK_IMAGE : PICK_VIDEO);
        });

        goBtn = pill("开始超分");
        goBtn.setBackground(round(PURPLE, 24)); goBtn.setTextColor(Color.WHITE); goBtn.setTextSize(16);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, -2); gp.topMargin = dp(10);
        card.addView(goBtn, gp);
        goBtn.setOnClickListener(v -> { if (!busy) start(); });
        selfBtn = pill("一键自检（内置小图+短片）");
        selfBtn.setBackground(round(LIGHT, 24)); selfBtn.setTextColor(INK);
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(-1, -2); sbp.topMargin = dp(10);
        card.addView(selfBtn, sbp);
        selfBtn.setOnClickListener(v -> { if (!busy) exec.execute(this::doSelfTest); });
        LinearLayout reportRow = new LinearLayout(this); reportRow.setOrientation(LinearLayout.HORIZONTAL);
        copyBtn = pill("复制报告"); shareBtn = pill("分享报告");
        copyBtn.setBackground(round(LIGHT, 24)); copyBtn.setTextColor(INK);
        shareBtn.setBackground(round(LIGHT, 24)); shareBtn.setTextColor(INK);
        LinearLayout.LayoutParams rp1 = new LinearLayout.LayoutParams(0, -2, 1); rp1.topMargin = dp(10);
        LinearLayout.LayoutParams rp2 = new LinearLayout.LayoutParams(0, -2, 1); rp2.topMargin = dp(10); rp2.leftMargin = dp(8);
        reportRow.addView(copyBtn, rp1); reportRow.addView(shareBtn, rp2);
        card.addView(reportRow);
        copyBtn.setVisibility(View.GONE); shareBtn.setVisibility(View.GONE);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("ALH自检报告", lastReport));
            Toast.makeText(this, "报告已复制", Toast.LENGTH_SHORT).show();
        });
        shareBtn.setOnClickListener(v -> {
            Intent it = new Intent(Intent.ACTION_SEND); it.setType("text/plain");
            it.putExtra(Intent.EXTRA_SUBJECT, "ALH 自检报告"); it.putExtra(Intent.EXTRA_TEXT, lastReport);
            startActivity(Intent.createChooser(it, "分享自检报告"));
        });
        reportView = text("", 13, INK, false); reportView.setTextIsSelectable(true);
        reportView.setPadding(0, dp(10), 0, 0); reportView.setVisibility(View.GONE);
        card.addView(reportView);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams prp = new LinearLayout.LayoutParams(-1, -2); prp.topMargin = dp(16);
        card.addView(progress, prp);
        status = text("正在准备模型…", 14, SUB, false);
        status.setPadding(0, dp(10), 0, 0); card.addView(status);

        setContentView(scroll);
        styleTab();
        exec.execute(() -> {
            try {
                modelDir = extractModels();
                String msg = Native.init(modelDir);
                runOnUiThread(() -> status.setText("就绪 · " + msg));
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("初始化失败：" + e.getMessage()));
            }
        });
    }

    String extractModels() throws Exception {
        File dir = new File(getFilesDir(), "models");
        String[] files = {"realesr-animevideov3-x2.param", "realesr-animevideov3-x2.bin",
                "realesr-animevideov3-x4.param", "realesr-animevideov3-x4.bin",
                "realesrgan-x4plus-anime.param", "realesrgan-x4plus-anime.bin",
                "rife-v4.6/flownet.param", "rife-v4.6/flownet.bin"};
        for (String f : files) {
            File out = new File(dir, f);
            if (out.exists() && out.length() > 0) continue;
            out.getParentFile().mkdirs();
            try (InputStream in = getAssets().open("models/" + f); OutputStream o = new FileOutputStream(out)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
        }
        return dir.getAbsolutePath();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        picked = data.getData();
        if (req == PICK_IMAGE) {
            exec.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(picked)) {
                    pickedBmp = BitmapFactory.decodeStream(in);
                    runOnUiThread(() -> {
                        preview.setImageBitmap(pickedBmp);
                        status.setText("已选图片 " + pickedBmp.getWidth() + "×" + pickedBmp.getHeight());
                    });
                } catch (Exception e) { runOnUiThread(() -> status.setText("读图失败：" + e.getMessage())); }
            });
        } else {
            exec.execute(() -> {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(this, picked);
                    String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                    String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                    String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    Bitmap thumb = r.getFrameAtTime(0);
                    runOnUiThread(() -> {
                        preview.setImageBitmap(thumb);
                        status.setText("已选视频 " + w + "×" + h + " · " + (Long.parseLong(d) / 1000) + " 秒");
                    });
                } catch (Exception e) { runOnUiThread(() -> status.setText("读视频失败：" + e.getMessage())); }
                finally { try { r.release(); } catch (Exception ignored) {} }
            });
        }
    }

    void setBusy(boolean b, String msg) {
        busy = b;
        runOnUiThread(() -> {
            goBtn.setEnabled(!b); pickBtn.setEnabled(!b); if (selfBtn != null) selfBtn.setEnabled(!b);
            progress.setVisibility(b ? View.VISIBLE : View.GONE);
            if (msg != null) status.setText(msg);
        });
    }
    void setProgress(int pct, String msg) {
        runOnUiThread(() -> { progress.setProgress(pct); status.setText(msg); });
    }

    void start() {
        if (picked == null) { Toast.makeText(this, mode == 0 ? "先选一张图片" : "先选一个视频", Toast.LENGTH_SHORT).show(); return; }
        if (modelDir == null) { Toast.makeText(this, "模型还没准备好，稍等", Toast.LENGTH_SHORT).show(); return; }
        if (mode == 0) exec.execute(this::doUpscale); else exec.execute(this::doInterpolate);
    }

    static byte[] bmpToRgb(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        byte[] rgb = new byte[w * h * 3];
        for (int i = 0; i < px.length; i++) {
            rgb[i * 3] = (byte) ((px[i] >> 16) & 0xff);
            rgb[i * 3 + 1] = (byte) ((px[i] >> 8) & 0xff);
            rgb[i * 3 + 2] = (byte) (px[i] & 0xff);
        }
        return rgb;
    }
    static Bitmap rgbToBmp(byte[] rgb, int w, int h) {
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++)
            px[i] = 0xff000000 | ((rgb[i * 3] & 0xff) << 16) | ((rgb[i * 3 + 1] & 0xff) << 8) | (rgb[i * 3 + 2] & 0xff);
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }


    static boolean allBlack(byte[] rgb) {
        if (rgb == null || rgb.length == 0) return true;
        for (int i = 0; i < rgb.length; i += 997) if ((rgb[i] & 0xff) > 4) return false;
        return true;
    }
    static byte[] testRgb(int w, int h, int shift) {
        byte[] rgb = new byte[w * h * 3];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = (y * w + x) * 3;
            rgb[i] = (byte) ((x * 4 + shift) & 0xff);
            rgb[i + 1] = (byte) ((y * 4) & 0xff);
            rgb[i + 2] = (byte) (((x + y) * 2) & 0xff);
        }
        return rgb;
    }
    void doSelfTest() {
        setBusy(true, "自检中：探设备…");
        StringBuilder r = new StringBuilder();
        r.append("ALH 自检报告 v1.0.4\n");
        long tAll = System.currentTimeMillis();
        try {
            if (modelDir == null) modelDir = extractModels();
            PackageManager pm = getPackageManager();
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo(); am.getMemoryInfo(mi);
            r.append("[1/3 设备与 Vulkan]\n");
            r.append("设备: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
             .append(" (").append(Build.DEVICE).append(")\n");
            r.append("Android: ").append(Build.VERSION.RELEASE).append(" API ").append(Build.VERSION.SDK_INT).append("\n");
            r.append("ABI: ").append(String.join(",", Build.SUPPORTED_ABIS)).append("\n");
            r.append("内存: ").append(mi.totalMem / 1048576).append("MB 可用 ").append(mi.availMem / 1048576).append("MB\n");
            boolean vk = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL);
            boolean vkVer = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION);
            r.append("Vulkan 硬件等级特性: ").append(vk ? "有" : "无").append(" / 版本特性: ").append(vkVer ? "有" : "无").append("\n");
            String[] mf = {"realesr-animevideov3-x2.bin","realesr-animevideov3-x4.bin","realesrgan-x4plus-anime.bin","rife-v4.6/flownet.bin"};
            boolean modelsOk = true;
            for (String f : mf) { File mf2 = new File(modelDir, f); long len = mf2.exists() ? mf2.length() : 0; if (len == 0) modelsOk = false;
                r.append("模型 ").append(f).append(": ").append(len).append(" 字节\n"); }
            r.append("分类: ").append(!modelsOk ? "模型加载失败（模型文件缺失）" : (!vk && !vkVer ? "GPU 不兼容（无 Vulkan 特性）" : "通过")).append("\n\n");

            // step2 upscale 64x64 fast2x timeout 90s
            setProgress(33, "自检中：内置小图超分（最长90秒）…");
            r.append("[2/3 内置小图超分 64x64 快速2x]\n");
            long t0 = System.currentTimeMillis();
            try {
                Future<byte[]> fut = Executors.newSingleThreadExecutor().submit(() -> Native.upscale(testRgb(64,64,0), 64, 64, 0));
                byte[] out = fut.get(90, TimeUnit.SECONDS);
                long ms = System.currentTimeMillis() - t0;
                if (out == null) r.append("结果: 失败 耗时 ").append(ms).append("ms\n分类: ").append(modelsOk ? "GPU 不兼容或引擎失败（返回空）" : "模型加载失败").append("\n");
                else if (allBlack(out)) r.append("结果: 输出全黑 ").append(out.length).append(" 字节 耗时 ").append(ms).append("ms\n分类: GPU 不兼容（GPU 路径出黑图，CPU 兜底未生效或同样失败）\n");
                else r.append("结果: 成功 输出 ").append(out.length).append(" 字节 耗时 ").append(ms).append("ms\n分类: ").append(ms > 30000 ? "单纯慢" : "通过").append("\n");
            } catch (TimeoutException e) {
                r.append("结果: 超时90秒\n分类: 单纯慢或卡死（超时，未能区分）\n");
            } catch (Exception e) {
                r.append("结果: 异常 耗时 ").append(System.currentTimeMillis()-t0).append("ms 错误: ").append(e).append("\n分类: 未知（见错误）\n");
            }
            r.append("\n[3/3 几秒短片补帧模拟 64x64 两帧]\n");
            setProgress(66, "自检中：补帧一帧（最长90秒）…");
            t0 = System.currentTimeMillis();
            try {
                Future<byte[]> fut = Executors.newSingleThreadExecutor().submit(() -> Native.interpolate(testRgb(64,64,0), testRgb(64,64,16), 64, 64));
                byte[] out = fut.get(90, TimeUnit.SECONDS);
                long ms = System.currentTimeMillis() - t0;
                if (out == null) r.append("结果: 失败 耗时 ").append(ms).append("ms\n分类: ").append(modelsOk ? "GPU 不兼容或引擎失败（返回空）" : "模型加载失败").append("\n");
                else if (allBlack(out)) r.append("结果: 输出全黑 ").append(out.length).append(" 字节 耗时 ").append(ms).append("ms\n分类: GPU 不兼容（补帧出黑图）\n");
                else r.append("结果: 成功 输出 ").append(out.length).append(" 字节 耗时 ").append(ms).append("ms\n分类: ").append(ms > 30000 ? "单纯慢" : "通过").append("\n");
            } catch (TimeoutException e) {
                r.append("结果: 超时90秒\n分类: 单纯慢或卡死（超时，未能区分）\n");
            } catch (Exception e) {
                r.append("结果: 异常 耗时 ").append(System.currentTimeMillis()-t0).append("ms 错误: ").append(e).append("\n分类: 未知（见错误）\n");
            }
        } catch (Exception e) {
            r.append("自检异常: ").append(e).append("\n分类: 未知（见错误）\n");
        }
        r.append("\n总耗时: ").append(System.currentTimeMillis() - tAll).append("ms\n");
        r.append("说明: 只用内置测试图，不读私人媒体，不自动上传。");
        lastReport = r.toString();
        runOnUiThread(() -> { reportView.setText(lastReport); reportView.setVisibility(View.VISIBLE);
            copyBtn.setVisibility(View.VISIBLE); shareBtn.setVisibility(View.VISIBLE); });
        setBusy(false, "自检完成 ✓ 报告在下方，可复制或分享发回");
    }

    void doUpscale() {
        setBusy(true, "超分中，手机 GPU 在跑…");
        long t0 = System.currentTimeMillis();
        try {
            Bitmap src = pickedBmp;
            if (src == null) throw new Exception("图片还没读好");
            int scale = model == 0 ? 2 : 4;
            if ((long) src.getWidth() * scale * src.getHeight() * scale > 64_000_000L)
                throw new Exception("输出超过 6400 万像素，太大了，先裁剪或换 2x");
            setProgress(10, "超分中 " + src.getWidth() + "×" + src.getHeight() + " → "
                    + src.getWidth() * scale + "×" + src.getHeight() * scale + " …");
            byte[] out = Native.upscale(bmpToRgb(src), src.getWidth(), src.getHeight(), model);
            if (out == null) throw new Exception("原生引擎返回失败（模型或 GPU 问题）");
            Bitmap result = rgbToBmp(out, src.getWidth() * scale, src.getHeight() * scale);
            setProgress(90, "保存到相册…");
            String name = "ALH_" + System.currentTimeMillis() + ".png";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ALH");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            try (OutputStream o = getContentResolver().openOutputStream(uri)) {
                result.compress(Bitmap.CompressFormat.PNG, 100, o);
            }
            long sec = (System.currentTimeMillis() - t0) / 1000;
            runOnUiThread(() -> preview.setImageBitmap(result));
            setBusy(false, "完成 ✓ " + result.getWidth() + "×" + result.getHeight() + "，用时 " + sec + " 秒，已存相册 Pictures/ALH/" + name);
        } catch (Exception e) {
            setBusy(false, "失败：" + e.getMessage());
        }
    }

    void doInterpolate() {
        setBusy(true, "补帧准备中…");
        long t0 = System.currentTimeMillis();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        MediaCodec enc = null; MediaMuxer mux = null; MediaExtractor audioEx = null;
        File tmp = new File(getCacheDir(), "alh_out.mp4");
        try {
            r.setDataSource(this, picked);
            int vw = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int vh = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rot = 0;
            try { rot = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)); } catch (Exception ignored) {}
            if (rot == 90 || rot == 270) { int t = vw; vw = vh; vh = t; }
            long durMs = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            double fps = 30;
            String cap = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
            if (cap != null) fps = Double.parseDouble(cap);
            if (fps < 5 || fps > 60) fps = 30;
            int frames = (int) Math.max(2, Math.round(durMs / 1000.0 * fps));
            double scaleF = Math.min(1.0, 854.0 / vw);
            int w = Math.max(64, (int) (vw * scaleF) & ~1);
            int h = Math.max(64, (int) (vh * scaleF) & ~1);
            int outFps = (int) Math.round(fps * 2);

            MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", w, h);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(2_000_000, w * h * outFps / 4));
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, outFps);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            enc = MediaCodec.createEncoderByType("video/avc");
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            mux = new MediaMuxer(tmp.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            // audio track setup
            audioEx = new MediaExtractor();
            audioEx.setDataSource(this, picked, null);
            int audioSrc = -1; MediaFormat audioFmt = null;
            for (int i = 0; i < audioEx.getTrackCount(); i++) {
                MediaFormat f = audioEx.getTrackFormat(i);
                if (f.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { audioSrc = i; audioFmt = f; break; }
            }
            if (audioSrc >= 0) audioEx.selectTrack(audioSrc);

            int videoTrack = -1, audioTrack = -1;
            boolean muxStarted = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long frameUs = 1_000_000L / outFps;
            long outIndex = 0;

            byte[] prevRgb = null;
            for (int i = 0; i < frames; i++) {
                long timeUs = (long) (i * 1_000_000.0 / fps);
                Bitmap bmp = r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, w, h);
                if (bmp == null) continue;
                if (bmp.getWidth() != w || bmp.getHeight() != h)
                    bmp = Bitmap.createScaledBitmap(bmp, w, h, true);
                byte[] rgb = bmpToRgb(bmp);
                if (prevRgb != null) {
                    byte[] mid = Native.interpolate(prevRgb, rgb, w, h);
                    if (mid == null) throw new Exception("RIFE 引擎返回失败");
                    // drain before feeding to get muxer started
                    int[] st = drain(enc, mux, info, videoTrack, audioTrack, muxStarted, audioFmt, audioSrc >= 0);
                    videoTrack = st[0]; audioTrack = st[1]; muxStarted = st[2] == 1;
                    feed(enc, mid, w, h, outIndex++ * frameUs);
                }
                int[] st = drain(enc, mux, info, videoTrack, audioTrack, muxStarted, audioFmt, audioSrc >= 0);
                videoTrack = st[0]; audioTrack = st[1]; muxStarted = st[2] == 1;
                feed(enc, rgb, w, h, outIndex++ * frameUs);
                prevRgb = rgb;
                setProgress((int) ((i + 1) * 95.0 / frames),
                        "补帧中 " + (i + 1) + "/" + frames + " 帧 · " + w + "×" + h + " · 输出 " + outFps + "fps");
            }
            // EOS
            int inIdx = enc.dequeueInputBuffer(10000);
            if (inIdx >= 0) enc.queueInputBuffer(inIdx, 0, 0, outIndex * frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            long deadline = System.currentTimeMillis() + 30000;
            while (System.currentTimeMillis() < deadline) {
                int[] st = drain(enc, mux, info, videoTrack, audioTrack, muxStarted, audioFmt, audioSrc >= 0);
                videoTrack = st[0]; audioTrack = st[1]; muxStarted = st[2] == 1;
                if (st[3] == 1) break;
                Thread.sleep(10);
            }
            if (!muxStarted) throw new Exception("编码器没有输出");
            // copy audio
            if (audioSrc >= 0 && audioTrack >= 0) {
                ByteBuffer buf = ByteBuffer.allocate(1024 * 1024);
                while (true) {
                    int size = audioEx.readSampleData(buf, 0);
                    if (size < 0) break;
                    MediaCodec.BufferInfo ai = new MediaCodec.BufferInfo();
                    ai.offset = 0; ai.size = size; ai.presentationTimeUs = audioEx.getSampleTime();
                    ai.flags = (audioEx.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                            ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    mux.writeSampleData(audioTrack, buf, ai);
                    audioEx.advance();
                }
            }
            mux.stop(); mux.release(); mux = null;
            enc.stop(); enc.release(); enc = null;

            setProgress(98, "保存到相册…");
            String name = "ALH_" + System.currentTimeMillis() + ".mp4";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            cv.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ALH");
            Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
            try (InputStream in = new FileInputStream(tmp); OutputStream o = getContentResolver().openOutputStream(uri)) {
                byte[] b = new byte[65536]; int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
            }
            long sec = (System.currentTimeMillis() - t0) / 1000;
            setBusy(false, "完成 ✓ " + w + "×" + h + " " + outFps + "fps，用时 " + sec + " 秒，已存 Movies/ALH/" + name);
        } catch (Exception e) {
            setBusy(false, "失败：" + e.getMessage());
        } finally {
            try { r.release(); } catch (Exception ignored) {}
            try { if (enc != null) { enc.stop(); enc.release(); } } catch (Exception ignored) {}
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
            try { if (audioEx != null) audioEx.release(); } catch (Exception ignored) {}
        }
    }

    // returns {videoTrack, audioTrack, muxStarted, eos}
    int[] drain(MediaCodec enc, MediaMuxer mux, MediaCodec.BufferInfo info,
                int videoTrack, int audioTrack, boolean muxStarted, MediaFormat audioFmt, boolean hasAudio) {
        int eos = 0;
        while (true) {
            int idx = enc.dequeueOutputBuffer(info, 0);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                videoTrack = mux.addTrack(enc.getOutputFormat());
                if (hasAudio) audioTrack = mux.addTrack(audioFmt);
                mux.start(); muxStarted = true;
            } else if (idx >= 0) {
                ByteBuffer buf = enc.getOutputBuffer(idx);
                if (muxStarted && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0)
                    mux.writeSampleData(videoTrack, buf, info);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eos = 1;
                enc.releaseOutputBuffer(idx, false);
                if (eos == 1) break;
            }
        }
        return new int[]{videoTrack, audioTrack, muxStarted ? 1 : 0, eos};
    }

    void feed(MediaCodec enc, byte[] rgb, int w, int h, long ptsUs) throws Exception {
        int idx = enc.dequeueInputBuffer(100000);
        if (idx < 0) throw new Exception("编码器输入超时");
        android.media.Image img = enc.getInputImage(idx);
        if (img == null) throw new Exception("编码器不支持图像输入");
        // RGB -> YUV420 planes
        android.media.Image.Plane[] planes = img.getPlanes();
        ByteBuffer yBuf = planes[0].getBuffer(); int yStride = planes[0].getRowStride();
        ByteBuffer uBuf = planes[1].getBuffer(); int uStride = planes[1].getRowStride(); int uPix = planes[1].getPixelStride();
        ByteBuffer vBuf = planes[2].getBuffer(); int vStride = planes[2].getRowStride(); int vPix = planes[2].getPixelStride();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = (y * w + x) * 3;
                int r = rgb[i] & 0xff, g = rgb[i + 1] & 0xff, b = rgb[i + 2] & 0xff;
                int yy = (int) (0.299 * r + 0.587 * g + 0.114 * b);
                yBuf.put(y * yStride + x, (byte) yy);
                if ((x & 1) == 0 && (y & 1) == 0) {
                    int u = (int) (-0.1687 * r - 0.3313 * g + 0.5 * b + 128);
                    int v = (int) (0.5 * r - 0.4187 * g - 0.0813 * b + 128);
                    uBuf.put((y / 2) * uStride + (x / 2) * uPix, (byte) Math.max(0, Math.min(255, u)));
                    vBuf.put((y / 2) * vStride + (x / 2) * vPix, (byte) Math.max(0, Math.min(255, v)));
                }
            }
        }
        enc.queueInputBuffer(idx, 0, w * h * 3 / 2, ptsUs, 0);
    }
}
