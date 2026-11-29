package com.xiaohei.companion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/**
 * 小黑的脸：Canvas 绘制，会眨眼、有 5 种表情、说话时嘴巴会动。
 * 全部坐标以 400x320 的设计稿为基准，按屏幕大小等比缩放（u 为缩放单位）。
 */
public class FaceView extends View {

    private static final String[] EMOS = {"neutral", "happy", "sad", "surprised", "angry"};

    private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyeFillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyeRingP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pupilP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint browP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blushP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mouthP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint antennaP = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile String emotion = "neutral";
    private volatile boolean talking = false;
    private volatile boolean eyesOpen = true;
    private float phase = 0f;

    private final Handler h = new Handler(Looper.getMainLooper());

    private final Runnable animTick = new Runnable() {
        @Override public void run() {
            if (talking) { phase += 0.35f; invalidate(); }
            h.postDelayed(this, 33);
        }
    };

    private final Runnable blinkTick = new Runnable() {
        @Override public void run() {
            eyesOpen = false; invalidate();
            h.postDelayed(new Runnable() {
                @Override public void run() { eyesOpen = true; invalidate(); }
            }, 130);
            h.postDelayed(this, 1800 + (long) (Math.random() * 3200));
        }
    };

    public FaceView(Context c) {
        super(c);
        bgP.setColor(Color.parseColor("#2C2454"));
        bgP.setStyle(Paint.Style.FILL);
        ringP.setColor(Color.parseColor("#463A7D"));
        ringP.setStyle(Paint.Style.STROKE);
        eyeFillP.setColor(Color.parseColor("#0D0A1C"));
        eyeFillP.setStyle(Paint.Style.FILL);
        eyeRingP.setColor(Color.parseColor("#6C5CE7"));
        eyeRingP.setStyle(Paint.Style.STROKE);
        pupilP.setColor(Color.parseColor("#C8BFFF"));
        pupilP.setStyle(Paint.Style.FILL);
        browP.setColor(Color.parseColor("#9A8CF0"));
        browP.setStyle(Paint.Style.FILL);
        blushP.setColor(Color.parseColor("#6C5CE7"));
        blushP.setStyle(Paint.Style.FILL);
        mouthP.setColor(Color.parseColor("#C8BFFF"));
        mouthP.setStyle(Paint.Style.STROKE);
        mouthP.setStrokeCap(Paint.Cap.ROUND);
        antennaP.setColor(Color.parseColor("#6C5CE7"));
        antennaP.setStyle(Paint.Style.FILL);
        ringP.setStrokeWidth(2f);
        h.postDelayed(animTick, 33);
        h.postDelayed(blinkTick, 2000);
    }

    public void setEmotion(String e) {
        emotion = inEmos(e) ? e : "neutral";
        phase = 0f;
        postInvalidate();
    }

    public void setTalking(boolean t) {
        talking = t;
        if (!t) phase = 0f;
        postInvalidate();
    }

    private boolean inEmos(String e) {
        for (String s : EMOS) if (s.equals(e)) return true;
        return false;
    }

    // ---- 每种表情的参数 ----
    private float browY(String e) {
        switch (e) {
            case "happy": return -5f;
            case "sad": return 4f;
            case "surprised": return -10f;
            case "angry": return -2f;
            default: return 0f;
        }
    }

    private float browRotL(String e) {
        if (e.equals("sad")) return -14f;
        if (e.equals("angry")) return 18f;
        return 0f;
    }

    private float browRotR(String e) {
        if (e.equals("sad")) return 14f;
        if (e.equals("angry")) return -18f;
        return 0f;
    }

    private float eyeS(String e) {
        switch (e) {
            case "happy": return 0.72f;
            case "sad": return 0.9f;
            case "surprised": return 1.25f;
            case "angry": return 0.85f;
            default: return 1f;
        }
    }

    private float blushA(String e) {
        switch (e) {
            case "happy": return 0.5f;
            case "sad": return 0.12f;
            case "surprised": return 0.3f;
            case "angry": return 0.1f;
            default: return 0.25f;
        }
    }

