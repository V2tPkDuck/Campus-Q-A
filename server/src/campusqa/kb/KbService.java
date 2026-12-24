package campusqa.kb;
import campusqa.platform.Audit;
import campusqa.platform.BusinessException;
import campusqa.platform.Config;
import campusqa.platform.Db;
import campusqa.platform.Json;
import campusqa.platform.Row;
import campusqa.platform.Texts;
import campusqa.qa.Retriever;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识库：四态状态机 draft → pending_review → published → archived，交叉审核，乐观并发。
 */
public final class KbService {

    private KbService() {}

    private static final String SELECT = """
            SELECT i.*, c.name AS category_name, a.name AS author_name, r.name AS reviewer_name,
                   (SELECT COUNT(*) FROM bookmarks b WHERE b.item_id = i.id AND b.user_id = ?) AS bookmarked
            FROM kb_items i
            LEFT JOIN categories c ON c.id = i.category_id
            LEFT JOIN users a ON a.id = i.author_id
            LEFT JOIN users r ON r.id = i.reviewer_id
            """;

    public static String statusLabel(String status) {
        return switch (status) {
            case "draft" -> "草稿";
            case "pending_review" -> "待审核";
            case "published" -> "已发布";
            case "archived" -> "已归档";
            default -> status;
        };
    }

