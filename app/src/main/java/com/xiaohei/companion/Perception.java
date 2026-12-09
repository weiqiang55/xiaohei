package com.xiaohei.companion;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.hardware.Camera;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.FaceDetector;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.graphics.SurfaceTexture;

/**
 * 阶段1·手机感知层：前置摄像头人脸检测 + 加速度计摇一摇 + 光线明暗。
 * 全部零依赖（用系统自带 FaceDetector 与 SensorManager），不增大 APK，
 * 且摄像头用 1x1 隐藏 SurfaceTexture 驱动，界面上看不到预览。
 * 只在独立后台线程检测，不阻塞语音/对话；任何异常都被吞掉，绝不影响主流程。
 */
public class Perception {

    public interface Listener {
        /** 是否看到人脸；nx/ny 归一化到 [-1,1]，(0,0)=画面正中 */
        void onFace(boolean present, float nx, float ny);
        /** 摇一摇 */
        void onShake();
        /** 环境变暗(dark=true)/变亮(false) */
        void onLight(boolean dark);
        /** 感知层自检信息（显示在状态栏） */
        void onError(String msg);
    }

    // 真机若"左右看反了"，把 MIRROR 改成 false 即可。
    private static final boolean MIRROR = true;
    // 前置摄像头原始帧方向因机型而异，依次尝试，命中即停；通常第一个就中。
    private static final int[] ROTATIONS = {90, 270, 0, 180};
    private static final long FACE_INTERVAL = 650;   // 人脸检测节流(ms)
    private static final long SHAKE_COOL = 1200;     // 摇一摇冷却(ms)
    private static final long LIGHT_COOL = 5000;     // 明暗变化冷却(ms)

    private final Context ctx;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private HandlerThread thread;
    private Handler work;
    private Camera camera;
    private volatile boolean running = false;
    private long lastFaceCheck = 0;

    private SensorManager sm;
    private Sensor accel, light;
    private long lastShake = 0, lastLight = 0;
    private boolean wasDark = false;

    public Perception(Context c, Listener l) {
        ctx = c;
        listener = l;
    }

    public void start() {
        if (running) return;
        running = true;
        startSensors();
        thread = new HandlerThread("xiaohei-perception");
        thread.start();
        work = new Handler(thread.getLooper());
        work.post(this::openCamera);
    }

    public void stop() {
        running = false;
        stopSensors();
        if (work != null) work.post(this::closeCamera);
        if (thread != null) { thread.quitSafely(); thread = null; }
        work = null;
    }

    // ================= 摄像头人脸检测 =================
    private void openCamera() {
        try {
            int n = Camera.getNumberOfCameras();
            int id = -1;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < n; i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) { id = i; break; }
            }
            if (id < 0 && n > 0) id = 0; // 没有前置就用后置
            if (id < 0) throw new Exception("没有可用摄像头");

