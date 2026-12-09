package edu.nbu.campusqa.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 文本处理：归一化 / 中文二元切分 / 轻量停用词 / 展示辅助。
 * 检索与校验共用这一层，保证"同一句话"在不同入口得到一致处理。
 */
public final class Texts {

    private Texts() {}

    private static final Set<String> STOP = Set.of(
            "的", "了", "吗", "呢", "吧", "啊", "呀", "哦",
            "怎么", "怎样", "如何", "什么", "哪些", "哪个", "为什么", "是否",
            "请问", "可以", "需要", "能不能", "可不可以", "有没有", "一下", "我们", "你们");

    public static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(n.length() + 8);
        boolean lastSpace = true;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '#') {
                sb.append(c);
                lastSpace = false;
            } else if (c == '+' || c == '.') {
                sb.append(c);
                lastSpace = false;
            } else if (!lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }
        return sb.toString().trim();
    }

    public static boolean isHan(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    /**
     * 取检索词：英文/数字保持整词，中文切 二元组 + 一元组。
     * 一元组在后面打分时降权，避免"学"字命中一切。
     */
    public static List<String> tokens(String s) {
        String n = normalize(s);
        List<String> out = new ArrayList<>();
        if (n.isEmpty()) return out;
        for (String part : n.split(" ")) {
            if (part.isEmpty()) continue;
            StringBuilder han = new StringBuilder();
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (isHan(c)) {
                    han.append(c);
                } else {
                    flushHan(han, out);
                    out.add(String.valueOf(c));
                }
            }
            flushHan(han, out);
        }
        return out;
    }

    private static void flushHan(StringBuilder han, List<String> out) {
        if (han.length() == 0) return;
        String h = han.toString();
        for (int i = 0; i < h.length(); i++) out.add(String.valueOf(h.charAt(i)));
        for (int i = 0; i + 1 < h.length(); i++) out.add(h.substring(i, i + 2));
        han.setLength(0);
    }

    public static List<String> terms(String s) {
        List<String> raw = tokens(s);
        Set<String> seen = new LinkedHashSet<>();
        for (String t : raw) {
            if (t.length() == 1 && STOP.contains(t)) continue;
            if (STOP.contains(t)) continue;
            seen.add(t);
        }
        return new ArrayList<>(seen);
    }

    public static double termWeight(String t) {
        return t.length() == 1 && isHan(t.charAt(0)) ? 0.35 : 1.0;
    }

    /** 字符级切分：中文按单字，英文/数字按整词。用于"宿舍/寝室"这类同义改写的容错。 */
    public static List<String> charTokens(String s) {
        String n = normalize(s);
        List<String> out = new ArrayList<>();
        if (n.isEmpty()) return out;
        for (String part : n.split(" ")) {
            if (part.isEmpty()) continue;
            StringBuilder ascii = new StringBuilder();
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (isHan(c)) {
                    if (ascii.length() > 0) {
                        out.add(ascii.toString());
                        ascii.setLength(0);
                    }
                    out.add(String.valueOf(c));
                } else {
                    ascii.append(c);
                }
            }
            if (ascii.length() > 0) out.add(ascii.toString());
        }
        return out;
    }

    public static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    public static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public static int len(String s) {
        return s == null ? 0 : s.trim().length();
    }

    public static String join(List<String> list, String sep) {
        if (list == null || list.isEmpty()) return "";
        return String.join(sep, list);
    }

    public static List<String> splitLines(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String line : s.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    public static List<String> splitList(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String p : s.split("[,，、;；|]")) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    public static String ellipsis(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    public static String csv(String s) {
        if (s == null) return "";
        String v = s.replace("\r", " ").replace("\n", " ");
        if (v.contains(",") || v.contains("\"") || v.contains(";")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
