package com.xiaohei.companion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/**
 * 小黑 v8 —— Canvas 手绘的卡通玩偶。
 *
 * 设计稿 400 x 460，绘制前统一 translate + scale，之后所有坐标都按设计稿写，
 * 不用再逐个乘缩放系数。包含：
 *   背景渐变 / 光晕 / 漂浮星点 / 地面光环
 *   身体、小手、围巾、心情徽章
 *   猫耳（外耳渐变 + 内耳粉）、刘海、呆毛、额头发光印记
 *   圆润脸型（多层渐变 + 顶部高光 + 下巴暗部）
 *   大眼：眼窝、眼白、多层虹膜、瞳孔、双高光、下反光、上眼睑投影、睫毛
 *   小鼻子、渐变腮红 + 斜高光
 *   嘴：微笑 / 大笑（牙 + 舌）/ 难过 / 惊讶 O / 生气 / 说话张合
 *   情绪特效：爱心、星星、泪滴、火苗
 *   动画：呼吸、摇摆、点头、眼神游移、平滑眨眼、说话嘴型、徽章脉动、表情弹跳
 *
 * 对外接口保持 setEmotion(String) / setTalking(boolean) 不变，MainActivity 无需改动逻辑。
 * 只用到 API 21 就有的 Canvas / Paint / Shader 能力，兼容荣耀 9i。
 */
public class FaceView extends View {

    private static final float DW = 400f, DH = 460f;
    private static final long BLINK_MS = 190;
    private static final String[] EMOS = {"neutral", "happy", "sad", "surprised", "angry"};

    // ================= 画笔 =================
    private final Paint bgP        = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowP   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starP     = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint bodyP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyEdgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scarfP    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scarfHiP  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeP    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeHiP  = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint earP      = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint earEdgeP  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint earInnerP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairEdgeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ahogeP    = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint headP      = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headEdgeP  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headShineP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headShadeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markP      = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint browP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint socketP   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyeWhiteP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eyeEdgeP  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint irisP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint irisMidP  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pupilP    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lidShadeP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lashP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hiP       = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hi2P      = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reflP     = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint noseP     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint noseHiP   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blushP    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blushLnP  = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint mouthP    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mouthEdP  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tongueP   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint toothP    = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fxP       = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ================= 状态 =================
    private volatile String emotion = "neutral";
    private volatile boolean talking = false;
    private long emoAt = 0;
    private float phase = 0f;
    private long lastFrame = 0;
    private volatile long blinkStart = -1;

    private float lookX = 0, lookY = 0;
    private float lookTX = 0, lookTY = 0;
    private long nextLookAt = 0;

    // 感知层：看到人脸时临时锁定眼神，stopLook() 后恢复随机游移
    private volatile boolean lookLocked = false;
    private volatile float lockedX = 0, lockedY = 0;

    private final Handler h = new Handler(Looper.getMainLooper());

    // 背景星点：x, y0, 半径, 速度, 相位
    private static final float[][] STARS = {
            {30, 70, 2.6f, 7, 0}, {364, 52, 2.0f, 11, 1}, {72, 330, 1.8f, 6, 2},
            {338, 300, 2.4f, 9, 3}, {18, 210, 1.5f, 8, 4}, {382, 190, 2.2f, 7, 5},
            {110, 44, 1.4f, 10, 6}, {292, 36, 1.7f, 6, 7}, {46, 400, 1.6f, 9, 8},
            {356, 404, 1.9f, 8, 9}, {200, 26, 1.3f, 12, 10}, {248, 420, 1.4f, 7, 11}
    };
    // 情绪特效粒子：x, y0, 大小, 相位
    private static final float[][] FX = {
            {62, 250, 11, 0}, {338, 232, 9, 1}, {88, 150, 8, 2},
            {312, 168, 10, 3}, {52, 320, 7, 4}, {348, 306, 8, 5}
    };