    public static List<Object> categories() {
        List<Row> rows = Db.list("""
                SELECT c.*, (SELECT COUNT(*) FROM kb_items i WHERE i.category_id = c.id AND i.status = 'published') AS published
                FROM categories c ORDER BY c.sort_no""");
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Json.obj("id", r.l("id"), "name", r.s("name"), "slug", r.s("slug"),
                    "description", r.s("description"), "count", r.l("published")));
        }
        return out;
    }

    public static Map<String, Object> list(Row user, String status, long categoryId, String q, int page, int size) {
        boolean student = user == null || "student".equals(user.s("role"));
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (student) {
            where.add("i.status = 'published'");
        } else if (status != null && !status.isBlank() && !"all".equals(status)) {
            where.add("i.status = ?");
            args.add(status);
        }
        if (categoryId > 0) {
            where.add("i.category_id = ?");
            args.add(categoryId);
        }
        if (q != null && !q.isBlank()) {
            where.add("(i.question LIKE ? OR i.answer LIKE ? OR i.tags LIKE ?)");
            String like = "%" + q.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        String cond = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
        long total = Db.count("SELECT COUNT(*) AS n FROM kb_items i" + cond, args.toArray());

        int p = Math.max(1, page);
        int s = Math.max(1, Math.min(size, 100));
        List<Object> qArgs = new ArrayList<>();
        qArgs.add(user == null ? 0L : user.l("id"));
        qArgs.addAll(args);
        qArgs.add(s);
        qArgs.add((p - 1) * s);
        List<Row> rows = Db.list(SELECT + cond + """
                 ORDER BY CASE i.status WHEN 'pending_review' THEN 0 WHEN 'draft' THEN 1 WHEN 'published' THEN 2 ELSE 3 END,
                          i.updated_at DESC, i.id LIMIT ? OFFSET ?""", qArgs.toArray());
        List<Object> items = new ArrayList<>();
        for (Row r : rows) items.add(itemJson(r));
        return Json.obj("total", total, "page", p, "size", s, "items", items);
    }

    public static Map<String, Object> detail(Row user, long id, boolean countView) {
        Row r = Db.one(SELECT + " WHERE i.id = ?", user == null ? 0L : user.l("id"), id);
        if (r == null) throw BusinessException.notFound("知识条目不存在");
        boolean privileged = user != null && ("staff".equals(user.s("role")) || "expert".equals(user.s("role")));
        if (!"published".equals(r.s("status")) && !privileged) throw BusinessException.notFound("知识条目不存在");
        if (countView && !privileged) Db.exec("UPDATE kb_items SET views = views + 1 WHERE id = ?", id);
        return itemJson(r);
    }

    public static Map<String, Object> itemJson(Row r) {
        long views = r.l("views");
        long helpful = r.l("helpful");
        long unhelpful = r.l("unhelpful");
        double rate = views <= 0 ? 0 : Math.round((helpful * 100.0 / Math.max(1, helpful + unhelpful)) * 10) / 10.0;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.l("id"));
        m.put("category_id", r.l("category_id"));
        m.put("category_name", r.s("category_name"));
        m.put("question", r.s("question"));
        m.put("answer", r.s("answer"));
        m.put("steps", Texts.splitLines(r.s("steps")));
        m.put("dept", r.s("dept"));
        m.put("channel", r.s("channel"));
        m.put("basis", r.s("basis"));
        m.put("tags", Texts.splitList(r.s("tags")));
        m.put("source_note", r.s("source_note"));
        m.put("status", r.s("status"));
        m.put("status_label", statusLabel(r.s("status")));
        m.put("version", r.l("version"));
        m.put("author_name", r.s("author_name"));
        m.put("reviewer_name", r.s("reviewer_name"));
        m.put("review_note", r.s("review_note"));
        m.put("created_at", r.s("created_at"));
        m.put("updated_at", r.s("updated_at"));
        m.put("published_at", r.s("published_at"));
        m.put("views", views);
        m.put("helpful", helpful);
        m.put("unhelpful", unhelpful);
        m.put("helpful_rate", rate);
        m.put("bookmarked", r.b("bookmarked"));
        return m;
    }

    public static Map<String, Object> create(Row user, Map<String, Object> body) {
        requireEditor(user);
        Fields f = validate(body, 0);
        long id = Db.tx(c -> {
            long newId = Db.insert(c, """
                    INSERT INTO kb_items(category_id,question,answer,steps,dept,channel,basis,tags,source_note,
                      status,version,author_id,views,helpful,unhelpful,created_at,updated_at)
                    VALUES(?,?,?,?,?,?,?,?,?,'draft',1,?,0,0,0,?,?)""",
                    f.categoryId, f.question, f.answer, f.steps, f.dept, f.channel, f.basis, f.tags, f.source,
                    user.l("id"), Config.now(), Config.now());
            revision(c, newId, 1, "create", f.question, user.l("id"), "创建草稿");
            return newId;
        });
        Retriever.invalidate();
        Audit.log(user, "kb.create", "kb_item", id, f.question);
        return detail(user, id, false);
    }

    public static Map<String, Object> update(Row user, long id, Map<String, Object> body) {
        requireEditor(user);
        Fields f = validate(body, id);
        long version = num(body.get("version"), -1);
        if (version < 0) throw BusinessException.bad("缺少 version，无法判断是否被他人修改");
        int changed = Db.tx(c -> {
            Row cur = Db.one(c, "SELECT status FROM kb_items WHERE id = ?", id);
            if (cur == null) throw BusinessException.notFound("知识条目不存在");
            String st = cur.s("status");
            if (!"draft".equals(st) && !"pending_review".equals(st)) {
                throw BusinessException.conflict("已发布或已归档的条目不能直接修改，请先归档再恢复为草稿", st);
            }
            int n = Db.exec(c, """
                    UPDATE kb_items SET category_id=?, question=?, answer=?, steps=?, dept=?, channel=?, basis=?,
                      tags=?, source_note=?, version=version+1, updated_at=?
                    WHERE id=? AND version=? AND status IN ('draft','pending_review')""",
                    f.categoryId, f.question, f.answer, f.steps, f.dept, f.channel, f.basis, f.tags, f.source,
                    Config.now(), id, version);
            if (n == 0) {
                String now = Db.one(c, "SELECT status FROM kb_items WHERE id = ?", id).s("status");
                throw BusinessException.conflict("条目已被他人修改，请刷新后重试", now);
            }
            long newVersion = Db.one(c, "SELECT version FROM kb_items WHERE id = ?", id).l("version");
            revision(c, id, newVersion, "update", f.question, user.l("id"), "修改内容");
            return n;
        });
        Retriever.invalidate();
        Audit.log(user, "kb.update", "kb_item", id, "第 " + version + " 版 → 新版本");
        return detail(user, id, false);
    }

    public static Map<String, Object> submit(Row user, long id, long version) {
        requireEditor(user);
        transition(user, id, version, "draft", "pending_review", "提交审核", true);
        return detail(user, id, false);
    }

    public static Map<String, Object> review(Row user, long id, long version, String action, String note) {
        if (user == null || !"expert".equals(user.s("role"))) throw BusinessException.forbidden("只有审核专家可以审核条目");
        if (!"approve".equals(action) && !"reject".equals(action)) throw BusinessException.bad("action 只能是 approve 或 reject");
        if ("reject".equals(action) && Texts.blank(note)) throw BusinessException.bad("驳回时需要填写审核意见");
        Db.tx(c -> {
            Row item = Db.one(c, "SELECT * FROM kb_items WHERE id = ?", id);
            if (item == null) throw BusinessException.notFound("知识条目不存在");
            if (item.l("author_id") == user.l("id")) throw BusinessException.crossReview();
            if (!"pending_review".equals(item.s("status"))) {
                throw BusinessException.conflict("只有待审核条目可以审核", item.s("status"));
            }
            String next = "approve".equals(action) ? "published" : "draft";
            int n = Db.exec(c, """
                    UPDATE kb_items SET status=?, reviewer_id=?, review_note=?, version=version+1, updated_at=?,
                      published_at=CASE WHEN ?='published' THEN ? ELSE published_at END
                    WHERE id=? AND version=? AND status='pending_review'""",
                    next, user.l("id"), note == null ? "" : note, Config.now(), next, Config.now(), id, version);
            if (n == 0) {
                Row now = Db.one(c, "SELECT status FROM kb_items WHERE id = ?", id);
                throw BusinessException.conflict("条目状态已变化，请刷新后重试", now == null ? null : now.s("status"));
            }
            long newVersion = Db.one(c, "SELECT version FROM kb_items WHERE id = ?", id).l("version");
            revision(c, id, newVersion, "review." + action, item.s("question"), user.l("id"), note == null ? "" : note);
            return n;
        });
        Retriever.invalidate();
        Audit.log(user, "kb.review." + action, "kb_item", id, "意见：" + (note == null ? "" : note));
        return detail(user, id, false);
    }

    public static Map<String, Object> archive(Row user, long id, long version) {
        requireEditor(user);
        transition(user, id, version, "published", "archived", "归档", false);
        return detail(user, id, false);
    }

    public static Map<String, Object> restore(Row user, long id, long version) {
        requireEditor(user);
        transition(user, id, version, "archived", "draft", "恢复为草稿", false);
        return detail(user, id, false);
    }

    private static void transition(Row user, long id, long version, String from, String to, String note, boolean checkAuthor) {
        Db.tx(c -> {
            Row item = Db.one(c, "SELECT * FROM kb_items WHERE id = ?", id);
            if (item == null) throw BusinessException.notFound("知识条目不存在");
            if (!from.equals(item.s("status"))) {
                throw BusinessException.conflict("当前状态不能执行该操作", item.s("status"));
            }
            if (checkAuthor && item.l("author_id") != user.l("id") && !"expert".equals(user.s("role"))) {
                throw BusinessException.forbidden("只能提交自己创建的条目");
            }
            int n = Db.exec(c, "UPDATE kb_items SET status=?, version=version+1, updated_at=? WHERE id=? AND version=? AND status=?",
                    to, Config.now(), id, version, from);
            if (n == 0) throw BusinessException.conflict("条目已被他人修改，请刷新后重试", item.s("status"));
            long newVersion = Db.one(c, "SELECT version FROM kb_items WHERE id = ?", id).l("version");
            revision(c, id, newVersion, note, item.s("question"), user.l("id"), note);
            return n;
        });
        Retriever.invalidate();
        Audit.log(user, "kb." + to, "kb_item", id, note);
    }

    public static List<Object> revisions(Row user, long id) {
        requireEditor(user);
        List<Row> rows = Db.list("""
                SELECT r.*, u.name AS editor_name FROM kb_revisions r
                LEFT JOIN users u ON u.id = r.editor_id
                WHERE r.item_id = ? ORDER BY r.id DESC""", id);
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Json.obj("id", r.l("id"), "version", r.l("version"), "action", r.s("action"),
                    "editor_name", r.s("editor_name"), "note", r.s("note"), "created_at", r.s("created_at")));
        }
        return out;
    }

    public static Map<String, Object> toggleBookmark(Row user, long id) {
        Row item = Db.one("SELECT id, status FROM kb_items WHERE id = ?", id);
        if (item == null || !"published".equals(item.s("status"))) {
            throw BusinessException.notFound("知识条目不存在");
        }
        Row exists = Db.one("SELECT 1 AS x FROM bookmarks WHERE user_id = ? AND item_id = ?", user.l("id"), id);
        if (exists == null) {
            Db.exec("INSERT INTO bookmarks(user_id,item_id,created_at) VALUES(?,?,?)", user.l("id"), id, Config.now());
        } else {
            Db.exec("DELETE FROM bookmarks WHERE user_id = ? AND item_id = ?", user.l("id"), id);
        }
        return Json.obj("bookmarked", exists == null);
    }

    public static List<Object> bookmarks(Row user) {
        List<Row> rows = Db.list(SELECT + """
                 JOIN bookmarks bm ON bm.item_id = i.id AND bm.user_id = ?
                 WHERE i.status = 'published' ORDER BY bm.created_at DESC, i.id""", user.l("id"), user.l("id"));
        List<Object> out = new ArrayList<>();
        for (Row r : rows) out.add(itemJson(r));
        return out;
    }

    public static Map<String, Object> counts() {
        long pending = Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='pending_review'");
        long draft = Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='draft'");
        long published = Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='published'");
        long archived = Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='archived'");
        return Json.obj("pending_review", pending, "draft", draft, "published", published, "archived", archived);
    }

    public static byte[] csv(Row user) {
        requireEditor(user);
        List<Row> rows = Db.list("""
                SELECT i.id, c.name AS category, i.question, i.status, i.version, i.dept, i.updated_at,
                       i.views, i.helpful, i.unhelpful, i.source_note
                FROM kb_items i LEFT JOIN categories c ON c.id = i.category_id
                ORDER BY i.id""");
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("编号,分类,问题,状态,版本,责任部门,更新时间,浏览量,有用,没用,来源\n");
        for (Row r : rows) {
            sb.append(r.l("id")).append(',')
                    .append(Texts.csv(r.s("category"))).append(',')
                    .append(Texts.csv(r.s("question"))).append(',')
                    .append(statusLabel(r.s("status"))).append(',')
                    .append(r.l("version")).append(',')
                    .append(Texts.csv(r.s("dept"))).append(',')
                    .append(Texts.csv(r.s("updated_at"))).append(',')
                    .append(r.l("views")).append(',')
                    .append(r.l("helpful")).append(',')
                    .append(r.l("unhelpful")).append(',')
                    .append(Texts.csv(r.s("source_note"))).append('\n');
        }
        return sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void requireEditor(Row user) {
        if (user == null) throw BusinessException.unauthorized();
        String role = user.s("role");
        if (!"staff".equals(role) && !"expert".equals(role)) throw BusinessException.forbidden("只有业务老师或审核专家可以维护知识库");
    }

    private record Fields(long categoryId, String question, String answer, String steps, String dept,
                          String channel, String basis, String tags, String source) {}

    private static Fields validate(Map<String, Object> body, long excludeId) {
        long categoryId = num(body.get("category_id"), 0);
        if (categoryId <= 0) throw BusinessException.bad("请选择分类");
        if (Db.one("SELECT id FROM categories WHERE id = ?", categoryId) == null) throw BusinessException.bad("分类不存在");

        String question = str(body.get("question"));
        if (question.length() < 6) throw BusinessException.bad("问题至少 6 个字");
        if (question.length() > 120) throw BusinessException.bad("问题不能超过 120 个字");

        String answer = str(body.get("answer"));
        if (answer.length() < 30) throw BusinessException.bad("答复至少 30 个字，请写清楚条件和办理方式");
        if (answer.length() > 2000) throw BusinessException.bad("答复不能超过 2000 个字");

        Row dup = Db.one("SELECT id FROM kb_items WHERE question = ? AND id <> ?", question, excludeId);
        if (dup != null) throw BusinessException.duplicate("知识库里已经有同样的问题（编号 " + dup.l("id") + "）");

        String steps = str(body.get("steps"));
        if (steps.length() > 1200) throw BusinessException.bad("办理步骤不能超过 1200 个字");
        String dept = str(body.get("dept"));
        if (dept.length() > 60) throw BusinessException.bad("责任部门不能超过 60 个字");
        String channel = str(body.get("channel"));
        if (channel.length() > 80) throw BusinessException.bad("办理渠道不能超过 80 个字");
        String basis = str(body.get("basis"));
        if (basis.length() > 200) throw BusinessException.bad("政策依据不能超过 200 个字");
        String tags = str(body.get("tags"));
        if (tags.length() > 120) throw BusinessException.bad("关键词不能超过 120 个字");
        String source = str(body.get("source_note"));
        if (source.length() > 400) throw BusinessException.bad("来源说明不能超过 400 个字");
        if (source.isEmpty()) source = "教学模拟整理：以责任部门当年通知为准";
        return new Fields(categoryId, question, answer, steps, dept, channel, basis, tags, source);
    }

    private static void revision(Connection c, long itemId, long version, String action, String question,
                                 long editorId, String note) throws SQLException {
        String snapshot = Json.write(Json.obj("question", question, "version", version, "action", action));
        Db.exec(c, """
                INSERT INTO kb_revisions(item_id,version,action,snapshot,editor_id,note,created_at)
                VALUES(?,?,?,?,?,?,?)""", itemId, version, action, snapshot, editorId, note == null ? "" : note, Config.now());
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
