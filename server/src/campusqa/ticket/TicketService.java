package campusqa.ticket;
import campusqa.kb.KbService;
import campusqa.platform.Audit;
import campusqa.platform.BusinessException;
import campusqa.platform.Config;
import campusqa.platform.Db;
import campusqa.platform.Json;
import campusqa.platform.Row;
import campusqa.platform.Texts;
import campusqa.qa.Retriever;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工单：五态状态机 pending → accepted → answered → closed，另有 cancelled 分支。
 * 并发控制用"条件 UPDATE + 影响行数"实现，两个老师同时答复只会有一个成功。
 */
public final class TicketService {

    private TicketService() {}

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TS_MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final String SELECT = """
            SELECT t.*, u.name AS user_name, c.name AS category_name, a.name AS assignee_name
            FROM tickets t
            LEFT JOIN users u ON u.id = t.user_id
            LEFT JOIN categories c ON c.id = t.category_id
            LEFT JOIN users a ON a.id = t.assignee_id
            """;

    public static String statusLabel(String s) {
        return switch (s) {
            case "pending" -> "待受理";
            case "accepted" -> "处理中";
            case "answered" -> "已答复";
            case "closed" -> "已关闭";
            case "cancelled" -> "已取消";
            default -> s;
        };
    }

    public static Map<String, Object> create(Row user, Map<String, Object> body) {
        String question = str(body.get("question"));
        if (question.length() < 8) throw BusinessException.bad("请把问题描述清楚，至少 8 个字");
        if (question.length() > 300) throw BusinessException.bad("问题不能超过 300 个字");
        long categoryId = num(body.get("category_id"), 0);
        if (categoryId > 0 && Db.one("SELECT id FROM categories WHERE id = ?", categoryId) == null) {
            throw BusinessException.bad("分类不存在");
        }
        String priority = "urgent".equals(str(body.get("priority"))) ? "urgent" : "normal";
        long askId = num(body.get("ask_id"), 0);

        long id = Db.tx(c -> {
            String code = nextCode(c);
            long newId = Db.insert(c, """
                    INSERT INTO tickets(code,user_id,question,category_id,status,priority,answer,rating_comment,
                      created_at,updated_at) VALUES(?,?,?,?, 'pending', ?, '', '', ?, ?)""",
                    code, user.l("id"), question, categoryId == 0 ? null : categoryId, priority,
                    Config.now(), Config.now());
            if (askId > 0) {
                int bound = Db.exec(c, "UPDATE asks SET ticket_id = ? WHERE id = ? AND user_id = ?",
                        newId, askId, user.l("id"));
                if (bound == 0) throw BusinessException.bad("提问记录不存在或不属于当前用户");
            }
            return newId;
        });
        Audit.log(user, "ticket.create", "ticket", id, question);
        return detail(user, id);
    }

    private static String nextCode(java.sql.Connection c) throws java.sql.SQLException {
        String prefix = "WX-" + Config.localDate().format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
        Row row = Db.one(c, "SELECT MAX(CAST(substr(code, 13) AS INTEGER)) AS mx FROM tickets WHERE code LIKE ?", prefix + "%");
        long next = (row == null || row.get("mx") == null ? 0 : row.l("mx")) + 1;
        return prefix + String.format("%04d", next);
    }

    public static Map<String, Object> list(Row user, String status, String q, boolean mine) {
        boolean student = user != null && "student".equals(user.s("role"));
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (student || mine) {
            where.add("t.user_id = ?");
            args.add(user.l("id"));
        }
        if (status != null && !status.isBlank() && !"all".equals(status)) {
            where.add("t.status = ?");
            args.add(status);
        }
        if (q != null && !q.isBlank()) {
            where.add("(t.question LIKE ? OR t.code LIKE ?)");
            args.add("%" + q.trim() + "%");
            args.add("%" + q.trim() + "%");
        }
        String cond = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
        List<Row> rows = Db.list(SELECT + cond + """
                 ORDER BY CASE t.status WHEN 'pending' THEN 0 WHEN 'accepted' THEN 1 WHEN 'answered' THEN 2 ELSE 3 END,
                          CASE t.priority WHEN 'urgent' THEN 0 ELSE 1 END,
                          t.created_at, t.id""", args.toArray());
        List<Object> items = new ArrayList<>();
        for (Row r : rows) items.add(ticketJson(r));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", items.size());
        m.put("items", items);
        m.put("counts", counts());
        return m;
    }

