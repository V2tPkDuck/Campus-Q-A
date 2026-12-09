package edu.nbu.campusqa.api;

import com.sun.net.httpserver.HttpExchange;
import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.core.HttpKit;
import edu.nbu.campusqa.core.Json;
import edu.nbu.campusqa.core.Row;
import edu.nbu.campusqa.core.Sessions;
import edu.nbu.campusqa.service.AuthService;
import edu.nbu.campusqa.service.KbService;
import edu.nbu.campusqa.service.QaService;
import edu.nbu.campusqa.service.StatsService;
import edu.nbu.campusqa.service.TicketService;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 路由与处理器：统一鉴权、统一错误、统一响应。
 * 接口清单与约定见 docs/03-接口与关键设计说明书.md。
 */
public final class Api {

    private final HttpKit.Router router = new HttpKit.Router();

    public Api() {
        routes();
    }

    public HttpKit.Router router() {
        return router;
    }

    private void routes() {
        router.get("/api/health", req -> Json.obj(
                "status", "ok",
                "app", Config.APP_NAME,
                "version", Config.APP_VERSION,
                "time", Config.now(),
                "db", Db.count("SELECT COUNT(*) AS n FROM kb_items") + " items"));

        router.get("/api/meta", req -> Json.obj(
                "app", Config.APP_NAME,
                "version", Config.APP_VERSION,
                "threshold", Config.matchThreshold,
                "categories", KbService.categories(),
                "demo", AuthService.demoAccounts()));

        router.post("/api/login", req -> {
            Map<String, Object> data = AuthService.login(req.str("username"), req.str("password"), clientIp(req.ex));
            String token = String.valueOf(data.get("token"));
            req.responseCookies.add(HttpKit.cookie(token, Config.SESSION_HOURS * 3600));
            return data;
        });

        router.get("/api/me", req -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("user", AuthService.publicUser(req.user));
            m.put("counts", req.user == null ? null : Json.obj(
                    "kb_pending", Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='pending_review'"),
                    "tickets_open", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status IN ('pending','accepted')"),
                    "my_tickets", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE user_id=? AND status IN ('pending','accepted','answered')", req.user.l("id"))));
            return m;
        });

        router.post("/api/logout", req -> {
            AuthService.logout(req.user);
            Sessions.revoke(req.token);
            req.responseCookies.add(HttpKit.clearCookie());
            return Json.obj("bye", true);
        });

        // ---------- 问答 ----------
        router.post("/api/ask", req -> QaService.ask(req.requireUser(), req.str("question"),
                req.str("channel", "qa")));
        router.post("/api/ask/feedback", req -> QaService.feedback(req.requireUser(),
                req.num("ask_id", 0), req.bool("useful")));
        router.get("/api/ask/logs", req -> QaService.myLogs(req.requireUser(), req.qInt("limit", 50)));
        router.get("/api/ask/summary", req -> QaService.mySummary(req.requireUser()));
        router.get("/api/faq/hot", req -> QaService.hotQuestions(req.qInt("limit", 6)));

        // ---------- 知识库 ----------
        router.get("/api/kb/categories", req -> KbService.categories());
        router.get("/api/kb/items", req -> KbService.list(req.requireUser(),
                req.q("status", "all"), req.qInt("category_id", 0), req.q("q", ""),
                req.qInt("page", 1), req.qInt("size", 20)));
        router.get("/api/kb/items/{id}", req -> KbService.detail(req.requireUser(), req.paramLong("id"), true));
        router.post("/api/kb/items", req -> KbService.create(req.requireUser(), req.body()));
        router.put("/api/kb/items/{id}", req -> KbService.update(req.requireUser(), req.paramLong("id"), req.body()));
        router.post("/api/kb/items/{id}/submit", req -> KbService.submit(req.requireUser(),
                req.paramLong("id"), req.num("version", -1)));
        router.post("/api/kb/items/{id}/review", req -> KbService.review(req.requireUser(),
                req.paramLong("id"), req.num("version", -1), req.str("action"), req.str("note")));
        router.post("/api/kb/items/{id}/archive", req -> KbService.archive(req.requireUser(),
                req.paramLong("id"), req.num("version", -1)));
        router.post("/api/kb/items/{id}/restore", req -> KbService.restore(req.requireUser(),
                req.paramLong("id"), req.num("version", -1)));
        router.get("/api/kb/items/{id}/revisions", req -> KbService.revisions(req.requireUser(), req.paramLong("id")));
        router.post("/api/kb/items/{id}/bookmark", req -> KbService.toggleBookmark(req.requireUser(), req.paramLong("id")));
        router.get("/api/bookmarks", req -> KbService.bookmarks(req.requireUser()));
        router.get("/api/kb/export.csv", req -> HttpKit.Res.download("text/csv; charset=utf-8",
                "知识库条目_" + Config.today() + ".csv", KbService.csv(req.requireUser())));

        // ---------- 工单 ----------
        router.get("/api/tickets", req -> TicketService.list(req.requireUser(),
                req.q("status", "all"), req.q("q", ""), "1".equals(req.q("mine", "0"))));
        router.post("/api/tickets", req -> TicketService.create(req.requireUser(), req.body()));
        router.get("/api/tickets/{id}", req -> TicketService.detail(req.requireUser(), req.paramLong("id")));
        router.post("/api/tickets/{id}/accept", req -> TicketService.accept(req.requireUser(), req.paramLong("id")));
        router.post("/api/tickets/{id}/answer", req -> TicketService.answer(req.requireUser(),
                req.paramLong("id"), req.str("answer")));
        router.post("/api/tickets/{id}/rate", req -> TicketService.rate(req.requireUser(), req.paramLong("id"),
                (int) req.num("rating", 0), req.str("comment", "")));
        router.post("/api/tickets/{id}/close", req -> TicketService.close(req.requireUser(), req.paramLong("id")));
        router.post("/api/tickets/{id}/cancel", req -> TicketService.cancel(req.requireUser(), req.paramLong("id")));
        router.post("/api/tickets/{id}/to-kb", req -> TicketService.toKnowledge(req.requireUser(), req.paramLong("id")));

        // ---------- 统计 ----------
        router.get("/api/stats/overview", req -> {
            req.requireRole("staff", "expert");
            return StatsService.overview();
        });
        router.get("/api/stats/missed.csv", req -> {
            req.requireRole("staff", "expert");
            return HttpKit.Res.download("text/csv; charset=utf-8",
                    "未命中清单_" + Config.today() + ".csv", StatsService.missedCsv());
        });

        router.get("/api/dashboard", req -> Json.obj(
                "kb", KbService.counts(),
                "tickets", TicketService.counts()));
    }

    private static String clientIp(HttpExchange ex) {
        String xff = ex.getRequestHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        return ex.getRemoteAddress() == null ? "-" : ex.getRemoteAddress().getAddress().getHostAddress();
    }

    /** 处理一次请求：路由 → 鉴权 → 业务 → 统一异常。 */
    public void handle(HttpExchange ex) throws IOException {
        HttpKit.Req req = new HttpKit.Req(ex);
        try {
            HttpKit.Match match = router.find(req.method, req.path);
            if (match != null) {
                req.pathParams.putAll(match.params);
                if (needAuth(req.path)) {
                    Long uid = Sessions.userId(req.token);
                    if (uid == null) throw HttpKit.unauthorized();
                    Row u = Db.one("SELECT * FROM users WHERE id = ?", uid);
                    if (u == null) throw HttpKit.unauthorized();
                    req.user = u;
                } else if ("/api/me".equals(req.path) && req.token != null) {
                    Long uid = Sessions.userId(req.token);
                    if (uid != null) req.user = Db.one("SELECT * FROM users WHERE id = ?", uid);
                }
                Object result = match.handler.handle(req);
                HttpKit.Res res = result instanceof HttpKit.Res r ? r : HttpKit.Res.json(result);
                HttpKit.send(ex, res, req.responseCookies);
                return;
            }

            if (req.path.startsWith("/api/")) {
                HttpKit.send(ex, HttpKit.Res.json(404, Json.obj("code", "not_found", "message", "接口不存在")),
                        req.responseCookies);
                return;
            }

            HttpKit.Res stat = HttpKit.serveStatic(req.path);
            if (stat != null) {
                HttpKit.send(ex, stat, List.of());
                return;
            }
            HttpKit.send(ex, new HttpKit.Res(404, "text/html; charset=utf-8",
                    "<h1>404</h1><p>页面不存在，<a href=\"/\">回到首页</a></p>".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    Map.of()), List.of());
        } catch (HttpKit.ApiError e) {
            Map<String, Object> body = Json.obj(
                    "ok", false,
                    "error", Json.obj("code", e.code, "message", e.getMessage()),
                    "details", e.details == null ? Json.obj() : e.details);
            HttpKit.send(ex, new HttpKit.Res(e.status, HttpKit.JSON_TYPE,
                    Json.write(body).getBytes(java.nio.charset.StandardCharsets.UTF_8), Map.of()), req.responseCookies);
        } catch (Db.DbException e) {
            e.printStackTrace();
            HttpKit.send(ex, HttpKit.Res.json(500, Json.obj("code", "db_error", "message", "数据库繁忙，请稍后重试")),
                    req.responseCookies);
        } catch (Exception e) {
            e.printStackTrace();
            HttpKit.send(ex, HttpKit.Res.json(500, Json.obj("code", "internal", "message", "系统开小差了，请稍后再试")),
                    req.responseCookies);
        }
    }

    private static boolean needAuth(String path) {
        return switch (path) {
            case "/api/health", "/api/meta", "/api/login", "/api/me" -> false;
            default -> true;
        };
    }
}
