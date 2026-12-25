package com.bgg.haber;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentValues;
import android.content.pm.ActivityInfo;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.media.CamcorderProfile;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import java.io.File;

// Ön kamera + üstte akan metin. Metin videoya kaydedilmez.
@SuppressWarnings("deprecation")
class Prompter implements TextureView.SurfaceTextureListener {
    private final Activity act;
    private final Dialog d;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final TextView text;
    private final ScrollView scroll;
    private final TextureView view;
    private final Button play, rec;
    private Camera camera;
    private CamcorderProfile profile;
    private int cameraId = -1, rotation = 270;
    private MediaRecorder recorder;
    private Uri video;
    private ParcelFileDescriptor file;
    private float speed = 1f, pos;
    private boolean playing, ready;

    Prompter(Activity a, Feed.Item item) {
        act = a;
        final int before = a.getRequestedOrientation();
        a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar);
        int height = a.getResources().getDisplayMetrics().heightPixels;
        view = new TextureView(a);
        view.setSurfaceTextureListener(this);
        text = new TextView(a);
        text.setTextColor(0xFFFFFFFF);
        text.setTextSize(28);
        text.setShadowLayer(6, 0, 0, 0xFF000000);
        text.setText("Özet hazırlanıyor…");
        text.setPadding(40, height / 4, 40, height / 3);
        scroll = new ScrollView(a);
        scroll.setBackgroundColor(0x66000000);
        scroll.addView(text);
        FrameLayout stage = new FrameLayout(a);
        stage.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        stage.addView(scroll, new FrameLayout.LayoutParams(-1, height * 2 / 5, Gravity.TOP)); // lense yakın
        LinearLayout bar = new LinearLayout(a), root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        button(bar, "Yavaş").setOnClickListener(v -> speed = Math.max(0.25f, speed - 0.25f));
        play = button(bar, "Başlat");
        play.setOnClickListener(v -> play(!playing));
        button(bar, "Hızlı").setOnClickListener(v -> speed = Math.min(4f, speed + 0.25f));
        rec = button(bar, "● Kayıt");
        rec.setOnClickListener(v -> { if (recorder == null) start(); else stop(); });
        button(bar, "Kapat").setOnClickListener(v -> d.dismiss());
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(bar);
        d.setContentView(root);
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        d.setOnDismissListener(x -> {
            timer.removeCallbacksAndMessages(null);
            stop();
            release();
            a.setRequestedOrientation(before);
        });
        d.show();
        final float density = a.getResources().getDisplayMetrics().density;
        timer.post(new Runnable() {
            @Override public void run() {
                if (!d.isShowing()) return;
                if (playing) {
                    if (Math.abs(scroll.getScrollY() - pos) > 3) pos = scroll.getScrollY();
                    pos = Math.min(pos + speed * density * 0.6f, Math.max(0, text.getHeight() - scroll.getHeight()));
                    scroll.scrollTo(0, (int) pos);
                }
                timer.postDelayed(this, 16);
            }
        });
        new Thread(() -> {
            final String body = Feed.summary(item);
            a.runOnUiThread(() -> { text.setText(item.title + "\n\n" + body); ready = true; begin(); });
        }).start();
    }

    void close() { d.dismiss(); }

    private Button button(LinearLayout bar, String name) {
        Button b = new Button(act);
        b.setText(name);
        b.setTextSize(12);
        bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }

    private void play(boolean on) {
        playing = on;
        pos = scroll.getScrollY();
        play.setText(on ? "Durdur" : "Başlat");
    }

    // Kamera ve özet hazır olunca 3 saniye sayıp kaydı ve akışı başlatır
    private void begin() {
        if (!ready || camera == null || !d.isShowing()) return;
        ready = false;
        for (int n = 0; n < 3; n++) {
            final int left = 3 - n;
            timer.postDelayed(() -> { if (recorder == null) rec.setText(String.valueOf(left)); }, n * 1000);
        }
        timer.postDelayed(() -> { if (recorder == null) start(); play(true); }, 3000);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) {
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int n = 0; n < Camera.getNumberOfCameras(); n++) {
                Camera.getCameraInfo(n, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) { cameraId = n; rotation = info.orientation; break; }
            }
            camera = Camera.open(cameraId);
            profile = CamcorderProfile.get(cameraId, CamcorderProfile.hasProfile(cameraId, CamcorderProfile.QUALITY_720P)
                ? CamcorderProfile.QUALITY_720P : CamcorderProfile.QUALITY_HIGH);
            Camera.Parameters p = camera.getParameters();
            for (Camera.Size s : p.getSupportedPreviewSizes())
                if (s.width == profile.videoFrameWidth && s.height == profile.videoFrameHeight) p.setPreviewSize(s.width, s.height);
            camera.setParameters(p);
            camera.setDisplayOrientation((360 - rotation % 360) % 360);
            camera.setPreviewTexture(surface);
            camera.startPreview();
            Camera.Size s = p.getPreviewSize(); // dikey ekranda oran korunur
            int vw = view.getWidth(), vh = view.getHeight();
            int width = Math.min(vw, vh * s.height / s.width);
            view.setLayoutParams(new FrameLayout.LayoutParams(width, width * s.width / s.height, Gravity.CENTER));
            begin();
        } catch (Exception e) {
            release();
            toast("Ön kamera açılamadı");
        }
    }

    private void start() {
        if (camera == null) return;
        try {
            String name = "bgg_" + System.currentTimeMillis() + ".mp4";
            recorder = new MediaRecorder();
            camera.unlock();
            recorder.setCamera(camera);
            recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            recorder.setVideoSource(MediaRecorder.VideoSource.CAMERA);
            recorder.setProfile(profile);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/BGG NEWS");
                video = act.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                file = act.getContentResolver().openFileDescriptor(video, "w");
                recorder.setOutputFile(file.getFileDescriptor());
            } else recorder.setOutputFile(new File(act.getExternalFilesDir(Environment.DIRECTORY_MOVIES), name).getAbsolutePath());
            recorder.setOrientationHint(rotation);
            recorder.prepare();
            recorder.start();
            rec.setText("■ Bitir");
        } catch (Exception e) {
            finish(false);
            toast("Video kaydı başlatılamadı");
        }
    }

    private void stop() {
        if (recorder == null) return;
        boolean ok = true;
        try { recorder.stop(); } catch (Exception e) { ok = false; }
        finish(ok);
        if (ok) toast(Build.VERSION.SDK_INT >= 29 ? "Video galeriye kaydedildi" : "Video uygulama klasörüne kaydedildi");
    }

    private void finish(boolean keep) {
        if (recorder != null) recorder.release();
        recorder = null;
        try { if (file != null) file.close(); } catch (Exception ignored) { }
        if (!keep && video != null) act.getContentResolver().delete(video, null, null);
        file = null;
        video = null;
        if (camera != null) try { camera.lock(); } catch (Exception ignored) { }
        rec.setText("● Kayıt");
    }

    private void release() {
        if (camera != null) { camera.stopPreview(); camera.release(); camera = null; }
    }

    private void toast(String message) { Toast.makeText(act, message, Toast.LENGTH_LONG).show(); }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { stop(); release(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture s) { }
}
