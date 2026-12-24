package campusqa.qa;
import campusqa.kb.KbService;
import campusqa.platform.Audit;
import campusqa.platform.BusinessException;
import campusqa.platform.Config;
import campusqa.platform.Db;
import campusqa.platform.Json;
import campusqa.platform.Row;
import campusqa.platform.Texts;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 问答主流程：校验 → 高风险兜底 → 检索 → 命中/未命中留痕。
 * 未命中不是错误，而是"需求信号"：进入未命中清单，供知识库补条目。
 */
public final class QaService {

    private QaService() {}

    public static Map<String, Object> ask(Row user, String question, String channel) {
        if (user == null) throw BusinessException.unauthorized();
        String q = question == null ? "" : question.trim();
        if (q.length() < 4) throw BusinessException.bad("问题至少 4 个字，说得具体一点更容易命中");
        if (q.length() > 200) throw BusinessException.bad("问题不能超过 200 个字");

        Safety.Hit risk = Safety.check(q);
        if (risk != null) {
            long askId = log(user, q, null, 0, false, channel, risk.tag());
            return Json.obj("hit", false, "ask_id", askId, "item", null, "related", List.of(),
                    "suggestions", List.of(), "confidence", 0, "safety", safetyJson(risk));
        }

        List<Retriever.Hit> hits = Retriever.search(q, 5);
        Retriever.Hit best = hits.isEmpty() ? null : hits.get(0);
        if (best == null || !Retriever.isHit(best.score())) {
            long askId = log(user, q, null, best == null ? 0 : best.score(), false, channel, "");
            List<Object> suggestions = new ArrayList<>();
            for (Retriever.Hit h : hits) {
                suggestions.add(Json.obj("id", h.id(), "question", h.question(),
                        "score", Math.round(h.score() * 100)));
            }
            return Json.obj("hit", false, "ask_id", askId, "item", null, "related", List.of(),
                    "suggestions", suggestions, "confidence", best == null ? 0 : Math.round(best.score() * 100),
                    "safety", null);
        }

        long askId = log(user, q, best.id(), best.score(), true, channel, "");
        Db.exec("UPDATE kb_items SET views = views + 1 WHERE id = ?", best.id());
        Map<String, Object> item = KbService.detail(user, best.id(), false);
        long categoryId = ((Number) item.get("category_id")).longValue();
        return Json.obj("hit", true, "ask_id", askId, "item", item,
                "confidence", Math.round(best.score() * 100),
                "related", related(categoryId, best.id()),
                "suggestions", List.of(), "safety", null);
    }

    private static Map<String, Object> safetyJson(Safety.Hit hit) {
        List<Object> channels = new ArrayList<>();
        for (Map<String, String> c : hit.channels()) {
            channels.add(Json.obj("name", c.get("name"), "detail", c.get("detail")));
        }
        return Json.obj("tag", hit.tag(), "title", hit.title(), "message", hit.message(), "channels", channels);
    }

