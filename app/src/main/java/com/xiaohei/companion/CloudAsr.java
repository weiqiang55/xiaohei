package com.xiaohei.companion;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;

/**
 * 云端语音识别（百度短语音识别）：完全不依赖手机系统自带的语音引擎。
 * 自己用 AudioRecord 采集 16k PCM，做静音检测分段，打包 WAV 发给百度识别。
 */
public class CloudAsr {

    public interface Callback {
        void onText(String text);   // 识别出的文字（后台线程回调）
        void onError(String msg);   // 出错信息（后台线程回调）
        void onInfo(String msg);    // 过程提示：开始听/没听清等（后台线程回调）
    }

    private static final int RATE = 16000;
    private static final int CHUNK = 1600;          // 每块 100ms
    private static final int PRE_CHUNKS = 5;        // 预录 0.5s，防丢字头
    private static final int SILENCE_CHUNKS = 20;   // 静音 2.0s 判定说完（防止说话中途停顿被抢话）
    private static final int MAX_CHUNKS = 300;      // 单段最长 30s（百度短语音上限60s内）
    private static final int CAL_CHUNKS = 20;       // 启动后前 2 秒校准环境底噪

    private static Thread thread;
    private static volatile boolean running = false;
    private static volatile boolean pttMode = false;
    private static volatile boolean pttStop = false;

    public static boolean configured(Context c) {
        return !LlmClient.prefs(c).getString("baidu_key", "").isEmpty()
                && !LlmClient.prefs(c).getString("baidu_secret", "").isEmpty();
    }

    // ================= 百度鉴权 =================
    private static String token(Context c) throws Exception {
        JSONObject cache = tokenCache(c);
        long now = System.currentTimeMillis();
        if (cache != null && cache.optLong("exp", 0) > now + 60000) {
            return cache.optString("token");
        }
        String key = LlmClient.prefs(c).getString("baidu_key", "");
        String secret = LlmClient.prefs(c).getString("baidu_secret", "");
        String url = "https://aip.baidubce.com/oauth/2.0/token?grant_type=client_credentials"
                + "&client_id=" + key + "&client_secret=" + secret;
        String resp = httpGet(url);
        JSONObject o = new JSONObject(resp);
        String tk = o.optString("access_token", "");
        if (tk.isEmpty()) throw new Exception("获取语音令牌失败，检查百度 Key：" + resp);
        JSONObject n = new JSONObject();
        n.put("token", tk);
        n.put("exp", now + o.optLong("expires_in", 2592000) * 1000L);
        LlmClient.prefs(c).edit().putString("baidu_token_cache", n.toString()).apply();
        return tk;
    }

    private static JSONObject tokenCache(Context c) {
        try {
            String s = LlmClient.prefs(c).getString("baidu_token_cache", "");
            if (s.isEmpty()) return null;
            return new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    // ================= 识别 =================
    /** pcm：16k 采样率、单声道、16bit 原始音频 */
    public static String recognize(Context c, byte[] pcm) throws Exception {
        JSONObject body = new JSONObject();
        body.put("format", "pcm");
        body.put("rate", RATE);
        body.put("channel", 1);
        body.put("len", pcm.length);
        body.put("speech", Base64.encodeToString(pcm, Base64.NO_WRAP));
        body.put("token", token(c));
        body.put("cuid", "xiaohei-" + android.os.Build.MODEL);
        body.put("dev_pid", 1537); // 中文普通话（带标点）
        String resp = httpPostJson("https://vop.baidu.com/server_api", body.toString());
        JSONObject o = new JSONObject(resp);
        if (o.optInt("err_no", 0) != 0) throw new Exception(errMsg(o.optInt("err_no"), resp));
        JSONArray r = o.optJSONArray("result");
        if (r == null || r.length() == 0) return "";
        return r.optString(0, "").trim();
    }

    private static String errMsg(int no, String raw) {
        switch (no) {
            case 3300:
                // 参数错误也可能因未领取资源/无权限，附上原始返回便于确诊
                return "百度参数错误(3300)：" + raw;
            case 3301: return "音频质量差，没听清(3301)";
            case 3302: return "百度鉴权失败，检查 API Key / Secret Key(3302)";
            case 3303: return "百度服务器繁忙(3303)，稍后再试";
            case 3304: return "超出限额或服务未开通(3304)：请到百度控制台确认已领取『短语音识别』免费资源";
            case 3305: return "音频太长(3305)";
            default: return "百度语音错误" + no + "：" + raw;
        }
    }

    // ================= HTTP 工具 =================
    private static String httpGet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        return readAll(conn);
    }

    private static String httpPostJson(String url, String json) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setDoOutput(true);
        OutputStream os = conn.getOutputStream();
        os.write(json.getBytes(StandardCharsets.UTF_8));
        os.close();
        return readAll(conn);
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        InputStream in = conn.getResponseCode() < 400
                ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while (in != null && (n = in.read(buf)) > 0) bos.write(buf, 0, n);
        if (in != null) in.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    // ================= WAV 打包 =================
    private static byte[] pcmToWav(byte[] pcm, int rate) {
        ByteArrayOutputStream w = new ByteArrayOutputStream(44 + pcm.length);
        try {
            w.write("RIFF".getBytes("US-ASCII"));
            w.write(le32(36 + pcm.length));
            w.write("WAVE".getBytes("US-ASCII"));
            w.write("fmt ".getBytes("US-ASCII"));
            w.write(le32(16));
            w.write(le16(1));            // PCM
            w.write(le16(1));            // 单声道
            w.write(le32(rate));
            w.write(le32(rate * 2));     // 字节率
            w.write(le16(2));            // 块对齐
            w.write(le16(16));           // 位深
            w.write("data".getBytes("US-ASCII"));
            w.write(le32(pcm.length));
            w.write(pcm);
        } catch (Exception ignored) { }
        return w.toByteArray();
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static byte[] le16(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8)};
    }