    public static Map<String, Object> detail(Row user, long id) {
        Row r = Db.one(SELECT + " WHERE t.id = ?", id);
        if (r == null) throw BusinessException.notFound("工单不存在");
        boolean staff = user != null && ("staff".equals(user.s("role")) || "expert".equals(user.s("role")));
        if (!staff && (user == null || (r.l("user_id") != user.l("id") && !"cancelled".equals(r.s("status"))))) {
            throw BusinessException.forbidden("只能查看自己的工单");
        }
        return ticketJson(r);
    }

    public static Map<String, Object> ticketJson(Row r) {
        String status = r.s("status");
        String base = r.s("created_at");
        String end = switch (status) {
            case "answered" -> r.s("answer_at");
            case "closed" -> r.s("closed_at");
            default -> null;
        };
        double hours = hours(base, end);
        boolean slow = ("pending".equals(status) || "accepted".equals(status)) && hours > Config.TICKET_SLOW_HOURS;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.l("id"));
        m.put("code", r.s("code"));
        m.put("user_id", r.l("user_id"));
        m.put("user_name", r.s("user_name"));
        m.put("question", r.s("question"));
        m.put("category_id", r.l("category_id"));
        m.put("category_name", r.s("category_name"));
        m.put("status", status);
        m.put("status_label", statusLabel(status));
        m.put("priority", r.s("priority"));
        m.put("priority_label", "urgent".equals(r.s("priority")) ? "紧急" : "普通");
        m.put("assignee_id", r.l("assignee_id"));
        m.put("assignee_name", r.s("assignee_name"));
        m.put("answer", r.s("answer"));
        m.put("answer_at", r.s("answer_at"));
        m.put("closed_at", r.s("closed_at"));
        m.put("rating", r.get("rating"));
        m.put("rating_comment", r.s("rating_comment"));
        m.put("kb_item_id", r.l("kb_item_id"));
        m.put("created_at", r.s("created_at"));
        m.put("updated_at", r.s("updated_at"));
        m.put("waiting_hours", Math.round(hours * 10) / 10.0);
        m.put("waiting_text", waitingText(status, hours));
        m.put("slow", slow);
        return m;
    }

    private static String waitingText(String status, double hours) {
        String span = hours >= 24 ? String.format("%.1f 天", hours / 24) : String.format("%.1f 小时", hours);
        return switch (status) {
            case "pending" -> "已等待 " + span;
            case "accepted" -> "处理中，已等待 " + span;
            case "answered" -> "已答复，用时 " + span;
            case "closed" -> "已办结，用时 " + span;
            default -> "已取消";
        };
    }

    public static Map<String, Object> accept(Row user, long id) {
        requireStaff(user);
        conditional(user, id, "pending", "accepted",
                "UPDATE tickets SET status='accepted', assignee_id=?, updated_at=? WHERE id=? AND status='pending'",
                "受理工单", user.l("id"));
        return detail(user, id);
    }

    public static Map<String, Object> answer(Row user, long id, String answer) {
        requireStaff(user);
        String a = answer == null ? "" : answer.trim();
        if (a.length() < 10) throw BusinessException.bad("答复至少 10 个字，请给出可执行的下一步");
        if (a.length() > 1000) throw BusinessException.bad("答复不能超过 1000 个字");
        conditional(user, id, "accepted", "answered",
                "UPDATE tickets SET status='answered', answer=?, answer_at=?, assignee_id=COALESCE(assignee_id, ?), updated_at=? WHERE id=? AND status='accepted'",
                "答复工单", a, Config.now(), user.l("id"));
        return detail(user, id);
    }

    public static Map<String, Object> rate(Row user, long id, int rating, String comment) {
        if (rating < 1 || rating > 5) throw BusinessException.bad("满意度必须是 1-5 星");
        Row t = Db.one("SELECT * FROM tickets WHERE id = ?", id);
        if (t == null) throw BusinessException.notFound("工单不存在");
        if (t.l("user_id") != user.l("id")) throw BusinessException.forbidden("只能评价自己的工单");
        int n = Db.exec("""
                UPDATE tickets SET status='closed', rating=?, rating_comment=?, closed_at=?, updated_at=?
                WHERE id=? AND status='answered'""",
                rating, comment == null ? "" : Texts.ellipsis(comment.trim(), 200), Config.now(), Config.now(), id);
        if (n == 0) throw BusinessException.conflict("只有已答复的工单可以评价", t.s("status"));
        Audit.log(user, "ticket.rate", "ticket", id, rating + " 星");
        return detail(user, id);
    }

    public static Map<String, Object> close(Row user, long id) {
        requireStaff(user);
        conditional(user, id, "answered", "closed",
                "UPDATE tickets SET status='closed', closed_at=?, updated_at=? WHERE id=? AND status='answered'",
                "关闭工单", Config.now());
        return detail(user, id);
    }

    public static Map<String, Object> cancel(Row user, long id) {
        Row t = Db.one("SELECT * FROM tickets WHERE id = ?", id);
        if (t == null) throw BusinessException.notFound("工单不存在");
        if (t.l("user_id") != user.l("id")) throw BusinessException.forbidden("只能取消自己的工单");
        int n = Db.exec("UPDATE tickets SET status='cancelled', updated_at=? WHERE id=? AND status='pending'", Config.now(), id);
        if (n == 0) throw BusinessException.conflict("只有待受理的工单可以取消", t.s("status"));
        Audit.log(user, "ticket.cancel", "ticket", id, "");
        return detail(user, id);
    }

    /** 把已答复工单沉淀成知识库草稿，避免同类问题反复人工回答。 */
    public static Map<String, Object> toKnowledge(Row user, long id) {
        requireStaff(user);
        Row t = Db.one("SELECT * FROM tickets WHERE id = ?", id);
        if (t == null) throw BusinessException.notFound("工单不存在");
        if (!"answered".equals(t.s("status")) && !"closed".equals(t.s("status"))) {
            throw BusinessException.conflict("只有已答复或已关闭的工单可以沉淀为知识", t.s("status"));
        }
        if (t.l("kb_item_id") > 0) throw BusinessException.conflict("该工单已经沉淀过知识条目", t.s("status"));
        String question = t.s("question");
        if (question.length() > 120) question = question.substring(0, 117) + "…";
        Row dup = Db.one("SELECT id FROM kb_items WHERE question = ?", question);
        if (dup != null) throw BusinessException.duplicate("知识库已有相同问题（编号 " + dup.l("id") + "）");
        final String q = question;
        long catId = t.l("category_id") == 0 ? 1L : t.l("category_id");
        long itemId = Db.tx(c -> {
            long newId = Db.insert(c, """
                    INSERT INTO kb_items(category_id,question,answer,steps,dept,channel,basis,tags,source_note,
                      status,version,author_id,views,helpful,unhelpful,created_at,updated_at)
                    VALUES(?,?,?,'',?, '', '', '', ?, 'draft', 1, ?, 0,0,0, ?, ?)""",
                    catId, q, t.s("answer"),
                    user.s("dept"), "由工单 " + t.s("code") + " 沉淀，待补充政策依据与公开来源",
                    user.l("id"), Config.now(), Config.now());
            Db.exec(c, "UPDATE tickets SET kb_item_id = ?, updated_at = ? WHERE id = ?", newId, Config.now(), id);
            return newId;
        });
        Retriever.invalidate();
        Audit.log(user, "ticket.to_kb", "kb_item", itemId, "来源工单 " + t.s("code"));
        return KbService.detail(user, itemId, false);
    }

    private static void conditional(Row user, long id, String from, String to, String sql, String note, Object... extra) {
        Row t = Db.one("SELECT status FROM tickets WHERE id = ?", id);
        if (t == null) throw BusinessException.notFound("工单不存在");
        if (!from.equals(t.s("status"))) throw BusinessException.conflict("当前状态不能执行该操作", t.s("status"));
        List<Object> args = new ArrayList<>();
        for (Object o : extra) args.add(o);
        args.add(Config.now());
        args.add(id);
        int n = Db.exec(sql, args.toArray());
        if (n == 0) {
            Row now = Db.one("SELECT status FROM tickets WHERE id = ?", id);
            throw BusinessException.conflict("工单状态已被他人更新，请刷新后重试", now == null ? null : now.s("status"));
        }
        Audit.log(user, "ticket." + to, "ticket", id, note);
    }

    public static Map<String, Object> counts() {
        return Json.obj(
                "pending", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status='pending'"),
                "accepted", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status='accepted'"),
                "answered", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status='answered'"),
                "closed", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status='closed'"),
                "cancelled", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status='cancelled'"));
    }

    private static void requireStaff(Row user) {
        if (user == null) throw BusinessException.unauthorized();
        if (!"staff".equals(user.s("role")) && !"expert".equals(user.s("role"))) {
            throw BusinessException.forbidden("只有业务老师或审核专家可以处理工单");
        }
    }

    private static double hours(String from, String to) {
        LocalDateTime start = parse(from);
        LocalDateTime end = to == null || to.isBlank() ? Config.localNow() : parse(to);
        if (start == null) return 0;
        double h = Duration.between(start, end).toMinutes() / 60.0;
        return Math.max(0, h);
    }

    private static LocalDateTime parse(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDateTime.parse(s.length() >= 19 ? s.substring(0, 19) : s,
                    s.length() >= 19 ? TS : TS_MIN);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static long num(Object v, long def) {
        if (v instanceof Number n) return n.longValue();
        if (v == null) return def;
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
