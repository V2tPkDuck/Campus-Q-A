package campusqa.stats;
import campusqa.kb.KbService;
import campusqa.platform.Config;
import campusqa.platform.Db;
import campusqa.platform.Json;
import campusqa.platform.Row;
import campusqa.platform.Texts;
import campusqa.ticket.TicketService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运行数据：指标卡、工单状态环、近 7 天问答趋势、分类分布、热门条目、满意度分布、未命中清单。
 * 口径统一在本文档内实现，前端只负责画图。
 */
public final class StatsService {

    private StatsService() {}

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TS_MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    public static Map<String, Object> overview() {
        String since = Config.localDate().minusDays(6).atStartOfDay().format(TS);

        long asks7 = Db.count("SELECT COUNT(*) AS n FROM asks WHERE created_at >= ?", since);
        long hits7 = Db.count("SELECT COUNT(*) AS n FROM asks WHERE created_at >= ? AND hit = 1", since);
        long risk7 = Db.count("SELECT COUNT(*) AS n FROM asks WHERE created_at >= ? AND risk_tag <> ''", since);
        long todayAsks = Db.count("SELECT COUNT(*) AS n FROM asks WHERE substr(created_at,1,10) = ?", Config.localDate().format(DAY));
        long users = Db.count("SELECT COUNT(*) AS n FROM users");
        long bookmarks = Db.count("""
                SELECT COUNT(*) AS n FROM bookmarks b
                JOIN kb_items i ON i.id = b.item_id
                WHERE i.status = 'published'""");

        Map<String, Object> items = KbService.counts();
        Map<String, Object> tickets = TicketService.counts();

        Row avg = Db.one("SELECT AVG(rating) AS a, COUNT(*) AS n FROM tickets WHERE rating IS NOT NULL");
        double avgRating = avg == null ? 0 : Math.round(avg.d("a") * 10) / 10.0;
        long ratedCount = avg == null ? 0 : avg.l("n");

        double avgResponse = avgResponseHours();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", items);
        m.put("tickets", tickets);
        m.put("asks_7d", asks7);
        m.put("hits_7d", hits7);
        m.put("hit_rate_7d", asks7 == 0 ? 0 : Math.round(hits7 * 1000.0 / asks7) / 10.0);
        m.put("risk_7d", risk7);
        m.put("today_asks", todayAsks);
        m.put("users", users);
        m.put("bookmarks", bookmarks);
        m.put("avg_rating", avgRating);
        m.put("rated_count", ratedCount);
        m.put("avg_response_hours", avgResponse);
        m.put("slow_tickets", slowTickets());
        m.put("trend", trend(since));
        m.put("categories", categories());
        m.put("top_items", topItems());
        m.put("ratings", ratings());
        m.put("events", events());
        return m;
    }

    /**
     * 等待超过 48 小时仍未答复的工单数。
     * v2.1 用 SQLite 的 julianday() 直接算；H2 没有这个函数，改为在 Java 里按统一时钟比较，
     * 口径不变：status ∈ (pending, accepted) 且 (now - created_at) > TICKET_SLOW_HOURS。
     */
    private static long slowTickets() {
        LocalDateTime cutoff = Config.localNow().minusHours(Config.TICKET_SLOW_HOURS);
        List<Row> rows = Db.list("SELECT created_at FROM tickets WHERE status IN ('pending','accepted')");
        long n = 0;
        for (Row r : rows) {
            LocalDateTime created = parseTime(r.s("created_at"));
            if (created != null && created.isBefore(cutoff)) n++;
        }
        return n;
    }