    // 嘴巴路径（设计稿坐标，脸中心为 200,160）
    private void mouthPath(Path p, String e) {
        p.reset();
        if (e.equals("happy")) {
            p.moveTo(150, 200); p.quadTo(200, 248, 250, 200);
        } else if (e.equals("sad")) {
            p.moveTo(158, 224); p.quadTo(200, 196, 242, 224);
        } else if (e.equals("surprised")) {
            p.moveTo(200, 202); p.quadTo(224, 232, 200, 246);
            p.quadTo(176, 232, 200, 202);
        } else if (e.equals("angry")) {
            p.moveTo(160, 218); p.lineTo(240, 206);
        } else {
            p.moveTo(160, 205); p.quadTo(200, 222, 240, 205);
        }
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        int w = getWidth(), hgt = getHeight();
        float u = Math.min(w, hgt) / 400f;
        float cx = w / 2f, cy = hgt / 2f;
        String e = emotion;

        // 脸的底板
        float fw = 380 * u, fh = 300 * u;
        RectF faceRect = new RectF(cx - fw / 2, cy - fh / 2, cx + fw / 2, cy + fh / 2);
        cv.drawRoundRect(faceRect, 46 * u, 46 * u, bgP);
        ringP.setStrokeWidth(2 * u);
        cv.drawRoundRect(faceRect, 46 * u, 46 * u, ringP);

        // 触角
        float topY = cy - fh / 2;
        antennaP.setStrokeWidth(4 * u);
        antennaP.setAlpha(255);
        cv.drawLine(cx, topY, cx, topY - 12 * u, antennaP);
        antennaP.setAlpha(160 + (int) (Math.abs(Math.sin(System.currentTimeMillis() / 600d)) * 95));
        cv.drawCircle(cx, topY - 16 * u, 8 * u, antennaP);
        antennaP.setAlpha(255);

        // 眉毛
        float browY0 = cy - 64 * u + browY(e) * u;
        drawBrow(cv, u, cx - 67 * u, browY0, browRotL(e));
        drawBrow(cv, u, cx + 67 * u, browY0, browRotR(e));

        // 眼睛
        float eyeY = cy - 20 * u;
        float es = eyeS(e) * (eyesOpen ? 1f : 0.12f);
        drawEye(cv, u, cx - 67 * u, eyeY, es);
        drawEye(cv, u, cx + 67 * u, eyeY, es);

        // 腮红
        blushP.setAlpha((int) (blushA(e) * 255));
        drawBlush(cv, u, cx - 110 * u, cy + 20 * u);
        drawBlush(cv, u, cx + 110 * u, cy + 20 * u);

        // 嘴巴（说话时围绕中心纵向缩放）
        Path mp = new Path();
        mouthPath(mp, e);
        float my = cy + 45 * u;
        cv.save();
        cv.translate(0, my);
        if (talking) {
            float s = 0.55f + Math.abs((float) Math.sin(phase)) * 0.75f;
            cv.scale(1f, s);
        }
        cv.translate(0, -my);
        mouthP.setStrokeWidth(7 * u);
        cv.drawPath(mp, mouthP);
        cv.restore();
    }

    private void drawBrow(Canvas cv, float u, float x, float y, float rotDeg) {
        cv.save();
        cv.translate(x, y + 4.5f * u);
        cv.rotate(rotDeg);
        RectF r = new RectF(-35 * u, -4.5f * u, 35 * u, 4.5f * u);
        cv.drawRoundRect(r, 4.5f * u, 4.5f * u, browP);
        cv.restore();
    }

    private void drawEye(Canvas cv, float u, float x, float y, float scale) {
        cv.save();
        cv.translate(x, y);
        cv.scale(scale, scale);
        cv.drawCircle(0, 0, 30 * u, eyeFillP);
        eyeRingP.setStrokeWidth(3 * u);
        cv.drawCircle(0, 0, 30 * u, eyeRingP);
        cv.drawCircle(0, 2 * u, 12 * u, pupilP);
        cv.restore();
    }

    private void drawBlush(Canvas cv, float u, float x, float y) {
        cv.save();
        cv.translate(x, y);
        RectF r = new RectF(-16 * u, -9 * u, 16 * u, 9 * u);
        cv.drawOval(r, blushP);
        cv.restore();
    }
}
