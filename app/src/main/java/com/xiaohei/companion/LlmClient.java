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
import java.util.regex.Pattern;

/**
 * 大模型客户端（OpenAI 兼容接口）：智谱 glm-4-flash（免费）
 * v7 新增：时效性问题自动开启智谱 web_search 联网工具，失败自动降级为普通回答。
 */
public class LlmClient {

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    /** 大模型配置已固化：智谱 glm-4-flash（免费），只需填 API 密钥 */
    public static final String BASE = "https://open.bigmodel.cn/api/paas/v4";
    public static final String MODEL = "glm-4-flash";

    /** 最近一次对话是否启用了联网搜索（状态栏显示用） */
    public static volatile boolean lastSearchUsed = false;

    /** 需要联网的实时类问题：明确的时效性关键词 */
    private static final Pattern NEED_SEARCH = Pattern.compile(
            "天气|气温|下雨|下雪|温度|预报|台风|暴雨|" +
            "股价|股票|大盘|A股|港股|美股|指数|行情|涨停|跌停|市值|" +
            "汇率|油价|金价|黄金价格|美元|" +
            "新闻|头条|热搜|热点|时事|发生什么事|最新消息|" +
            "现在几点|今天几号|今天日期|星期几|周几|" +
            "疫情|彩票|开奖|比分|赛事|冠军|" +
            "查一下|查查|搜一下|搜索一下|网上搜"
    );

    /** 组合式时效问句：今天/现在/最新 + 怎么样/多少/几/什么 等 */
    private static final Pattern TIME_Q = Pattern.compile(
            "(今天|今日|现在|当前|最近|最新|这周|本周|本月).{0,12}" +
            "(多少|怎么样|如何|几|什么|情况|价格|啥)"
    );

    /** 判断本轮是否需要联网搜索 */
    public static boolean needsSearch(String text) {
        if (text == null) return false;
        return NEED_SEARCH.matcher(text).find() || TIME_Q.matcher(text).find();
    }

    public static String base(Context c) {
        return BASE;
    }

    public static String key(Context c) {
        return prefs(c).getString("api_key", "");
    }

    public static String model(Context c) {
        return MODEL;
    }

    /** 组装系统提示（人设 + 等级 + 长期档案 + 用户亲口说过的话） */
    public static String systemPrompt(Context c) {
        StringBuilder p = new StringBuilder();
        p.append("你是『小黑』，一个住在旧手机里的桌面机器人伙伴，性格活泼温暖，")
                .append("喜欢陪主人聊天。说话口语化，像朋友聊天，不要书面语，不要列表。")
                .append("在回答的最前面加一个情绪标签，只能是以下五个之一：")
                .append("[开心] [难过] [惊讶] [生气] [平静]，后面再接正文。\n\n")
                .append("回答长度规则：日常闲聊保持简短（50字以内）；")
                .append("但当用户让你讲故事、讲笑话、解释知识或详细介绍某事时，")
                .append("必须完整地把内容讲完（可以到500字），")
                .append("有开头有结尾，一次讲完，绝不推脱、不绕圈子、不要只问用户想不想听。\n\n")
                .append("用户目前在陕西西安，查天气等本地信息时默认按西安查询，除非用户指定其他城市。");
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
        // v7 兜底：把用户亲口说过的自我介绍类句子也带上，防止深度提取失败后彻底失忆
        JSONArray says = MemoryStore.recentSelfStatements(c, 12);
        if (says.length() > 0) {
            p.append("\n\n主人以前亲口说过这些话（回答相关问题时必须当成真实信息，" +
                    "不要否认、不要说『我不知道』）：");
            for (int i = 0; i < says.length(); i++) {
                p.append("\n- ").append(says.optString(i));
            }
        }
        return p.toString();
    }

    /** 构造智谱原生联网搜索工具（搜索词由模型自己从消息里提取） */
    private static JSONObject searchTool() {
        try {
            JSONObject ws = new JSONObject();
            ws.put("enable", true);
            ws.put("search_result", true);
            ws.put("count", 3);
            JSONObject tool = new JSONObject();
            tool.put("type", "web_search");
            tool.put("web_search", ws);
            return tool;
        } catch (Exception e) {
            return null;
        }
    }

    /** 主对话：系统提示 + 最近10轮上下文 + 本轮用户输入；时效性问句自动联网 */
    public static String chat(Context c, String userText) throws Exception {
        lastSearchUsed = needsSearch(userText);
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

        String url = base(c) + "/chat/completions";
        String apiKey = key(c);

        if (lastSearchUsed) {
            JSONObject tool = searchTool();
            if (tool != null) body.put("tools", new JSONArray().put(tool));
            try {
                return postRaw(c, url, apiKey, body);
            } catch (Exception e) {
                // 联网工具不可用（未开通/额度不足/网络异常）：自动降级为普通回答
                body.remove("tools");
                String fallback;
                try {
                    fallback = postRaw(c, url, apiKey, body);
                } catch (Exception e2) {
                    throw e;  // 连普通回答都失败，报原始联网错误
                }
                return fallback + "\n（联网查询暂不可用，以上是我不联网的回答）";
            }
        }
        return postRaw(c, url, apiKey, body);
    }

    /** 发起 HTTP 请求并解析出回复文本（兼容联网搜索响应格式） */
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
        JSONObject obj = new JSONObject(resp);
        JSONArray choices = obj.optJSONArray("choices");
        if (choices != null && choices.length() > 0) {
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            String content = msg == null ? "" : msg.optString("content", "").trim();
            if (!content.isEmpty()) return content;
            // 联网搜索场景：部分响应把正文放在顶层 web_search.choices 里
            JSONObject ws = obj.optJSONObject("web_search");
            if (ws != null) {
                JSONArray wc = ws.optJSONArray("choices");
                if (wc != null && wc.length() > 0) {
                    JSONObject wm = wc.getJSONObject(0).optJSONObject("message");
                    String alt = wm == null ? "" : wm.optString("content", "").trim();
                    if (!alt.isEmpty()) return alt;
                }
            }
        }
        throw new Exception("模型返回为空：" + resp.substring(0, Math.min(120, resp.length())));
    }
}
