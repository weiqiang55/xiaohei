package com.xiaohei.companion;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 大模型客户端（OpenAI 兼容接口）：DeepSeek / 智谱 GLM 等都能用。
 * 配置存在手机 SharedPreferences 里，在 App 的设置里填。
 */
public class LlmClient {

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    /** 大模型配置已固化：智谱 glm-4-flash（免费），只需填 API 密钥 */
    public static final String BASE = "https://open.bigmodel.cn/api/paas/v4";
    public static final String MODEL = "glm-4-flash";

    public static String base(Context c) {
        return BASE;
    }

    public static String key(Context c) {
        return prefs(c).getString("api_key", "");
    }

    public static String model(Context c) {
        return MODEL;
    }

    /** 组装系统提示（人设 + 等级 + 长期档案） */
    public static String systemPrompt(Context c) {
        StringBuilder p = new StringBuilder();
        p.append("你是『小黑』，一个住在旧手机里的桌面机器人伙伴，性格活泼温暖，")
                .append("喜欢陪主人聊天。说话口语化，像朋友聊天，不要书面语，不要列表。")
                .append("在回答的最前面加一个情绪标签，只能是以下五个之一：")
                .append("[开心] [难过] [惊讶] [生气] [平静]，后面再接正文。\n\n")
                .append("回答长度规则：日常闲聊保持简短（50字以内）；")
                .append("但当用户让你讲故事、讲笑话、解释知识或详细介绍某事时，")
                .append("必须完整地把内容讲完（可以到500字），")
                .append("有开头有结尾，一次讲完，绝不推脱、不绕圈子、不要只问用户想不想听。");
        p.append("\n\n你们的关系等级是 Lv.").append(MemoryStore.level(c))
                .append("（").append(MemoryStore.title(c)).append("），累计陪伴 ")
                .append(MemoryStore.count(c)).append(" 次。等级越高你们越亲密，语气可以更亲近随意。");
        JSONArray facts = MemoryStore.facts(c);
        if (facts.length() > 0) {
            p.append("\n\n你已经长期记住的关于主人的信息（聊天时自然运用，不要罗列出来）：");
            int start = Math.max(0, facts.length() - 20);
            for (int i = start; i < facts.length(); i++) {
                p.append("\n- ").append(facts.optString(i));
            }
        }
        return p.toString();
    }

    /** 主对话：系统提示 + 最近10轮上下文 + 本轮用户输入 */
    public static String chat(Context c, String userText) throws Exception {
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt(c)));
        JSONArray hist = MemoryStore.recentHistory(c, 10);
        for (int i = 0; i < hist.length(); i++) msgs.put(hist.getJSONObject(i));
        msgs.put(new JSONObject().put("role", "user").put("content", userText));

        JSONObject body = new JSONObject();
        body.put("model", model(c));
        body.put("messages", msgs);
        body.put("temperature", 0.8);
        body.put("max_tokens", 1000);
        return postRaw(c, base(c) + "/chat/completions", key(c), body);
    }

    /** 发起 HTTP 请求并解析出回复文本 */
    public static String postRaw(Context c, String url, String apiKey, JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("Content-Type", "application/json");
        if (apiKey != null && !apiKey.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        }
        conn.setDoOutput(true);
        conn.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));

        int code = conn.getResponseCode();
        InputStream in = code < 400 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        String resp = sb.toString();
        if (code >= 400) {
            throw new Exception("HTTP " + code + ": "
                    + resp.substring(0, Math.min(200, resp.length())));
        }
        return new JSONObject(resp)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim();
    }
}
