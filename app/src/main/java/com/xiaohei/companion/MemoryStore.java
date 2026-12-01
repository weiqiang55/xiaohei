package com.xiaohei.companion;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 养成系统：长期档案 profile.json / 对话流水 memory.jsonl / 亲密度 relationship.json
 * 全部存在手机内部存储，App 卸载才消失。
 */
public class MemoryStore {

    private static final int[][] LEVELS = {
            {1, 0}, {5, 1}, {15, 2}, {30, 3}, {60, 4}, {100, 5}, {200, 6}
    };
    private static final String[] TITLES = {
            "初识", "熟悉", "朋友", "好友", "挚友", "知己", "灵魂伴侣"
    };

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "data");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File file(Context c, String name) {
        return new File(dir(c), name);
    }

    // ---------- 通用 JSON 读写 ----------
    private static synchronized JSONObject load(Context c, String name, JSONObject def) {
        try {
            File f = file(c, name);
            if (f.exists()) return new JSONObject(readAll(f));
        } catch (Exception ignored) { }
        return def;
    }

    private static synchronized void save(Context c, String name, JSONObject obj) {
        try {
            FileWriter w = new FileWriter(file(c, name));
            w.write(obj.toString());
            w.close();
        } catch (Exception ignored) { }
    }

    private static String readAll(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new FileReader(f));
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        return sb.toString();
    }

    // ---------- 长期档案 ----------
    public static synchronized JSONArray facts(Context c) {
        try {
            return load(c, "profile.json", new JSONObject("{\"facts\":[]}")).getJSONArray("facts");
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static synchronized int factsCount(Context c) {
        return facts(c).length();
    }

    public static synchronized void addFact(Context c, String fact) {
        try {
            JSONObject p = load(c, "profile.json", new JSONObject("{\"facts\":[]}"));
            JSONArray arr = p.optJSONArray("facts");
            if (arr == null) arr = new JSONArray();
            // 去重
            for (int i = 0; i < arr.length(); i++) {
                if (arr.getString(i).equals(fact)) return;
            }
            arr.put(fact);
            while (arr.length() > 100) { // 最多 100 条
                JSONArray n = new JSONArray();
                for (int i = arr.length() - 100; i < arr.length(); i++) n.put(arr.get(i));
                arr = n;
            }
            p.put("facts", arr);
            p.put("updated_at", now());
            save(c, "profile.json", p);
        } catch (Exception ignored) { }
    }

    // ---------- 对话流水 ----------
    public static synchronized void appendMemory(Context c, String role, String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("ts", now());
            o.put("role", role);
            o.put("text", text);
            FileWriter w = new FileWriter(file(c, "memory.jsonl"), true);
            w.write(o.toString() + "\n");
            w.close();
        } catch (Exception ignored) { }
    }

    /** 最近 n 轮对话（user/assistant 交替），用于上下文 */
    public static synchronized JSONArray recentHistory(Context c, int n) {
        JSONArray out = new JSONArray();
        try {
            File f = file(c, "memory.jsonl");
            if (!f.exists()) return out;
            String[] lines = readAll(f).split("\n");
            int start = Math.max(0, lines.length - n * 2);
            for (int i = start; i < lines.length; i++) {
                try {
                    JSONObject o = new JSONObject(lines[i].trim());
                    if (o.optString("role").equals("user") || o.optString("role").equals("assistant")) {
                        out.put(new JSONObject()
                                .put("role", o.getString("role"))
                                .put("content", o.getString("text")));
                    }
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return out;
    }

    /**
     * v7 兜底：从对话流水里挑出用户亲口说过的"自述句"（带"我"的陈述），
     * 注入系统提示。这样即使大模型深度提取失败、或信息被 10 轮窗口滚掉，
     * 模型仍能看到用户说过的"我是学做通信的"这类关键自我介绍。
     */
    public static synchronized JSONArray recentSelfStatements(Context c, int max) {
        JSONArray out = new JSONArray();
        try {
            File f = file(c, "memory.jsonl");
            if (!f.exists()) return out;
            String[] lines = readAll(f).split("\n");
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
            for (int i = lines.length - 1; i >= 0 && out.length() < max; i--) {
                try {
                    JSONObject o = new JSONObject(lines[i].trim());
                    if (!"user".equals(o.optString("role"))) continue;
                    String t = o.optString("text", "").trim();
                    if (t.length() < 4 || t.length() > 60) continue;
                    if (t.indexOf('我') < 0) continue;                 // 必须是自述
                    if (t.endsWith("？") || t.endsWith("?")) continue; // 跳过问句
                    if (t.startsWith("小黑")) continue;                // 跳过指令
                    if (t.contains("帮我") || t.contains("给我")
                            || t.contains("知不知道") || t.contains("是不是")
                            || t.contains("吗")) continue;             // 跳过请求/反问
                    if (seen.add(t)) out.put(t);
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return out;
    }

    // ---------- 亲密度 ----------
    private static JSONObject relationshipDefault() {
        try {
            return new JSONObject("{\"interactions\":0}");
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static synchronized int interactions(Context c) {
        return load(c, "relationship.json", relationshipDefault())
                .optInt("interactions", 0);
    }

    public static synchronized void addInteraction(Context c) {
        JSONObject r = load(c, "relationship.json", relationshipDefault());
        try {
            r.put("interactions", r.optInt("interactions", 0) + 1);
        } catch (Exception ignored) { }
        save(c, "relationship.json", r);
    }

    /** 等级与称号 */
    public static int level(Context c) {
        int n = interactions(c);
        int lv = 1;
        for (int[] L : LEVELS) if (n >= L[0]) lv = L[1] + 1;
        return lv;
    }

    public static String title(Context c) {
        int n = interactions(c);
        String t = TITLES[0];
        for (int[] L : LEVELS) if (n >= L[0]) t = TITLES[L[1]];
        return t;
    }

    public static int count(Context c) {
        return interactions(c);
    }

    // ---------- 记忆提取（后台线程调用） ----------
    public static void learnFrom(Context c, String userText, String replyText) {
        // 1. 本地即时提取：自我介绍类信息 100% 能记住，不依赖大模型
        localExtract(c, userText);
        // 2. LLM 深度提取（失败重试一次，失败原因写入 learn_status 可查）
        try {
            String prompt = "从下面这段对话中，提取关于『用户』的值得长期记住的稳定信息"
                    + "（喜好、习惯、身份、经历、性格、目标等）。只提取新的、确定的信息，"
                    + "不要提取闲聊内容。输出 JSON 字符串数组，例如 [\"用户喜欢跑步\"]。"
                    + "如果没有值得记的，输出 []。只输出 JSON 数组，不要其他文字。\n\n"
                    + "用户：" + userText + "\n小黑：" + replyText;
            String raw = null;
            for (int attempt = 0; attempt < 2 && raw == null; attempt++) {
                try {
                    raw = LlmClient.postRaw(c, LlmClient.base(c) + "/chat/completions",
                            LlmClient.key(c), chatBody(LlmClient.model(c), prompt, 0.2, 300));
                } catch (Exception e) {
                    if (attempt == 1) throw e;
                }
            }
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\[[^\\[\\]]*\\]", java.util.regex.Pattern.DOTALL).matcher(raw);
            int saved = 0;
            if (m.find()) {
                JSONArray arr = new JSONArray(m.group(0));
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "").trim();
                    if (!s.isEmpty()) { addFact(c, s); saved++; }
                }
            }
            LlmClient.prefs(c).edit().putString("learn_status",
                    "ok:" + saved).apply();
        } catch (Exception e) {
            LlmClient.prefs(c).edit().putString("learn_status",
                    "err:" + e.getMessage()).apply();
        }
    }

    /** 本地正则提取：姓名 / 喜欢 / 职业 / 专业 / 居住地等高频自我介绍（v7 扩充） */
    private static void localExtract(Context c, String t) {
        if (t == null || t.length() < 2) return;
        try {
            java.util.regex.Matcher m;
            m = java.util.regex.Pattern
                    .compile("我(?:叫|的名字(?:是|叫))([\\u4e00-\\u9fa5A-Za-z0-9]{1,8})")
                    .matcher(t);
            if (m.find()) addFact(c, "用户名叫" + m.group(1));

            m = java.util.regex.Pattern
                    .compile("(?:我喜欢|我爱|我爱好)([^。！？，,.!?\\s]{1,15})")
                    .matcher(t);
            if (m.find()) addFact(c, "用户喜欢" + m.group(1));

            // v7 扩充：我是学做通信的 / 我学通信的 / 我在学X / 我搞X的 / 我干X的 / 我从事X
            m = java.util.regex.Pattern
                    .compile("我(?:是|在)?(?:学做|学习|学|读|做|搞|干|主修|专攻|从事)"
                            + "([^。！？，,.!?\\s的]{1,15})")
                    .matcher(t);
            if (m.find()) addFact(c, "用户的职业/专业：" + m.group(1));

            // v7 扩充：我的专业是X / 我学的是X / 我是X专业的
            m = java.util.regex.Pattern
                    .compile("(?:我的专业是|我学的是)([^。！？，,.!?\\s]{1,15})")
                    .matcher(t);
            if (m.find()) addFact(c, "用户的专业：" + m.group(1));
            else {
                m = java.util.regex.Pattern
                        .compile("我是([^。！？，,.!?\\s]{1,10})专业的")
                        .matcher(t);
                if (m.find()) addFact(c, "用户的专业：" + m.group(1));
            }

            m = java.util.regex.Pattern
                    .compile("我在([^。！？，,.!?\\s]{1,10})工作")
                    .matcher(t);
            if (m.find()) addFact(c, "用户在" + m.group(1) + "工作");

            m = java.util.regex.Pattern
                    .compile("我(?:住在|家在)([^。！？，,.!?\\s]{1,12})")
                    .matcher(t);
            if (m.find()) addFact(c, "用户住在" + m.group(1));
        } catch (Exception ignored) { }
    }

    private static JSONObject chatBody(String model, String content, double temp, int maxTokens) {
        try {
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("temperature", temp);
            body.put("max_tokens", maxTokens);
            body.put("messages", new JSONArray()
                    .put(new JSONObject().put("role", "user").put("content", content)));
            return body;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }
}