    private static LocalDateTime parseTime(String s) {
        if (s == null || s.isBlank()) return null;
        String text = s.length() >= 19 ? s.substring(0, 19) : s;
        try {
            return LocalDateTime.parse(text, s.length() >= 19 ? TS : TS_MIN);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static double avgResponseHours() {
        List<Row> rows = Db.list("SELECT created_at, answer_at FROM tickets WHERE answer_at IS NOT NULL AND answer_at <> ''");
        if (rows.isEmpty()) return 0;
        double total = 0;
        int n = 0;
        for (Row r : rows) {
            try {
                LocalDateTime a = LocalDateTime.parse(r.s("created_at").substring(0, 19), TS);
                LocalDateTime b = LocalDateTime.parse(r.s("answer_at").substring(0, 19), TS);
                total += Math.max(0, Duration.between(a, b).toMinutes() / 60.0);
                n++;
            } catch (RuntimeException ignore) {
                // 时间格式异常的记录跳过
            }
        }
        return n == 0 ? 0 : Math.round(total / n * 10) / 10.0;
    }

    private static List<Object> trend(String since) {
        List<Row> rows = Db.list("""
                SELECT substr(created_at,1,10) AS d, COUNT(*) AS n, COALESCE(SUM(hit),0) AS h
                FROM asks WHERE created_at >= ? GROUP BY d""", since);
        Map<String, Row> byDay = new LinkedHashMap<>();
        for (Row r : rows) byDay.put(r.s("d"), r);
        List<Object> out = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate day = Config.localDate().minusDays(i);
            String key = day.format(DAY);
            Row r = byDay.get(key);
            out.add(Json.obj("date", key, "label", (day.getMonthValue()) + "/" + day.getDayOfMonth(),
                    "asks", r == null ? 0 : r.l("n"), "hits", r == null ? 0 : r.l("h")));
        }
        return out;
    }

    private static List<Object> categories() {
        List<Row> rows = Db.list("""
                SELECT c.name, COUNT(i.id) AS total,
                       COALESCE(SUM(CASE WHEN i.status='published' THEN 1 ELSE 0 END),0) AS published
                FROM categories c LEFT JOIN kb_items i ON i.category_id = c.id
                GROUP BY c.id ORDER BY c.sort_no""");
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Json.obj("name", r.s("name"), "total", r.l("total"), "published", r.l("published")));
        }
        return out;
    }

    private static List<Object> topItems() {
        List<Row> rows = Db.list("""
                SELECT k.id, k.question, k.views, COUNT(a.id) AS asks
                FROM kb_items k LEFT JOIN asks a ON a.matched_item_id = k.id AND a.hit = 1
                WHERE k.status = 'published'
                GROUP BY k.id ORDER BY asks DESC, k.views DESC, k.id LIMIT 6""");
        List<Object> out = new ArrayList<>();
        for (Row r : rows) out.add(Json.obj("id", r.l("id"), "question", r.s("question"), "views", r.l("views"), "asks", r.l("asks")));
        return out;
    }

    private static List<Object> ratings() {
        List<Row> rows = Db.list("SELECT rating AS r, COUNT(*) AS n FROM tickets WHERE rating IS NOT NULL GROUP BY rating");
        Map<Long, Long> map = new LinkedHashMap<>();
        for (Row r : rows) map.put(r.l("r"), r.l("n"));
        List<Object> out = new ArrayList<>();
        for (int i = 5; i >= 1; i--) {
            long n = map.getOrDefault((long) i, 0L);
            out.add(Json.obj("star", i, "count", n));
        }
        return out;
    }

    private static List<Object> events() {
        List<Row> rows = Db.list("SELECT * FROM events ORDER BY id DESC LIMIT 10");
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Json.obj("at", r.s("at"), "actor", r.s("actor_name"), "action", r.s("action"),
                    "detail", Texts.ellipsis(r.s("detail"), 70)));
        }
        return out;
    }

    public static byte[] missedCsv() {
        List<Row> rows = Db.list("""
                SELECT a.question, a.created_at, a.risk_tag, a.score, u.name AS user_name
                FROM asks a JOIN users u ON u.id = a.user_id
                WHERE a.hit = 0 ORDER BY a.id DESC""");
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("时间,提问人,问题,匹配分,风险标签\n");
        for (Row r : rows) {
            sb.append(Texts.csv(r.s("created_at"))).append(',')
                    .append(Texts.csv(r.s("user_name"))).append(',')
                    .append(Texts.csv(r.s("question"))).append(',')
                    .append(Math.round(r.d("score") * 100)).append(',')
                    .append(Texts.csv(r.s("risk_tag"))).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