    private final Runnable animTick = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            if (lastFrame == 0) lastFrame = now;
            float dt = Math.min(80f, (float) (now - lastFrame));
            lastFrame = now;
            if (lookLocked) {
                // 跟随人脸：nx/ny 已在 [-1,1]，放大到与随机游移相同的像素量级
                lookTX = lockedX * 9f;
                lookTY = lockedY * 5f;
            } else if (now >= nextLookAt) {
                lookTX = (float) (Math.random() * 18 - 9);
                lookTY = (float) (Math.random() * 9 - 4);
                nextLookAt = now + 1400 + (long) (Math.random() * 3000);
            }
            float k = 0.09f;
            lookX += (lookTX - lookX) * k;
            lookY += (lookTY - lookY) * k;
            if (talking) phase += dt * 0.013f;
            invalidate();
            h.postDelayed(this, 33);
        }
    };

    private final Runnable blinkTick = new Runnable() {
        @Override public void run() {
            blinkStart = System.currentTimeMillis();
            h.postDelayed(this, 2000 + (long) (Math.random() * 3400));
        }
    };

    public FaceView(Context c) {
        super(c);
        initPaints();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        h.removeCallbacks(animTick);
        h.removeCallbacks(blinkTick);
        lastFrame = 0;
        h.postDelayed(animTick, 33);
        h.postDelayed(blinkTick, 1600);
    }

    /** 页面销毁时停掉动画循环，避免 Runnable 一直持有 View 造成泄漏 */
    @Override protected void onDetachedFromWindow() {
        h.removeCallbacks(animTick);
        h.removeCallbacks(blinkTick);
        super.onDetachedFromWindow();
    }

    // ================= 画笔初始化（渐变坐标都是设计稿坐标，可缓存） =================
    private void initPaints() {
        bgP.setStyle(Paint.Style.FILL);

        haloP.setStyle(Paint.Style.FILL);
        haloP.setShader(new RadialGradient(200, 210, 250,
                new int[]{0x553C2C86, 0x222A2054, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));

        shadowP.setStyle(Paint.Style.FILL);
        shadowP.setColor(0x660A0718);
        ringP.setStyle(Paint.Style.STROKE);
        ringP.setColor(0x4D6C5CE7);
        ringP.setStrokeWidth(3f);
        starP.setStyle(Paint.Style.FILL);
        starP.setColor(0xFFFFFFFF);

        bodyP.setStyle(Paint.Style.FILL);
        bodyP.setShader(new LinearGradient(200, 330, 200, 438,
                new int[]{0xFF5B489C, 0xFF3A2C74, 0xFF221A46},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        bodyEdgeP.setStyle(Paint.Style.STROKE);
        bodyEdgeP.setStrokeWidth(3.5f);
        bodyEdgeP.setColor(0xFF8770DA);
        handP.setStyle(Paint.Style.FILL);
        handP.setColor(0xFF4A3A88);

        scarfP.setStyle(Paint.Style.FILL);
        scarfP.setShader(new LinearGradient(120, 322, 280, 356,
                0xFFFF9DC0, 0xFFE0679E, Shader.TileMode.CLAMP));
        scarfHiP.setStyle(Paint.Style.STROKE);
        scarfHiP.setStrokeWidth(3f);
        scarfHiP.setColor(0x80FFFFFF);
        badgeP.setStyle(Paint.Style.FILL);
        badgeHiP.setStyle(Paint.Style.FILL);
        badgeHiP.setColor(0x99FFFFFF);

        earP.setStyle(Paint.Style.FILL);
        earP.setShader(new LinearGradient(90, 50, 150, 130,
                0xFF5B489C, 0xFF2A2054, Shader.TileMode.CLAMP));
        earEdgeP.setStyle(Paint.Style.STROKE);
        earEdgeP.setStrokeWidth(3.5f);
        earEdgeP.setColor(0xFF8770DA);
        earInnerP.setStyle(Paint.Style.FILL);
        earInnerP.setShader(new RadialGradient(116, 88, 42,
                0xFFFFA9CD, 0xFFB765A3, Shader.TileMode.CLAMP));

        hairP.setStyle(Paint.Style.FILL);
        hairP.setShader(new LinearGradient(200, 90, 200, 132,
                0xFF6A55B8, 0xFF332566, Shader.TileMode.CLAMP));
        hairEdgeP.setStyle(Paint.Style.STROKE);
        hairEdgeP.setStrokeWidth(2.5f);
        hairEdgeP.setColor(0xFF9B84F0);
        ahogeP.setStyle(Paint.Style.STROKE);
        ahogeP.setStrokeCap(Paint.Cap.ROUND);
        ahogeP.setStrokeWidth(6.5f);
        ahogeP.setColor(0xFF9B84F0);

        headP.setStyle(Paint.Style.FILL);
        headP.setShader(new LinearGradient(200, 92, 200, 316,
                new int[]{0xFF5C4AA6, 0xFF3E2F7C, 0xFF251B4E},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        headEdgeP.setStyle(Paint.Style.STROKE);
        headEdgeP.setStrokeWidth(3.8f);
        headEdgeP.setColor(0xFF957DEC);
        headShineP.setStyle(Paint.Style.FILL);
        headShineP.setShader(new RadialGradient(170, 128, 120,
                0x4DFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        headShadeP.setStyle(Paint.Style.FILL);
        headShadeP.setShader(new RadialGradient(200, 316, 130,
                0x44120A30, 0x00000000, Shader.TileMode.CLAMP));
        markP.setStyle(Paint.Style.FILL);

        browP.setStyle(Paint.Style.STROKE);
        browP.setStrokeCap(Paint.Cap.ROUND);
        browP.setStrokeWidth(7f);
        browP.setColor(0xFFB7A4FF);
        socketP.setStyle(Paint.Style.FILL);
        socketP.setColor(0x33100A28);
        eyeWhiteP.setStyle(Paint.Style.FILL);
        eyeWhiteP.setShader(new LinearGradient(146, 166, 146, 242,
                0xFFFFFFFF, 0xFFD8CEFA, Shader.TileMode.CLAMP));
        eyeEdgeP.setStyle(Paint.Style.STROKE);
        eyeEdgeP.setStrokeWidth(2.5f);
        eyeEdgeP.setColor(0xFF2A1C50);
        irisP.setStyle(Paint.Style.FILL);
        irisMidP.setStyle(Paint.Style.STROKE);
        irisMidP.setStrokeWidth(3f);
        irisMidP.setColor(0xFFE4D6FF);
        pupilP.setStyle(Paint.Style.FILL);
        pupilP.setColor(0xFF160E34);
        lidShadeP.setStyle(Paint.Style.STROKE);
        lidShadeP.setStrokeCap(Paint.Cap.ROUND);
        lidShadeP.setStrokeWidth(15f);
        lidShadeP.setColor(0x4D1A1038);
        lashP.setStyle(Paint.Style.STROKE);
        lashP.setStrokeCap(Paint.Cap.ROUND);
        lashP.setStrokeWidth(8.5f);
        lashP.setColor(0xFF201440);
        hiP.setStyle(Paint.Style.FILL);
        hiP.setColor(0xFFFFFFFF);
        hi2P.setStyle(Paint.Style.FILL);
        hi2P.setColor(0xCCFFFFFF);
        reflP.setStyle(Paint.Style.STROKE);
        reflP.setStrokeCap(Paint.Cap.ROUND);
        reflP.setStrokeWidth(3f);
        reflP.setColor(0x80FFFFFF);

        noseP.setStyle(Paint.Style.FILL);
        noseP.setColor(0xFFC7A9FF);
        noseHiP.setStyle(Paint.Style.FILL);
        noseHiP.setColor(0xCCFFFFFF);
        blushP.setStyle(Paint.Style.FILL);
        blushLnP.setStyle(Paint.Style.STROKE);
        blushLnP.setStrokeCap(Paint.Cap.ROUND);
        blushLnP.setStrokeWidth(2.6f);
        blushLnP.setColor(0x66FFFFFF);

        mouthP.setStyle(Paint.Style.FILL);
        mouthP.setColor(0xFF3B1734);
        mouthEdP.setStyle(Paint.Style.STROKE);
        mouthEdP.setStrokeCap(Paint.Cap.ROUND);
        mouthEdP.setStrokeJoin(Paint.Join.ROUND);
        mouthEdP.setStrokeWidth(5f);
        mouthEdP.setColor(0xFF2A1230);
        tongueP.setStyle(Paint.Style.FILL);
        tongueP.setColor(0xFFFF7FA5);
        toothP.setStyle(Paint.Style.FILL);
        toothP.setColor(0xFFFFFCFF);
        fxP.setStyle(Paint.Style.FILL);
    }

    // ================= 对外接口 =================
    public void setEmotion(String e) {
        emotion = inEmos(e) ? e : "neutral";
        emoAt = System.currentTimeMillis();
        phase = 0f;
        postInvalidate();
    }

    public void setTalking(boolean t) {
        talking = t;
        if (!t) phase = 0f;
        postInvalidate();
    }

    /** 让眼睛看向某方向（nx/ny ∈ [-1,1]），感知层调用 */
    public void lookAt(float nx, float ny) {
        lockedX = nx;
        lockedY = ny;
        lookLocked = true;
    }

    /** 恢复自动眼神游移 */
    public void stopLook() {
        lookLocked = false;
        nextLookAt = 0;
    }

    /** 主动眨一下眼（感知层彩蛋用） */
    public void wink() {
        blinkStart = System.currentTimeMillis();
        postInvalidate();
    }

    private boolean inEmos(String e) {
        if (e == null) return false;
        for (String s : EMOS) if (s.equals(e)) return true;
        return false;
    }

    // ================= 表情参数 =================
    private float browY(String e) {
        if (e.equals("happy")) return -6f;
        if (e.equals("sad")) return 5f;
        if (e.equals("surprised")) return -13f;
        if (e.equals("angry")) return 2f;
        return 0f;
    }

    private float browRotL(String e) {
        if (e.equals("sad")) return -17f;
        if (e.equals("angry")) return 22f;
        if (e.equals("happy")) return -6f;
        return 0f;
    }

    private float browRotR(String e) {
        if (e.equals("sad")) return 17f;
        if (e.equals("angry")) return -22f;
        if (e.equals("happy")) return 6f;
        return 0f;
    }

    private float eyeScale(String e) {
        if (e.equals("surprised")) return 1.16f;
        if (e.equals("sad")) return 0.94f;
        if (e.equals("angry")) return 0.9f;
        return 1f;
    }

    private float blushAlpha(String e) {
        if (e.equals("happy")) return 1f;
        if (e.equals("sad")) return 0.22f;
        if (e.equals("surprised")) return 0.5f;
        if (e.equals("angry")) return 0.15f;
        return 0.6f;
    }

    private int moodColor(String e) {
        if (e.equals("happy")) return 0xFFFF8FB8;
        if (e.equals("sad")) return 0xFF6FB6FF;
        if (e.equals("surprised")) return 0xFFFFD97A;
        if (e.equals("angry")) return 0xFFFF6A5E;
        return 0xFF62E0C8;
    }

    // ================= 绘制 =================
    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        int w = getWidth(), hgt = getHeight();
        if (w <= 0 || hgt <= 0) return;
        long now = System.currentTimeMillis();
        String e = emotion;

        // 1) 全屏渐变：两端与 Activity 背景同色，中间亮起，衔接无痕
        bgP.setShader(new LinearGradient(0, 0, 0, hgt,
                new int[]{0xFF141022, 0xFF241B4A, 0xFF141022},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, hgt, bgP);

        float u = Math.min(w / DW, hgt / DH);
        cv.save();
        cv.translate(w / 2f - DW * u / 2f, hgt / 2f - DH * u / 2f);
        cv.scale(u, u);

        // 2) 氛围光晕 + 漂浮星点（不跟着身体摇摆）
        cv.drawCircle(200, 210, 250, haloP);
        drawStars(cv, now);

        // 3) 地面影子与光环
        cv.drawOval(new RectF(96, 424, 304, 448), shadowP);
        ringP.setAlpha((int) (110 + Math.abs(Math.sin(now / 1400d)) * 70));
        cv.drawOval(new RectF(84, 420, 316, 452), ringP);
        ringP.setAlpha(255);

        // 4) 角色整体：呼吸 / 摇摆 / 说话点头 / 表情弹跳
        float breathe = (float) Math.sin(now / 1200d);
        float sway = (float) Math.sin(now / 2700d) * 1.5f;
        float bob = (float) Math.sin(now / 900d) * 3.2f;
        float nod = talking ? (float) Math.sin(phase * 0.55d) * 2.2f : 0f;
        float pop = 0f;
        if (emoAt > 0 && now - emoAt < 260) {
            pop = (float) Math.sin((now - emoAt) / 260d * Math.PI) * 0.035f;
        }
        cv.save();
        cv.translate(200, 236);
        cv.rotate(sway);
        cv.scale(1f + breathe * 0.012f + pop, 1f - breathe * 0.012f + pop);
        cv.translate(-200, -236 + bob + nod);

        drawBody(cv, now, e);
        drawEar(cv, false);
        drawEar(cv, true);
        drawAhoge(cv, now);
        drawHead(cv, e, now);
        drawHair(cv);
        drawBrows(cv, e);
        drawEye(cv, 146, 206, false, e, now);
        drawEye(cv, 254, 206, true, e, now);
        drawNose(cv);
        drawBlush(cv, 108, 252, e);
        drawBlush(cv, 292, 252, e);
        drawMouth(cv, e, now);
        drawBadge(cv, now, e);

        cv.restore();

        // 5) 情绪特效（在最上层，不跟着缩放）
        drawEffects(cv, e, now);
        cv.restore();
    }

    // ---------- 背景星点 ----------
    private void drawStars(Canvas cv, long now) {
        float t = now / 1000f;
        for (float[] s : STARS) {
            float y = s[1] - ((t * s[3]) % 90f);
            float a = 0.35f + 0.45f * Math.abs((float) Math.sin(t * 1.3d + s[4]));
            starP.setAlpha((int) (a * 255));
            cv.drawCircle(s[0], y, s[2], starP);
            if (s[2] > 2.2f) {
                starP.setAlpha((int) (a * 120));
                cv.drawCircle(s[0], y, s[2] * 2.1f, starP);
            }
        }
        starP.setAlpha(255);
    }

    // ---------- 身体 / 围巾 / 小手 ----------
    private void drawBody(Canvas cv, long now, String e) {
        RectF b = new RectF(112, 330, 288, 438);
        cv.drawOval(b, bodyP);
        cv.drawOval(b, bodyEdgeP);
        // 两只小手
        cv.drawOval(new RectF(94, 356, 126, 392), handP);
        cv.drawOval(new RectF(274, 356, 306, 392), handP);
        // 围巾：一条带弧度的宽带 + 打结的小尾巴
        Path sc = new Path();
        sc.moveTo(126, 326);
        sc.quadTo(200, 352, 274, 326);
        sc.lineTo(278, 342);
        sc.quadTo(200, 370, 122, 342);
        sc.close();
        cv.drawPath(sc, scarfP);
        Path tail = new Path();
        tail.moveTo(262, 340);
        tail.quadTo(286, 350, 280, 378);
        tail.quadTo(264, 368, 252, 348);
        tail.close();
        cv.drawPath(tail, scarfP);
        scarfHiP.setAlpha(120);
        cv.drawPath(sc, scarfHiP);
        scarfHiP.setAlpha(255);
    }

    // ---------- 心情徽章（胸口会发光的心） ----------
    private void drawBadge(Canvas cv, long now, String e) {
        float pulse = 0.5f + 0.5f * Math.abs((float) Math.sin(now / 620d));
        badgeP.setColor(moodColor(e));
        badgeP.setAlpha((int) (170 + pulse * 85));
        Path p = heartPath(new Path(), 200, 390, 13f);
        // 外圈柔光
        badgeP.setAlpha((int) (40 + pulse * 40));
        cv.drawPath(heartPath(new Path(), 200, 390, 20f), badgeP);
        badgeP.setAlpha(235);
        cv.drawPath(p, badgeP);
        cv.drawCircle(195, 384, 3.2f, badgeHiP);
        badgeP.setAlpha(255);
    }

    // ---------- 猫耳（右耳用镜像） ----------
    private void drawEar(Canvas cv, boolean right) {
        cv.save();
        if (right) { cv.translate(DW, 0); cv.scale(-1, 1); }
        Path outer = new Path();
        outer.moveTo(88, 132);
        outer.quadTo(72, 58, 114, 48);
        outer.quadTo(150, 58, 158, 116);
        outer.close();
        cv.drawPath(outer, earP);
        cv.drawPath(outer, earEdgeP);
        Path inner = new Path();
        inner.moveTo(100, 118);
        inner.quadTo(90, 72, 114, 66);
        inner.quadTo(136, 74, 142, 110);
        inner.close();
        cv.drawPath(inner, earInnerP);
        // 内耳高光
        hiP.setAlpha(90);
        cv.drawCircle(112, 86, 7, hiP);
        hiP.setAlpha(255);
        cv.restore();
    }

    // ---------- 呆毛 ----------
    private void drawAhoge(Canvas cv, long now) {
        float wob = (float) Math.sin(now / 700d) * 5f;
        Path p = new Path();
        p.moveTo(198, 100);
        p.cubicTo(190 + wob, 78, 214 + wob, 74, 206 + wob, 56);
        cv.drawPath(p, ahogeP);
        cv.drawCircle(206 + wob, 54, 4.5f, hiP);
        Path q = new Path();
        q.moveTo(204, 98);
        q.cubicTo(216, 86, 224 - wob, 88, 230 - wob, 76);
        ahogeP.setAlpha(180);
        cv.drawPath(q, ahogeP);
        ahogeP.setAlpha(255);
    }

    // ---------- 头部 ----------
    private void drawHead(Canvas cv, String e, long now) {
        Path head = headPath();
        cv.drawPath(head, headP);
        cv.drawPath(head, headEdgeP);
        cv.drawPath(head, headShineP);
        cv.drawPath(head, headShadeP);
        // 额头发光小印记（四角星）
        float pulse = 0.55f + 0.45f * Math.abs((float) Math.sin(now / 800d));
        markP.setColor(moodColor(e));
        markP.setAlpha((int) (150 + pulse * 105));
        cv.drawPath(starPath(new Path(), 200, 142, 10f, 2.8f), markP);
        markP.setAlpha(255);
    }

    private Path headPath() {
        Path p = new Path();
        p.moveTo(200, 96);
        p.cubicTo(282, 96, 326, 142, 326, 208);
        p.cubicTo(326, 272, 274, 316, 200, 316);
        p.cubicTo(126, 316, 74, 272, 74, 208);
        p.cubicTo(74, 142, 118, 96, 200, 96);
        p.close();
        return p;
    }

    // ---------- 刘海（三个圆润波浪） ----------
    private void drawHair(Canvas cv) {
        Path p = new Path();
        p.moveTo(112, 132);
        p.cubicTo(120, 96, 168, 88, 200, 92);
        p.cubicTo(232, 88, 280, 96, 288, 132);
        p.cubicTo(270, 112, 246, 126, 232, 116);
        p.cubicTo(220, 108, 210, 124, 200, 118);
        p.cubicTo(188, 124, 180, 108, 168, 116);
        p.cubicTo(152, 126, 130, 112, 112, 132);
        p.close();
        cv.drawPath(p, hairP);
        cv.drawPath(p, hairEdgeP);
        hairEdgeP.setAlpha(70);
        cv.drawLine(132, 112, 168, 104, hairEdgeP);
        cv.drawLine(232, 104, 268, 112, hairEdgeP);
        hairEdgeP.setAlpha(255);
    }

    // ---------- 眉毛 ----------
    private void drawBrows(Canvas cv, String e) {
        float by = 158 + browY(e);
        drawBrow(cv, 146, by, browRotL(e));
        drawBrow(cv, 254, by, browRotR(e));
    }

    private void drawBrow(Canvas cv, float x, float y, float rot) {
        cv.save();
        cv.translate(x, y);
        cv.rotate(rot);
        Path p = new Path();
        p.moveTo(-27, 2);
        p.quadTo(0, -10, 27, 2);
        cv.drawPath(p, browP);
        cv.restore();
    }

    // ---------- 大眼睛 ----------
    private void drawEye(Canvas cv, float ex, float ey, boolean right, String e, long now) {
        // 眨眼 0->1->0 平滑过渡：纵向压扁 + 闭眼月牙弧
        float blink = 0f;
        if (blinkStart > 0) {
            long d = now - blinkStart;
            if (d < BLINK_MS) blink = (float) Math.sin(d / (double) BLINK_MS * Math.PI);
        }
        float openF = 1f - blink * 0.94f;
        boolean happyEye = e.equals("happy") && blink < 0.35f;
        boolean closed = blink > 0.72f;

        if (happyEye || closed) {
            Path arc = new Path();
            float lift = happyEye ? 32f : 20f;
            arc.moveTo(ex - 31, ey + 6);
            arc.quadTo(ex, ey - lift, ex + 31, ey + 6);
            cv.drawPath(arc, lashP);
            float s = right ? 1f : -1f;
            cv.drawLine(ex + s * 30, ey + 3, ex + s * 38, ey - 6, lashP);
            return;
        }

        float es = eyeScale(e);
        cv.save();
        cv.translate(ex, ey);
        cv.scale(es, es * openF);
        cv.translate(-ex, -ey);

        // 眼窝阴影 + 眼白
        cv.drawOval(new RectF(ex - 38, ey - 44, ex + 38, ey + 44), socketP);
        RectF white = new RectF(ex - 33, ey - 39, ex + 33, ey + 39);
        cv.drawOval(white, eyeWhiteP);
        cv.drawOval(white, eyeEdgeP);

        // 多层虹膜：径向渐变 + 纹理环 + 瞳孔
        float ix = ex + lookX * 0.6f;
        float iy = ey + lookY * 0.55f + (e.equals("sad") ? 4f : 0f);
        float ir = e.equals("surprised") ? 19f : 22f;
        irisP.setShader(new RadialGradient(ix, iy - 4, ir,
                new int[]{0xFFD9C8FF, 0xFF8D6BEE, 0xFF3B2277},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(ix, iy, ir, irisP);
        cv.drawCircle(ix, iy, ir * 0.74f, irisMidP);
        cv.drawCircle(ix, iy, ir * 0.42f, pupilP);

        // 上眼睑投影：柔和的深色粗弧，压住虹膜上沿
        Path lidArc = new Path();
        lidArc.moveTo(ex - 31, ey - 4);
        lidArc.quadTo(ex, ey - 42, ex + 31, ey - 4);
        cv.drawPath(lidArc, lidShadeP);

        // 高光画在投影之上，才够亮
        cv.drawCircle(ix - 8, iy - 10, 7.6f, hiP);
        cv.drawCircle(ix + 9, iy + 9, 3.6f, hi2P);
        cv.drawCircle(ix + 3, iy - 15, 2.2f, hi2P);
        Path refl = new Path();
        refl.moveTo(ix - 15, iy + 15);
        refl.quadTo(ix, iy + 24, ix + 15, iy + 13);
        cv.drawPath(refl, reflP);

        // 上眼睑粗线 + 外侧睫毛
        Path upper = new Path();
        upper.moveTo(ex - 34, ey - 9);
        upper.quadTo(ex, ey - 47, ex + 34, ey - 9);
        cv.drawPath(upper, lashP);
        float s = right ? 1f : -1f;
        cv.drawLine(ex + s * 27, ey - 28, ex + s * 36, ey - 40, lashP);
        cv.drawLine(ex + s * 34, ey - 12, ex + s * 44, ey - 20, lashP);

        cv.restore();
    }

    // ---------- 鼻子 ----------
    private void drawNose(Canvas cv) {
        Path p = new Path();
        p.moveTo(191, 240);
        p.quadTo(200, 233, 209, 240);
        p.quadTo(200, 252, 191, 240);
        p.close();
        cv.drawPath(p, noseP);
        cv.drawCircle(197, 240, 2.2f, noseHiP);
    }

    // ---------- 腮红 ----------
    private void drawBlush(Canvas cv, float x, float y, String e) {
        float a = blushAlpha(e);
        blushP.setShader(new RadialGradient(x, y, 27,
                new int[]{0xFFFF8FB8, 0x66FF8FB8, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        blushP.setAlpha((int) (a * 255));
        cv.drawCircle(x, y, 27, blushP);
        blushP.setAlpha(255);
        blushLnP.setAlpha((int) (a * 150));
        cv.drawLine(x - 12, y - 3, x - 6, y + 3, blushLnP);
        cv.drawLine(x - 1, y - 5, x + 5, y + 1, blushLnP);
        cv.drawLine(x + 9, y - 4, x + 14, y + 1, blushLnP);
        blushLnP.setAlpha(255);
    }

    // ---------- 嘴巴 ----------
    private void drawMouth(Canvas cv, String e, long now) {
        if (talking) {
            float s = 0.42f + Math.abs((float) Math.sin(phase)) * 0.72f;
            cv.save();
            cv.translate(200, 272);
            cv.scale(1f, s);
            cv.translate(-200, -272);
            drawOpenMouth(cv);
            cv.restore();
            return;
        }
        if (e.equals("happy")) {
            cv.save();
            cv.translate(200, 272);
            cv.scale(1.06f, 1.12f);
            cv.translate(-200, -272);
            drawOpenMouth(cv);
            cv.restore();
        } else if (e.equals("surprised")) {
            RectF o = new RectF(185, 254, 215, 288);
            cv.drawOval(o, mouthP);
            cv.drawOval(o, mouthEdP);
            cv.drawCircle(206, 263, 3f, hi2P);
        } else if (e.equals("sad")) {
            Path p = new Path();
            p.moveTo(176, 282);
            p.quadTo(200, 260, 224, 282);
            cv.drawPath(p, mouthEdP);
        } else if (e.equals("angry")) {
            Path p = new Path();
            p.moveTo(168, 276);
            p.quadTo(184, 266, 200, 276);
            p.quadTo(216, 286, 232, 276);
            cv.drawPath(p, mouthEdP);
            // 一颗小虎牙
            Path f = new Path();
            f.moveTo(176, 276); f.lineTo(182, 276); f.lineTo(179, 284); f.close();
            cv.drawPath(f, toothP);
        } else {
            // 温柔微笑 + 酒窝
            Path p = new Path();
            p.moveTo(168, 264);
            p.quadTo(200, 290, 232, 264);
            cv.drawPath(p, mouthEdP);
            cv.drawCircle(166, 263, 2.6f, mouthP);
            cv.drawCircle(234, 263, 2.6f, mouthP);
            // 下唇一点高光
            mouthEdP.setAlpha(90);
            Path hl = new Path();
            hl.moveTo(184, 284);
            hl.quadTo(200, 290, 216, 284);
            cv.drawPath(hl, mouthEdP);
            mouthEdP.setAlpha(255);
        }
    }

    /** 张开的嘴：口腔 + 舌头 + 上排小白牙 */
    private void drawOpenMouth(Canvas cv) {
        Path p = new Path();
        p.moveTo(166, 258);
        p.quadTo(200, 252, 234, 258);
        p.quadTo(231, 296, 200, 300);
        p.quadTo(169, 296, 166, 258);
        p.close();
        cv.drawPath(p, mouthP);
        // 舌头
        cv.drawOval(new RectF(184, 282, 216, 298), tongueP);
        // 上排牙齿（中间一道浅浅的门牙缝）
        cv.drawRoundRect(new RectF(172, 257, 228, 268), 5f, 5f, toothP);
        mouthEdP.setStrokeWidth(2f);
        cv.drawLine(200, 259, 200, 267, mouthEdP);
        mouthEdP.setStrokeWidth(5f);
        cv.drawPath(p, mouthEdP);
    }

    // ---------- 情绪特效 ----------
    private void drawEffects(Canvas cv, String e, long now) {
        fxP.setColor(moodColor(e));
        float t = now / 1000f;
        for (int i = 0; i < FX.length; i++) {
            float[] f = FX[i];
            float rise = (t * 22f + f[3] * 33f) % 110f;
            float y = f[1] - rise;
            float a = (float) Math.sin((rise / 110f) * Math.PI);
            if (a <= 0.02f) continue;
            fxP.setAlpha((int) (a * 210));
            float x = f[0] + (float) Math.sin(t * 1.6d + f[3]) * 6f;
            float s = f[2];
            if (e.equals("happy")) {
                cv.drawPath(heartPath(new Path(), x, y, s * 0.75f), fxP);
            } else if (e.equals("sad")) {
                cv.drawPath(dropPath(new Path(), x, y, s * 0.85f), fxP);
            } else if (e.equals("angry")) {
                cv.drawPath(flamePath(new Path(), x, y, s), fxP);
            } else {
                cv.drawPath(starPath(new Path(), x, y, s, s * 0.24f), fxP);
            }
        }
        fxP.setAlpha(255);
        // 生气时眉间两道小皱褶
        if (e.equals("angry")) {
            browP.setStrokeWidth(3.5f);
            browP.setAlpha(180);
            cv.drawLine(190, 150, 182, 166, browP);
            cv.drawLine(210, 150, 218, 166, browP);
            browP.setStrokeWidth(7f);
            browP.setAlpha(255);
        }
        // 惊讶时头顶两侧的小闪光
        if (e.equals("surprised")) {
            fxP.setColor(0xFFFFD97A);
            fxP.setAlpha((int) (150 + Math.abs(Math.sin(now / 300d)) * 105));
            cv.drawPath(starPath(new Path(), 92, 104, 13f, 3f), fxP);
            cv.drawPath(starPath(new Path(), 308, 104, 13f, 3f), fxP);
            fxP.setAlpha(255);
        }
    }

    // ================= 形状工具 =================
    private Path starPath(Path p, float cx, float cy, float r, float thin) {
        p.reset();
        p.moveTo(cx, cy - r);
        p.quadTo(cx + thin, cy - thin, cx + r, cy);
        p.quadTo(cx + thin, cy + thin, cx, cy + r);
        p.quadTo(cx - thin, cy + thin, cx - r, cy);
        p.quadTo(cx - thin, cy - thin, cx, cy - r);
        p.close();
        return p;
    }

    private Path heartPath(Path p, float cx, float cy, float s) {
        p.reset();
        p.moveTo(cx, cy + s);
        p.cubicTo(cx - s * 1.35f, cy - s * 0.15f, cx - s * 0.95f, cy - s * 1.15f, cx, cy - s * 0.45f);
        p.cubicTo(cx + s * 0.95f, cy - s * 1.15f, cx + s * 1.35f, cy - s * 0.15f, cx, cy + s);
        p.close();
        return p;
    }

    private Path dropPath(Path p, float cx, float cy, float r) {
        p.reset();
        p.moveTo(cx, cy - r);
        p.quadTo(cx + r * 0.85f, cy + r * 0.1f, cx, cy + r);
        p.quadTo(cx - r * 0.85f, cy + r * 0.1f, cx, cy - r);
        p.close();
        return p;
    }

    private Path flamePath(Path p, float cx, float cy, float s) {
        p.reset();
        p.moveTo(cx, cy - s);
        p.quadTo(cx + s * 0.9f, cy - s * 0.1f, cx + s * 0.35f, cy + s * 0.55f);
        p.quadTo(cx, cy + s, cx - s * 0.35f, cy + s * 0.55f);
        p.quadTo(cx - s * 0.9f, cy - s * 0.1f, cx, cy - s);
        p.close();
        return p;
    }
}
