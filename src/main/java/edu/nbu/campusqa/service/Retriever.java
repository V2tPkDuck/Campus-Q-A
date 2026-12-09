package edu.nbu.campusqa.service;

import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.core.Row;
import edu.nbu.campusqa.core.Texts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检索打分：IDF 加权的"问句覆盖度"（BM25 的字段归一化变体）+ 字符级容错。
 *
 * 为什么不用原始 BM25 累加：
 *   知识条目只有 50 余条、答复却有 300 字，扁平 BM25 会让"学校""电脑"这类常见词在长答复里
 *   累积出高分，出现"问修电脑、答校园网"的误命中。
 *
 * 为什么加字符级覆盖：
 *   "宿舍能换个寝室吗"和"想调换寝室"只共享部分二元组，纯二元组覆盖会漏；字符级 + 二元组
 *   加权混合后，同义改写能命中，同时 idf 会压住"在/哪/里"这类高频字，避免"快递点在哪里"
 *   误命中"电子票据在哪里查"。
 *
 * 最终分数 = 0.92×(0.58×字符标题覆盖 + 0.42×二元组标题覆盖) + 0.12×正文覆盖 + 整句命中加成。
 */
public final class Retriever {

    private Retriever() {}

    public record Hit(long id, String question, double score) {}

    private record Doc(long id, String question, Set<String> titleTerm, Set<String> bodyTerm,
                       Set<String> titleChar, Set<String> bodyChar, String normQuestion) {}

    private static final class Index {
        List<Doc> docs = new ArrayList<>();
        Map<String, Integer> dfTerm = new HashMap<>();
        Map<String, Integer> dfChar = new HashMap<>();
        int size = 0;
    }

    private static volatile Index index;

    public static void invalidate() {
        index = null;
    }

    private static Index index() {
        Index idx = index;
        if (idx != null) return idx;
        synchronized (Retriever.class) {
            if (index != null) return index;
            Index built = build();
            index = built;
            return built;
        }
    }

    private static Index build() {
        Index idx = new Index();
        List<Row> rows = Db.list("""
                SELECT i.id, i.question, i.answer, i.tags, c.name AS category
                FROM kb_items i JOIN categories c ON c.id = i.category_id
                WHERE i.status = 'published'""");
        idx.size = rows.size();
        for (Row r : rows) {
            String titleText = r.s("question") + " " + r.s("tags") + " " + r.s("category");
            Set<String> titleTerm = new HashSet<>(Texts.tokens(titleText));
            Set<String> bodyTerm = new HashSet<>(Texts.tokens(r.s("answer")));
            Set<String> titleChar = new HashSet<>(Texts.charTokens(titleText));
            Set<String> bodyChar = new HashSet<>(Texts.charTokens(r.s("answer")));

            Set<String> unionTerm = new HashSet<>(titleTerm);
            unionTerm.addAll(bodyTerm);
            for (String t : unionTerm) idx.dfTerm.merge(t, 1, Integer::sum);
            Set<String> unionChar = new HashSet<>(titleChar);
            unionChar.addAll(bodyChar);
            for (String t : unionChar) idx.dfChar.merge(t, 1, Integer::sum);

            idx.docs.add(new Doc(r.l("id"), r.s("question"), titleTerm, bodyTerm, titleChar, bodyChar,
                    Texts.normalize(r.s("question"))));
        }
        return idx;
    }

    public static List<Hit> search(String query, int limit) {
        Index idx = index();
        List<String> rawTerm = Texts.terms(query);
        if (rawTerm.isEmpty() || idx.docs.isEmpty()) return List.of();

        Map<String, Double> termW = weights(new HashSet<>(rawTerm), idx.dfTerm, idx.size);
        Map<String, Double> charW = weights(new HashSet<>(Texts.charTokens(query)), idx.dfChar, idx.size);
        double termTotal = sum(termW);
        double charTotal = sum(charW);
        if (termTotal <= 0 && charTotal <= 0) return List.of();

        String normQuery = Texts.normalize(query);
        double safeTermTotal = termTotal <= 0 ? 1 : termTotal;
        // "核心字/词"指字符级权重最高的一项。若它在整个知识库里从未出现（如"入党"的"党"、
        // "修电脑"的"脑"），说明这件事务大概率没有被收录，此时不硬凑答案，整体封顶到阈值以下。
        // 只看字符级，避免"舍能"这类跨词二元组造成误判。
        String topTerm = null;
        double topWeight = -1;
        for (Map.Entry<String, Double> e : charW.entrySet()) {
            if (e.getValue() > topWeight) {
                topWeight = e.getValue();
                topTerm = e.getKey();
            }
        }
        boolean coreUnknown = topTerm != null && !idx.dfChar.containsKey(topTerm);
        List<Hit> hits = new ArrayList<>();
        for (Doc d : idx.docs) {
            double termTitle = covered(termW, d.titleTerm()) / safeTermTotal;
            double termBody = Math.min(1, covered(termW, d.bodyTerm()) / safeTermTotal);
            double charTitle = covered(charW, d.titleChar()) / charTotal;
            double charBody = Math.min(1, covered(charW, d.bodyChar()) / charTotal);

            double titleCov = 0.58 * charTitle + 0.42 * termTitle;
            double bodyCov = 0.58 * charBody + 0.42 * termBody;
            double score = 0.92 * titleCov + 0.12 * bodyCov;
            if (coreUnknown) score = Math.min(score, 0.40);
            if (normQuery.length() >= 4 && d.normQuestion().contains(normQuery)) score += 0.25;
            if (normQuery.length() >= 6 && d.normQuestion().equals(normQuery)) score += 0.15;
            score = Math.round(Math.min(0.99, score) * 1000.0) / 1000.0;
            if (score > 0.02) hits.add(new Hit(d.id(), d.question(), score));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : hits;
    }

    private static Map<String, Double> weights(Set<String> tokens, Map<String, Integer> df, int n) {
        Map<String, Double> w = new LinkedHashMap<>();
        for (String t : tokens) {
            int d = df.getOrDefault(t, 0);
            double idf = Math.log(1 + (n + 0.5) / (d + 0.5));
            w.put(t, idf * Texts.termWeight(t));
        }
        return w;
    }

    private static double sum(Map<String, Double> m) {
        double s = 0;
        for (double v : m.values()) s += v;
        return s;
    }

    private static double covered(Map<String, Double> weights, Set<String> docTokens) {
        double s = 0;
        for (Map.Entry<String, Double> e : weights.entrySet()) {
            if (docTokens.contains(e.getKey())) s += e.getValue();
        }
        return s;
    }

    public static boolean isHit(double score) {
        return score >= Config.matchThreshold;
    }

    /** 供离线自检使用：一次看清分词、得分、是否命中。 */
    public static Map<String, Object> explain(String query) {
        List<Hit> hits = search(query, 5);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("query", query);
        m.put("terms", Texts.terms(query));
        m.put("top", hits.isEmpty() ? null : hits.get(0).question());
        m.put("score", hits.isEmpty() ? 0.0 : hits.get(0).score());
        m.put("hit", !hits.isEmpty() && isHit(hits.get(0).score()));
        m.put("threshold", Config.matchThreshold);
        return m;
    }
}
