package com.xiaohei.companion;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements RecognitionListener, TextToSpeech.OnInitListener {

    private FaceView face;
    private Perception perception;
    private volatile boolean faceSeen = false;
    private TextView subtitle, growText, statusText;
    private Button micBtn, handsBtn;
    private LinearLayout controlsRow, inputRow, topBar;

    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    private volatile boolean handsFree = false;
    private volatile boolean busy = false;
    private volatile boolean speaking = false;
    private volatile boolean pttActive = false;
    private long playEndAt = 0;
    private long activeUntil = 0;
    private String lastErr = "";    // 最近一次语音识别错误（留在状态栏）
    private String lastHeard = "";  // 最近一次听到的话
    private volatile boolean cloudPtt = false;  // 云端按住说话进行中

    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 云端语音识别回调（后台线程回调，切回主线程处理） */
    private final CloudAsr.Callback asrCallback = new CloudAsr.Callback() {
        @Override public void onText(final String text) {
            ui.post(new Runnable() { @Override public void run() {
                // 回声抑制：自己正在说话或刚说完 600ms 内，忽略听到的话
                if (speaking || System.currentTimeMillis() - playEndAt < 600) return;
                lastHeard = text;
                lastErr = "";
                if (cloudPtt) { cloudPtt = false; chat(text); return; }
                handleHands(text);
            }});
        }
        @Override public void onError(final String msg) {
            lastErr = msg;
            ui.post(new Runnable() { @Override public void run() {
                if (cloudPtt) cloudPtt = false;
                status(msg);
            }});
        }
        @Override public void onInfo(final String msg) {
            ui.post(new Runnable() { @Override public void run() { status(msg); }});
        }
    };
    private static final String[] WAKE = {"小黑", "小嘿", "小嗨", "小海"};
    /** 免按键对话窗口：唤醒后 30 秒内不用再喊名字，每说一句自动续期 */
    private static final long ACTIVE_MS = 30000;
    private static final int REQ_MIC = 1;
    private static final int REQ_CAMERA_SENSORS = 2;

    /** 云端识别可用时，禁用系统语音引擎（荣耀/EMUI 引擎会"装死"并抢占麦克风） */
    private boolean useCloud() {
        return CloudAsr.configured(this);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        buildUi();
        tts = new TextToSpeech(this, this);
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(this);
        refreshGrow();
        if (LlmClient.key(this).isEmpty()) showSettings();
        checkSpeech();
        initPerception();
    }

    /** 阶段1·感知：看不到人时只留眼神游移，看到人会看向对方；摇一摇眨眼；天黑道晚安 */
    private void initPerception() {
        perception = new Perception(this, new Perception.Listener() {
            @Override public void onFace(boolean present, final float nx, final float ny) {
                if (present) {
                    if (!faceSeen && !busy && !speaking) {
                        face.setEmotion("happy");   // 看到人：开心一下
                    }
                    faceSeen = true;
                    face.lookAt(nx, ny);            // 眼睛看向人脸
                } else {
                    if (faceSeen) face.stopLook();  // 人走开：恢复游移
                    faceSeen = false;
                }
            }
            @Override public void onShake() {
                ui.post(() -> {
                    if (busy || speaking) return;
                    face.wink();
                    face.setEmotion("surprised");
                    speakLocal("哎哟，别摇我啦～");
                });
            }
            @Override public void onLight(boolean dark) {
                ui.post(() -> {
                    if (busy || speaking) return;
                    face.wink();
                    if (dark) { face.setEmotion("sad"); speakLocal("天黑啦，记得开灯哦"); }
                    else { face.setEmotion("happy"); speakLocal("天亮啦，早上好～"); }
                });
            }
            @Override public void onError(final String msg) {
                ui.post(() -> perceptionNote(msg));
            }
        });
        // 摄像头与传感器权限：一次性申请；拒绝也能用传感器（摇一摇/光线）
        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_SENSORS);
        } else {
            perception.start();
        }
    }

    /** 感知提示：显示在状态栏，2 秒后回到默认文案（不打断正常语音状态） */
    private void perceptionNote(String msg) {
        if (msg == null || msg.isEmpty()) return;
        statusText.setText("👁 " + msg);
        ui.postDelayed(() -> {
            if (!busy && !speaking) status("");
        }, 2200);
    }

    /** 感知层的固定台词：直接念，不走大模型，省流量也不打断对话链 */
    private void speakLocal(String text) {
        subtitle.setText(text);
        status("");
        if (ttsReady) {
            speaking = true;
            face.setTalking(true);
            Bundle params = new Bundle();
            params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "perc");
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "perc");
        } else {
            ui.postDelayed(() -> subtitle.setText(""), 2200);
        }
    }

    /** 语音自检：云端识别是否就绪 + 本机识别服务 + 麦克风权限 */
    private void checkSpeech() {
        if (CloudAsr.configured(this)) {
            status("云端语音识别已就绪（百度），可以喊\"小黑\"了");
            ui.postDelayed(() -> status(""), 3000);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status("⚠ 本机没有语音识别服务。请在 ⚙ 设置里填百度语音 Key 启用云端识别");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            status("请先允许麦克风权限，语音功能才会生效");
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_MIC) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                status("麦克风权限已允许，可以喊\"小黑\"了");
            } else {
                status("⚠ 未允许麦克风：请到 系统设置→应用管理→小黑→权限 里开启");
            }
        } else if (code == REQ_CAMERA_SENSORS) {
            boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            // 传感器不需要该权限，无论如何都启动（只是没摄像头时看不到人）
            if (perception != null) perception.start();
            status(ok ? "眼睛已就绪，我能看见你啦" : "未允许摄像头：摇一摇/光线仍可用，看人需在权限里开摄像头");
            ui.postDelayed(() -> { if (!busy && !speaking) status(""); }, 2600);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (perception != null && checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            perception.start();
        }
    }

    @Override
    protected void onPause() {
        if (perception != null) perception.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (perception != null) perception.stop();
        CloudAsr.stopLoop();
        if (sr != null) sr.destroy();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }

    // ================= 界面 =================
    private TextView tv(String color, float sp) {
        TextView t = new TextView(this);
        t.setTextColor(android.graphics.Color.parseColor(color));
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(2), dp(8), dp(2));
        return t;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(android.graphics.Color.parseColor("#141022"));
        root.setPadding(dp(10), dp(8), dp(10), dp(12));
        setContentView(root,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- 顶栏：标题居左，⚙ 设置在右上角 ----
        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("#CFC8FF", 15);
        title.setGravity(Gravity.LEFT);
        title.setText("🤖 小黑 · 桌面伙伴");
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tp);
        topBar.addView(title);
        Button gear = new Button(this);
        gear.setText("⚙");
        gear.setTextSize(16);
        gear.setTextColor(0xFFCFC8FF);
        gear.getBackground().setTint(android.graphics.Color.parseColor("#241D3F"));
        gear.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gear.setLayoutParams(gp);
        gear.setOnClickListener(v -> showSettings());
        topBar.addView(gear);
        root.addView(topBar);

        // ---- 脸（占满中间全部空间） ----
        face = new FaceView(this);
        root.addView(face, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- 字幕与状态（居中，贴在脸下方） ----
        subtitle = tv("#E8E3FF", 17);
        growText = tv("#8A80B8", 12);
        statusText = tv("#6E63A8", 11);
        root.addView(subtitle);
        root.addView(growText);
        root.addView(statusText);

        // ---- 按键区（免按键模式下整体隐藏） ----
        controlsRow = new LinearLayout(this);
        controlsRow.setGravity(Gravity.CENTER);
        controlsRow.setPadding(0, dp(10), 0, 0);
        controlsRow.addView(micBtn());
        controlsRow.addView(handsBtn());
        root.addView(controlsRow);

        // ---- 打字输入行 ----
        inputRow = new LinearLayout(this);
        inputRow.setPadding(0, dp(8), 0, 0);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText textIn = new EditText(this);
        textIn.setHint("也可以打字…");
        textIn.setTextSize(14);
        textIn.setTextColor(0xFFCFC8FF);
        textIn.getBackground().setTint(android.graphics.Color.parseColor("#463A7D"));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textIn.setLayoutParams(inLp);
        Button sendBtn = new Button(this);
        sendBtn.setText("发送");
        sendBtn.setTextSize(13);
        sendBtn.setTextColor(0xFFFFFFFF);
        sendBtn.getBackground().setTint(android.graphics.Color.parseColor("#6C5CE7"));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sendLp.setMarginStart(dp(8));
        sendBtn.setLayoutParams(sendLp);
        sendBtn.setOnClickListener(v -> {
            String t = textIn.getText().toString().trim();
            if (!t.isEmpty()) { textIn.setText(""); chat(t); }
        });
        inputRow.addView(textIn);
        inputRow.addView(sendBtn);
        root.addView(inputRow);

        statusText.setText("按住 🎤 说话，或开启免按键模式 · v9");
    }

    /** 免按键模式切换界面：只留脸和状态，隐藏麦克风/输入框 */
    private void applyImmersive(boolean immersive) {
        int vis = immersive ? View.GONE : View.VISIBLE;
        controlsRow.setVisibility(vis);
        inputRow.setVisibility(vis);
        topBar.setVisibility(View.VISIBLE);
    }

    private Button micBtn() {
        micBtn = new Button(this);
        micBtn.setText("🎤");
        micBtn.setTextSize(30);
        micBtn.setTextColor(0xFFFFFFFF);
        micBtn.getBackground().setTint(android.graphics.Color.parseColor("#2A2350"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(96));
        lp.setMarginEnd(dp(12));
        micBtn.setLayoutParams(lp);
        micBtn.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                if (handsFree) { toast("免按键模式开启中，先关闭再按键"); return true; }
                if (CloudAsr.configured(this)) {
                    cloudPtt = true;
                    face.setEmotion("surprised");
                    status("正在听…说完松手");
                    CloudAsr.startPtt(this, asrCallback);
                } else {
                    startPtt();
                }
                return true;
            }
            if (ev.getAction() == MotionEvent.ACTION_UP
                    || ev.getAction() == MotionEvent.ACTION_CANCEL) {
                if (pttActive) { pttActive = false; sr.stopListening(); return true; }
                if (cloudPtt) {
                    status("识别中…");
                    CloudAsr.stopPtt();
                }
                return true;
            }
            return false;
        });
        return micBtn;
    }

    private Button handsBtn() {
        handsBtn = new Button(this);
        handsBtn.setText("开启免按键模式（喊小黑）");
        handsBtn.setTextSize(12);
        handsBtn.setTextColor(0xFFCFC8FF);
        handsBtn.getBackground().setTint(android.graphics.Color.parseColor("#241D3F"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(8));
        handsBtn.setLayoutParams(lp);
        handsBtn.setOnClickListener(v -> {
            handsFree = !handsFree;
            handsBtn.setText(handsFree ? "关闭免按键模式"
                    : "开启免按键模式（喊小黑）");
            handsBtn.getBackground().setTint(android.graphics.Color.parseColor(
                    handsFree ? "#6C5CE7" : "#241D3F"));
            applyImmersive(handsFree);
            if (handsFree) {
                if (CloudAsr.configured(this)) {
                    status("聆听中…喊\"小黑\"唤醒我（云端识别）");
                    CloudAsr.startLoop(this, asrCallback);
                } else {
                    startListening("聆听中…喊\"小黑\"唤醒我");
                }
            } else {
                if (CloudAsr.configured(this)) CloudAsr.stopLoop();
                sr.cancel();
                statusText.setText("按住 🎤 说话，或开启免按键模式");
            }
        });
        return handsBtn;
    }

    // ================= 设置（只填密钥，网址/模型已固化） =================
    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), 0);

        TextView t1 = tv("#FFCF7D", 13);
        t1.setGravity(Gravity.LEFT);
        t1.setText("① 大模型密钥（智谱 glm-4-flash，免费）");
        EditText etKey = new EditText(this);
        etKey.setHint("智谱 API 密钥");
        etKey.setText(LlmClient.key(this));

        TextView t2 = tv("#FFCF7D", 13);
        t2.setGravity(Gravity.LEFT);
        t2.setText("② 百度语音识别（免按键唤醒用）");
        EditText etBk = new EditText(this);
        etBk.setHint("百度语音 API Key");
        etBk.setText(LlmClient.prefs(this).getString("baidu_key", ""));
        EditText etBs = new EditText(this);
        etBs.setHint("百度语音 Secret Key");
        etBs.setText(LlmClient.prefs(this).getString("baidu_secret", ""));

        TextView note = tv("#8A80B8", 11);
        note.setGravity(Gravity.LEFT);
        note.setText("大模型网址与模型名已固定（智谱 glm-4-flash），无需填写。\n百度 Key 获取：console.bce.baidu.com → 语音技术 → 应用列表");
        box.addView(t1);
        box.addView(etKey);
        box.addView(t2);
        box.addView(etBk);
        box.addView(etBs);
        box.addView(note);

        new AlertDialog.Builder(this)
                .setTitle("小黑 · 设置（只需填 3 个密钥）")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    LlmClient.prefs(this).edit()
                            .putString("api_key", etKey.getText().toString().trim())
                            .putString("baidu_key", etBk.getText().toString().trim())
                            .putString("baidu_secret", etBs.getText().toString().trim())
                            .apply();
                    toast("已保存");
                    checkSpeech();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ================= 语音识别 =================
    private void startListening(String hint) {
        if (busy || speaking) return;
        if (useCloud()) return;   // 云端模式：麦克风由 CloudAsr 独占，绝不启动系统引擎
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        try {
            sr.startListening(i);
            statusText.setText(hint);
        } catch (Exception e) {
            statusText.setText("⚠ 语音识别不可用：" + e.getMessage());
        }
    }

    private void startPtt() {
        if (busy || speaking) return;
        pttActive = true;
        face.setEmotion("surprised");
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        try {
            sr.startListening(i);
            statusText.setText("正在听…说完松手");
        } catch (Exception e) {
            pttActive = false;
            statusText.setText("⚠ 语音识别不可用：" + e.getMessage());
        }
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        ArrayList<String> list =
                partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list != null && !list.isEmpty() && handsFree) {
            statusText.setText("（" + list.get(0) + "）");
        }
    }

    @Override
    public void onResults(Bundle results) {
        ArrayList<String> list =
                results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String text = (list != null && !list.isEmpty()) ? list.get(0) : "";
        if (pttActive) {
            pttActive = false;
            if (!text.isEmpty()) chat(text);
            else status("太短了，再说一遍");
            return;
        }
        if (handsFree) {
            // 回声抑制：自己说话期间或刚说完 600ms 内不处理
            if (speaking || System.currentTimeMillis() - playEndAt < 600) return;
            handleHands(text);
        }
    }

    private void handleHands(String text) {
        if (text == null || text.isEmpty()) { restartIfFree(); return; }
        String matched = null;
        for (String w : WAKE) {
            if (text.contains(w)) { matched = w; break; }
        }
        if (matched != null) {
            String rest = text.replace(matched, "").trim();
            rest = rest.replaceAll("^[，。,.!?！？\\s]+|[，。,.!?！？\\s]+$", "");
            activeUntil = System.currentTimeMillis() + ACTIVE_MS;
            if (!rest.isEmpty()) { chat(rest); }
            else { respond("happy", "我在呢，请说～"); }
            return;
        }
        if (System.currentTimeMillis() < activeUntil) {
            activeUntil = System.currentTimeMillis() + ACTIVE_MS;  // 继续对话自动续期
            chat(text);
            return;
        }
        lastHeard = text;
        status("（听到：" + text + "，未唤醒）");
        restartIfFree();
    }

    private void restartIfFree() {
        if (handsFree && !useCloud()) {   // 云端模式的监听由 CloudAsr 线程持续进行，无需重启
            ui.postDelayed(() -> {
                if (handsFree && !busy && !speaking) {
                    startListening("聆听中…喊\"小黑\"唤醒我");
                }
            }, 400);
        }
    }

    @Override
    public void onError(int error) {
        String why = errName(error);
        lastErr = why;
        if (pttActive) {
            pttActive = false;
            status("语音识别失败：" + why);
            return;
        }
        if (handsFree) {
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                status("⚠ 缺少麦克风权限：请到 系统设置→应用管理→小黑→权限 里开启");
                return;
            }
            status("（语音：" + why + "，自动重试中）");
            ui.postDelayed(() -> restartIfFree(), 1200);
        }
    }

    private String errName(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_AUDIO: return "录音出错";
            case SpeechRecognizer.ERROR_CLIENT: return "客户端错误";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "缺少麦克风权限";
            case SpeechRecognizer.ERROR_NETWORK: return "网络错误";
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "网络超时";
            case SpeechRecognizer.ERROR_NO_MATCH: return "没听清你说的话";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "引擎忙";
            case SpeechRecognizer.ERROR_SERVER: return "识别服务器错误";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "没检测到说话声";
            default: return "错误码" + e;
        }
    }

    // 其余识别回调留空
    @Override public void onReadyForSpeech(Bundle params) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float rmsdB) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onEvent(int eventType, Bundle params) { }

    // ================= 对话 =================
    private void chat(String text) {
        if (busy) {
            // 正在想上一个问题时又听到新话：续期窗口，等回答完再处理
            activeUntil = System.currentTimeMillis() + ACTIVE_MS;
            status("让我把上一个问题想完…");
            return;
        }
        busy = true;
        status("思考中…");
        face.setEmotion("neutral");
        final Activity act = this;
        new Thread(() -> {
            try {
                String raw = LlmClient.chat(act, text);
                String emo = "neutral", reply = raw;
                Matcher m = Pattern.compile("^\\[(开心|难过|惊讶|生气|平静)\\]\\s*")
                        .matcher(raw);
                if (m.find()) {
                    String tag = m.group(1);
                    emo = tag.equals("开心") ? "happy"
                            : tag.equals("难过") ? "sad"
                            : tag.equals("惊讶") ? "surprised"
                            : tag.equals("生气") ? "angry" : "neutral";
                    reply = raw.substring(m.end()).trim();
                }
                MemoryStore.appendMemory(act, "user", text);
                MemoryStore.appendMemory(act, "assistant", reply);
                MemoryStore.addInteraction(act);
                final String fE = emo, fR = reply;
                ui.post(() -> respond(fE, fR));
                MemoryStore.learnFrom(act, text, reply); // 后台提取记忆
            } catch (Exception ex) {
                ui.post(() -> {
                    busy = false;
                    status("⚠ 出错了：" + ex.getMessage());
                    restartIfFree();
                });
            }
        }).start();
    }

    private void respond(String emo, String text) {
        busy = false;
        speaking = true;
        face.setEmotion(emo);
        face.setTalking(true);
        subtitle.setText(text);
        status("");
        refreshGrow();
        if (ttsReady) {
            Bundle params = new Bundle();
            params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "m1");
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "m1");
        } else {
            speaking = false;
            playEndAt = System.currentTimeMillis();
            restartIfFree();
        }
    }

    // ================= TTS =================
    @Override
    public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS) {
            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            ttsReady = true;
            tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) {
                    speaking = false;
                    playEndAt = System.currentTimeMillis();
                    ui.post(() -> face.setTalking(false));
                    ui.postDelayed(() -> {
                        if (handsFree && !busy && !speaking && !useCloud()) {
                            startListening("聆听中…喊\"小黑\"或继续说");
                        }
                    }, 600);
                }
                @Override public void onError(String id) {
                    speaking = false;
                    playEndAt = System.currentTimeMillis();
                    ui.post(() -> face.setTalking(false));
                }
            });
        } else {
            ttsReady = false;
            status("⚠ 本机没有中文语音引擎，将只显示文字");
        }
    }

    // ================= 状态显示 =================
    private void status(String s) {
        if (!s.isEmpty()) { statusText.setText(s); return; }
        String base = handsFree ? "聆听中…喊\"小黑\"唤醒我 · v9"
                : "按住 🎤 说话，或开启免按键模式 · v9";
        String info = "";
        if (LlmClient.lastSearchUsed) info += " · 上一句已联网";
        if (!lastHeard.isEmpty()) info += " · 听到过：「" + lastHeard + "」";
        if (!lastErr.isEmpty()) info += " · 语音错误：" + lastErr;
        statusText.setText(base + info);
    }

    private void refreshGrow() {
        String s = "Lv." + MemoryStore.level(this) + " " + MemoryStore.title(this)
                + " · 已陪伴 " + MemoryStore.count(this)
                + " 次 · 记住你 " + MemoryStore.factsCount(this) + " 件事";
        // 记忆提取排障：没记住任何事且提取出错时，把原因显示出来
        if (MemoryStore.factsCount(this) == 0) {
            String ls = LlmClient.prefs(this).getString("learn_status", "");
            if (ls.startsWith("err")) {
                s += " · 记忆提取异常：" + ls.substring(3, Math.min(3 + 40, ls.length()));
            }
        }
        growText.setText(s);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