    private static List<Object> related(long categoryId, long excludeId) {
        List<Row> rows = Db.list("""
                SELECT i.id, i.question, c.name AS category_name FROM kb_items i
                JOIN categories c ON c.id = i.category_id
                WHERE i.status='published' AND i.category_id=? AND i.id<>?
                ORDER BY i.views DESC, i.id LIMIT 3""", categoryId, excludeId);
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Json.obj("id", r.l("id"), "question", r.s("question"), "category_name", r.s("category_name")));
        }
        return out;
    }

    private static long log(Row user, String q, Long itemId, double score, boolean hit, String channel, String risk) {
        long id = Db.with(c -> Db.insert(c, """
                INSERT INTO asks(user_id,question,matched_item_id,score,hit,channel,risk_tag,created_at)
                VALUES(?,?,?,?,?,?,?,?)""",
                user.l("id"), q, itemId, score, hit ? 1 : 0,
                channel == null || channel.isBlank() ? "qa" : channel, risk == null ? "" : risk, Config.now()));
        Audit.log(user, "qa.ask", "ask", id, Texts.ellipsis(q, 60) + (hit ? "（命中）" : "（未命中）"));
        return id;
    }

    public static Map<String, Object> feedback(Row user, long askId, boolean useful) {
        Row ask = Db.one("SELECT * FROM asks WHERE id = ?", askId);
        if (ask == null) throw BusinessException.notFound("提问记录不存在");
        if (ask.l("user_id") != user.l("id")) throw BusinessException.forbidden("只能评价自己的提问");
        long itemId = ask.l("matched_item_id");
        if (itemId == 0) throw BusinessException.bad("这条提问没有命中知识条目，无法评价");
        Db.exec("UPDATE kb_items SET helpful = helpful + ?, unhelpful = unhelpful + ? WHERE id = ?",
                useful ? 1 : 0, useful ? 0 : 1, itemId);
        Row item = Db.one("SELECT helpful, unhelpful FROM kb_items WHERE id = ?", itemId);
        Audit.log(user, "qa.feedback", "kb_item", itemId, useful ? "有用" : "没用");
        return Json.obj("helpful", item == null ? 0 : item.l("helpful"),
                "unhelpful", item == null ? 0 : item.l("unhelpful"));
    }

    public static List<Object> myLogs(Row user, int limit) {
        List<Row> rows = Db.list("""
                SELECT a.*, k.question AS matched_question, t.code AS ticket_code
                FROM asks a
                LEFT JOIN kb_items k ON k.id = a.matched_item_id
                LEFT JOIN tickets t ON t.id = a.ticket_id
                WHERE a.user_id = ? ORDER BY a.id DESC LIMIT ?""", user.l("id"), Math.min(Math.max(limit, 1), 100));
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.l("id"));
            m.put("question", r.s("question"));
            m.put("matched_item_id", r.l("matched_item_id"));
            m.put("matched_question", r.s("matched_question"));
            m.put("score", Math.round(r.d("score") * 100));
            m.put("hit", r.b("hit"));
            m.put("channel", r.s("channel"));
            m.put("risk_tag", r.s("risk_tag"));
            m.put("ticket_code", r.s("ticket_code"));
            m.put("rating", r.get("rating"));
            m.put("created_at", r.s("created_at"));
            out.add(m);
        }
        return out;
    }

    public static Map<String, Object> mySummary(Row user) {
        long total = Db.count("SELECT COUNT(*) AS n FROM asks WHERE user_id = ?", user.l("id"));
        long hits = Db.count("SELECT COUNT(*) AS n FROM asks WHERE user_id = ? AND hit = 1", user.l("id"));
        long tickets = Db.count("SELECT COUNT(*) AS n FROM tickets WHERE user_id = ?", user.l("id"));
        long bookmarks = Db.count("""
                SELECT COUNT(*) AS n FROM bookmarks b
                JOIN kb_items i ON i.id = b.item_id
                WHERE b.user_id = ? AND i.status = 'published'""", user.l("id"));
        return Json.obj("asks", total, "hits", hits,
                "hit_rate", total == 0 ? 0 : Math.round(hits * 1000.0 / total) / 10.0,
                "tickets", tickets, "bookmarks", bookmarks);
    }

    public static List<Object> hotQuestions(int limit) {
        List<Row> rows = Db.list("""
                SELECT k.id, k.question, COUNT(*) AS n FROM asks a
                JOIN kb_items k ON k.id = a.matched_item_id
                WHERE a.hit = 1 AND k.status = 'published'
                GROUP BY k.id ORDER BY n DESC, k.id LIMIT ?""", limit);
        List<Object> out = new ArrayList<>();
        for (Row r : rows) out.add(Json.obj("id", r.l("id"), "question", r.s("question"), "count", r.l("n")));
        if (out.isEmpty()) {
            List<Row> fallback = Db.list("SELECT id, question, views FROM kb_items WHERE status='published' ORDER BY views DESC, id LIMIT ?", limit);
            for (Row r : fallback) out.add(Json.obj("id", r.l("id"), "question", r.s("question"), "count", r.l("views")));
        }
        return out;
    }

    public static List<Object> recentMissed(int limit) {
        List<Row> rows = Db.list("""
                SELECT a.id, a.question, a.created_at, a.risk_tag, u.name AS user_name
                FROM asks a JOIN users u ON u.id = a.user_id
                WHERE a.hit = 0 AND a.risk_tag = ''
                ORDER BY a.id DESC LIMIT ?""", limit);
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Json.obj("id", r.l("id"), "question", r.s("question"),
                    "created_at", r.s("created_at"), "user_name", r.s("user_name")));
        }
        return out;
    }
}