    // ================= 采集线程 =================
    /** 按住说话：采集直到 stopPtt() 被调用 */
    public static synchronized void startPtt(Context c, Callback cb) {
        begin(c, cb, true);
    }

    public static void stopPtt() {
        pttStop = true;
    }

    /** 免按键：持续监听，说话自动分段识别 */
    public static synchronized void startLoop(Context c, Callback cb) {
        begin(c, cb, false);
    }

    public static void stopLoop() {
        running = false;
    }

    private static void begin(Context c, final Callback cb, final boolean ptt) {
        stopLoop();
        pttMode = ptt;
        pttStop = false;
        running = true;
        final Context app = c.getApplicationContext();
        thread = new Thread(new Runnable() {
            @Override public void run() { capture(app, cb); }
        }, "xiaohei-asr");
        thread.start();
    }

    private static void capture(Context c, final Callback cb) {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = null;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, RATE * 4));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                cb.onError("麦克风初始化失败（检查权限）");
                return;
            }
            rec.startRecording();
            if (pttMode) capturePtt(rec, c, cb);
            else captureLoop(rec, c, cb);
        } catch (Exception e) {
            cb.onError("语音采集出错：" + e.getMessage());
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) { }
                rec.release();
            }
        }
    }

    /** 按住说话：全部录下来，松手后整段识别 */
    private static void capturePtt(AudioRecord rec, Context c, Callback cb) {
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        byte[] buf = new byte[CHUNK * 2];
        while (running && !pttStop) {
            int n = rec.read(buf, 0, buf.length);
            if (n > 0) pcm.write(buf, 0, n);
        }
        byte[] data = pcm.toByteArray();
        if (data.length < RATE) {
            cb.onError("太短了，再说一遍");
            return;
        }
        try {
            String text = recognize(c, data);
            if (text.isEmpty()) cb.onError("没听清你说的话");
            else cb.onText(text);
        } catch (Exception e) {
            cb.onError(e.getMessage());
        }
    }

    /** 免按键：自适应底噪 VAD，说话自动分段识别，每段回调一次 */
    private static void captureLoop(AudioRecord rec, Context c, Callback cb) {
        ArrayDeque<byte[]> pre = new ArrayDeque<>();
        ByteArrayOutputStream seg = new ByteArrayOutputStream();
        boolean inSpeech = false;
        int silence = 0, spoken = 0;
        byte[] buf = new byte[CHUNK * 2];

        // 自适应底噪：启动后先采约 2 秒环境音做基准，之后静音期间缓慢跟踪
        double noise = 300;
        int cal = 0;
        while (running) {
            int n = rec.read(buf, 0, buf.length);
            if (n <= 0) continue;
            double rms = rmsOf(buf, n);

            if (cal < CAL_CHUNKS) {          // 校准期：只记录环境音，不触发
                noise = (noise * cal + rms) / (cal + 1);
                cal++;
                continue;
            }

            // 阈值 = 底噪的 3 倍，但至少 600：兼顾安静与嘈杂环境
            double threshold = Math.max(600, noise * 3.0);

            if (!inSpeech) {
                noise = noise * 0.98 + rms * 0.02;   // 静音时缓慢跟踪底噪
                pre.addLast(buf.clone());
                if (pre.size() > PRE_CHUNKS) pre.removeFirst();
                if (rms > threshold) {
                    inSpeech = true;
                    silence = 0;
                    spoken = 0;
                    seg.reset();
                    for (byte[] b : pre) seg.write(b, 0, b.length);
                    pre.clear();
                    cb.onInfo("正在听你说…");
                }
            } else {
                seg.write(buf, 0, n);
                spoken++;
                if (rms > threshold * 0.8) silence = 0; else silence++;
                if (silence >= SILENCE_CHUNKS || spoken >= MAX_CHUNKS) {
                    inSpeech = false;
                    byte[] data = seg.toByteArray();
                    seg.reset();
                    if (data.length >= RATE) {   // 至少 1 秒才值得识别
                        try {
                            String text = recognize(c, data);
                            if (!text.isEmpty()) cb.onText(text);
                            else cb.onInfo("（没听清，再大声一点）");
                        } catch (Exception e) {
                            cb.onError(e.getMessage());
                            try { Thread.sleep(2000); } catch (InterruptedException ie) { }
                        }
                    }
                }
            }
        }
    }

    /** 计算 16bit PCM 的 RMS 音量 */
    private static double rmsOf(byte[] buf, int n) {
        long sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            short v = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
            sum += (long) v * v;
        }
        return Math.sqrt(sum / Math.max(1, n / 2.0));
    }
}