            camera = Camera.open(id);
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) {
                if (s.width < 320 || s.width > 1280) continue;
                if (best == null || Math.abs(s.width - 640) < Math.abs(best.width - 640)) best = s;
            }
            if (best == null) best = p.getPreviewSize();
            p.setPreviewSize(best.width, best.height);
            camera.setParameters(p);
            camera.setPreviewTexture(new SurfaceTexture(0)); // 隐藏预览，不占界面
            camera.setPreviewCallback(this::onFrame);
            camera.startPreview();
            ui.post(() -> listener.onError("眼睛已开启：看得见你啦"));
        } catch (Throwable t) {
            String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            ui.post(() -> listener.onError("人脸感知未开启：" + m));
        }
    }

    private void closeCamera() {
        try {
            if (camera != null) {
                camera.setPreviewCallback(null);
                camera.stopPreview();
                camera.release();
            }
        } catch (Throwable ignore) { }
        camera = null;
    }

    private void onFrame(byte[] data, Camera cam) {
        long now = System.currentTimeMillis();
        if (now - lastFaceCheck < FACE_INTERVAL) return;
        lastFaceCheck = now;
        detect(data, cam);
    }

    private void detect(byte[] data, Camera cam) {
        Bitmap raw = null;
        try {
            Camera.Size sz = cam.getParameters().getPreviewSize();
            int w = sz.width, h = sz.height;
            if (data == null || data.length < w * h) return;
            int[] px = new int[w * h];
            for (int i = 0; i < w * h; i++) {
                int y = data[i] & 0xFF;
                px[i] = (0xFF << 24) | (y << 16) | (y << 8) | y;
            }
            raw = Bitmap.createBitmap(px, w, h, Bitmap.Config.RGB_565);

            boolean found = false;
            for (int rot : ROTATIONS) {
                Bitmap up = rotate(raw, w, h, rot);
                if (up == null) continue;
                try {
                    FaceDetector fd = new FaceDetector(up.getWidth(), up.getHeight(), 1);
                    FaceDetector.Face[] faces = new FaceDetector.Face[1];
                    int cnt = fd.findFaces(up, faces);
                    if (cnt > 0 && faces[0] != null) {
                        PointF mid = new PointF();
                        faces[0].getMidPoint(mid);
                        float nx = (mid.x - up.getWidth() / 2f) / (up.getWidth() / 2f);
                        float ny = (mid.y - up.getHeight() / 2f) / (up.getHeight() / 2f);
                        if (MIRROR) nx = -nx;
                        final float fx = clamp(nx), fy = clamp(ny);
                        ui.post(() -> listener.onFace(true, fx, fy));
                        found = true;
                        break;
                    }
                } finally {
                    up.recycle();
                }
            }
            if (!found) ui.post(() -> listener.onFace(false, 0, 0));
        } catch (Throwable ignore) {
            // 单帧检测失败：忽略，下一帧继续
        } finally {
            if (raw != null) raw.recycle();
        }
    }

    /** 把传感器原始帧旋转成人脸正立；createBitmap 会按矩阵自动算出输出尺寸 */
    private static Bitmap rotate(Bitmap src, int w, int h, int rot) {
        try {
            if (rot == 0) return Bitmap.createBitmap(src, 0, 0, w, h);
            Matrix m = new Matrix();
            m.setRotate(rot);
            if (rot == 90) m.postTranslate(h, 0);
            else if (rot == 180) m.postTranslate(w, h);
            else if (rot == 270) m.postTranslate(0, w);
            return Bitmap.createBitmap(src, 0, 0, w, h, m, false);
        } catch (Throwable t) {
            return null;
        }
    }

    private static float clamp(float v) {
        return v < -1f ? -1f : (v > 1f ? 1f : v);
    }

    // ================= 传感器 =================
    private void startSensors() {
        try {
            sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return;
            accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            light = sm.getDefaultSensor(Sensor.TYPE_LIGHT);
            if (accel != null) sm.registerListener(sensorCb, accel, SensorManager.SENSOR_DELAY_NORMAL);
            if (light != null) sm.registerListener(sensorCb, light, SensorManager.SENSOR_DELAY_NORMAL);
        } catch (Throwable ignore) { }
    }

    private void stopSensors() {
        try { if (sm != null) sm.unregisterListener(sensorCb); } catch (Throwable ignore) { }
        sm = null;
    }

    private final SensorEventListener sensorCb = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            long now = System.currentTimeMillis();
            if (e.sensor != null && e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
                float x = e.values[0], y = e.values[1], z = e.values[2];
                double mag = Math.sqrt(x * x + y * y + z * z);
                if (mag > 15 && now - lastShake > SHAKE_COOL) {
                    lastShake = now;
                    ui.post(() -> listener.onShake());
                }
            } else if (e.sensor != null && e.sensor.getType() == Sensor.TYPE_LIGHT) {
                boolean dark = e.values[0] < 12;
                if (dark != wasDark && now - lastLight > LIGHT_COOL) {
                    wasDark = dark;
                    lastLight = now;
                    final boolean d = dark;
                    ui.post(() -> listener.onLight(d));
                }
            }
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    };
}
