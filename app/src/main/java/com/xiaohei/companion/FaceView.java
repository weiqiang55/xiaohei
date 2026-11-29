package com.xiaohei.companion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/**
 * 小黑的脸：Canvas 绘制，会眨眼、眼神四处看、轻轻浮动，
 * 5 种表情 + 说话时嘴巴会动。设计稿 400x360，按屏幕等比缩放（u）。
 */
public class FaceView extends View {

    private static final String[] EMOS = {"neutral", "happy", "sad", "surprised", "angry"};

    private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyeFillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyeRingP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pupilP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hiP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint browP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blushP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mouthP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mouthFillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint antennaP = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile String emotion = "neutral";
    private volatile boolean talking = false;
    private volatile boolean eyesOpen = true;
    private float phase = 0f;
    private long lastFrame = 0;

    // 眼神目标（设计稿坐标偏移），缓慢跟随
    private float lookX = 0, lookY = 0;
    private float lookTX = 0, lookTY = 0;
    private long nextLookAt = 0;

    private final Handler h = new Handler(Looper.getMainLooper());

    private final Runnable animTick = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            if (lastFrame == 0) lastFrame = now;
            // 眼神缓慢移动到随机目标
            if (now >= nextLookAt) {
                lookTX = (float) (Math.random() * 16 - 8);
                lookTY = (float) (Math.random() * 8 - 3);
                nextLookAt = now + 1500 + (long) (Math.random() * 3000);
            }
            float k = 0.08f;
            lookX += (lookTX - lookX) * k;
            lookY += (lookTY - lookY) * k;
            if (talking) phase += 0.38f;
            invalidate();
            h.postDelayed(this, 33);
        }
    };

    private final Runnable blinkTick = new Runnable() {
        @Override public void run() {
            eyesOpen = false; invalidate();
            h.postDelayed(new Runnable() {
                @Override public void run() { eyesOpen = true; invalidate(); }
            }, 140);
            h.postDelayed(this, 1600 + (long) (Math.random() * 3400));
        }
    };

    public FaceView(Context c) {
        super(c);
        glowP.setColor(Color.parseColor("#2A2350"));
        glowP.setStyle(Paint.Style.FILL);
        bgP.setColor(Color.parseColor("#2C2454"));
        bgP.setStyle(Paint.Style.FILL);
        ringP.setColor(Color.parseColor("#4A3E86"));
        ringP.setStyle(Paint.Style.STROKE);
        eyeFillP.setColor(Color.parseColor("#0B0818"));
        eyeFillP.setStyle(Paint.Style.FILL);
        eyeRingP.setColor(Color.parseColor("#7C6FF0"));
        eyeRingP.setStyle(Paint.Style.STROKE);
        pupilP.setColor(Color.parseColor("#C8BFFF"));
        pupilP.setStyle(Paint.Style.FILL);
        hiP.setColor(Color.parseColor("#FFFFFF"));
        hiP.setStyle(Paint.Style.FILL);
        browP.setColor(Color.parseColor("#A99BFA"));
        browP.setStyle(Paint.Style.FILL);
        blushP.setColor(Color.parseColor("#F27BA9"));
        blushP.setStyle(Paint.Style.FILL);
        mouthP.setColor(Color.parseColor("#C8BFFF"));
        mouthP.setStyle(Paint.Style.STROKE);
        mouthP.setStrokeCap(Paint.Cap.ROUND);
        mouthFillP.setColor(Color.parseColor("#17102E"));
        mouthFillP.setStyle(Paint.Style.FILL);
        antennaP.setColor(Color.parseColor("#8B7CF7"));
        antennaP.setStyle(Paint.Style.FILL);
        h.postDelayed(animTick, 33);
        h.postDelayed(blinkTick, 1800);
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
        if (e.equals("sad")) return -15f;
        if (e.equals("angry")) return 20f;
        if (e.equals("happy")) return -4f;
        return 0f;
    }

    private float browRotR(String e) {
        if (e.equals("sad")) return 15f;
        if (e.equals("angry")) return -20f;
        if (e.equals("happy")) return 4f;
        return 0f;
    }

    private float eyeS(String e) {
        switch (e) {
            case "happy": return 0.74f;
            case "sad": return 0.9f;
            case "surprised": return 1.28f;
            case "angry": return 0.85f;
            default: return 1f;
        }
    }

    private float blushA(String e) {
        switch (e) {
            case "happy": return 0.6f;
            case "sad": return 0.1f;
            case "surprised": return 0.3f;
            case "angry": return 0.08f;
            default: return 0.32f;
        }
    }

    // 嘴巴路径（设计稿坐标）
    private void mouthPath(Path p, String e) {
        p.reset();
        if (e.equals("happy")) {
            p.moveTo(148, 200); p.quadTo(200, 252, 252, 200);
        } else if (e.equals("sad")) {
            p.moveTo(156, 226); p.quadTo(200, 194, 244, 226);
        } else if (e.equals("surprised")) {
            p.moveTo(200, 200); p.quadTo(226, 234, 200, 250);
            p.quadTo(174, 234, 200, 200);
        } else if (e.equals("angry")) {
            p.moveTo(158, 220); p.lineTo(242, 206);
        } else {
            p.moveTo(158, 206); p.quadTo(200, 224, 242, 206);
        }
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        int w = getWidth(), hgt = getHeight();
        float u = Math.min(w, hgt) / 400f;
        long now = System.currentTimeMillis();

        // 轻轻浮动：整体上下 ±4
        float bob = (float) Math.sin(now / 900d) * 4f * u;
        float cx = w / 2f, cy = hgt / 2f + bob;
        String e = emotion;

        float fw = 384 * u, fh = 304 * u;
        RectF faceRect = new RectF(cx - fw / 2, cy - fh / 2, cx + fw / 2, cy + fh / 2);

        // 外圈柔光（呼吸）
        int breath = (int) (36 + Math.abs(Math.sin(now / 1400d)) * 26);
        glowP.setShader(null);
        glowP.setAlpha(breath);
        cv.drawRoundRect(new RectF(faceRect.left - 16 * u, faceRect.top - 16 * u,
                faceRect.right + 16 * u, faceRect.bottom + 16 * u), 60 * u, 60 * u, glowP);

        // 脸板：径向渐变（中心稍亮）
        bgP.setShader(new RadialGradient(cx, cy - fh * 0.15f, fh * 1.1f,
                Color.parseColor("#3A2F6E"), Color.parseColor("#241D4A"),
                Shader.TileMode.CLAMP));
        cv.drawRoundRect(faceRect, 52 * u, 52 * u, bgP);
        bgP.setShader(null);
        ringP.setStrokeWidth(2.5f * u);
        cv.drawRoundRect(faceRect, 52 * u, 52 * u, ringP);

        // 触角（发光小球）
        float topY = cy - fh / 2;
        antennaP.setStrokeWidth(4 * u);
        antennaP.setAlpha(255);
        cv.drawLine(cx, topY, cx, topY - 12 * u, antennaP);
        int glow = 150 + (int) (Math.abs(Math.sin(now / 500d)) * 105);
        antennaP.setAlpha(glow);
        cv.drawCircle(cx, topY - 18 * u, 9 * u, antennaP);
        antennaP.setAlpha(255);
        hiP.setAlpha((int) (glow * 0.55f));
        cv.drawCircle(cx - 3 * u, topY - 21 * u, 3 * u, hiP);
        hiP.setAlpha(255);

        // 眉毛
        float browY0 = cy - 62 * u + browY(e) * u;
        drawBrow(cv, u, cx - 67 * u, browY0, browRotL(e));
        drawBrow(cv, u, cx + 67 * u, browY0, browRotR(e));

        // 眼睛（含眼神偏移）
        float eyeY = cy - 18 * u;
        float es = eyeS(e) * (eyesOpen ? 1f : 0.1f);
        drawEye(cv, u, cx - 67 * u, eyeY, es, e);
        drawEye(cv, u, cx + 67 * u, eyeY, es, e);

        // 腮红
        blushP.setAlpha((int) (blushA(e) * 255));
        drawBlush(cv, u, cx - 112 * u, cy + 22 * u);
        drawBlush(cv, u, cx + 112 * u, cy + 22 * u);
        blushP.setAlpha(255);

        // 嘴巴（说话时围绕中心纵向缩放）
        Path mp = new Path();
        mouthPath(mp, e);
        float my = cy + 48 * u;
        cv.save();
        cv.translate(0, my);
        float s = 1f;
        if (talking) s = 0.55f + Math.abs((float) Math.sin(phase)) * 0.8f;
        cv.scale(1f, s);
        cv.translate(0, -my);
        if (talking || e.equals("surprised")) {
            cv.drawPath(mp, mouthFillP);      // 说话/惊讶时嘴巴实心，更像在张合
        }
        mouthP.setStrokeWidth(8 * u);
        cv.drawPath(mp, mouthP);
        cv.restore();
    }

    private void drawBrow(Canvas cv, float u, float x, float y, float rotDeg) {
        cv.save();
        cv.translate(x, y + 4.5f * u);
        cv.rotate(rotDeg);
        RectF r = new RectF(-33 * u, -5f * u, 33 * u, 5f * u);
        cv.drawRoundRect(r, 5f * u, 5f * u, browP);
        cv.restore();
    }

    private void drawEye(Canvas cv, float u, float x, float y, float scale, String e) {
        cv.save();
        cv.translate(x, y);
        cv.scale(scale, scale);
        cv.drawCircle(0, 0, 32 * u, eyeFillP);
        eyeRingP.setStrokeWidth(3 * u);
        cv.drawCircle(0, 0, 32 * u, eyeRingP);
        // 眼珠随眼神移动；开心时眯眼眼珠上移
        float px = lookX * u, py = (lookY + (e.equals("happy") ? 3 : 0)) * u;
        cv.drawCircle(px, py + 2 * u, 13 * u, pupilP);
        // 高光：一大一小，卡通感的关键
        cv.drawCircle(px - 6 * u, py - 8 * u, 5.5f * u, hiP);
        hiP.setAlpha(120);
        cv.drawCircle(px + 6 * u, py + 7 * u, 2.5f * u, hiP);
        hiP.setAlpha(255);
        cv.restore();
    }

    private void drawBlush(Canvas cv, float u, float x, float y) {
        cv.save();
        cv.translate(x, y);
        RectF r = new RectF(-17 * u, -10 * u, 17 * u, 10 * u);
        cv.drawOval(r, blushP);
        cv.restore();
    }
}
