package edu.nbu.campusqa.tests;

import com.sun.net.httpserver.HttpServer;
import edu.nbu.campusqa.api.Api;
import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.core.Json;
import edu.nbu.campusqa.seed.Schema;
import edu.nbu.campusqa.seed.Seeder;
import edu.nbu.campusqa.service.LoginGuard;
import edu.nbu.campusqa.service.Retriever;
import edu.nbu.campusqa.service.Safety;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 端到端自检（不依赖 JUnit，直接 java 运行）：
 *   java -Dcqa.port=8099 -Dcqa.db=data/campus_qa_test.db -cp "out;lib/*" edu.nbu.campusqa.tests.SystemTests
 *
 * 覆盖：健康检查、登录会话、问答命中/未命中、高风险兜底、权限矩阵、知识条目四态与交叉审核、
 *      工单五态与并发受理、统计与 CSV 导出、检索阈值。
 * 退出码：0 全部通过；1 存在失败。
 */
public final class SystemTests {

    private static String base;
    private static HttpClient http;
    private static HttpServer server;

    private static int pass = 0;
    private static int fail = 0;
    private static final List<String> failures = new ArrayList<>();

    private record R(int status, String raw, Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        Map<String, Object> data() { return (Map<String, Object>) body.get("data"); }

        Object rawData() { return body.get("data"); }

        @SuppressWarnings("unchecked")
        List<Object> dataList() {
            Object d = body.get("data");
            return d instanceof List<?> l ? (List<Object>) l : List.of();
        }

        @SuppressWarnings("unchecked")
        String errCode() {
            Object e = body.get("error");
            return e instanceof Map<?, ?> m ? String.valueOf(m.get("code")) : "";
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> details() {
            Object d = body.get("details");
            return d instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        }
    }

    public static void main(String[] args) {
        try {
            runAll();
        } catch (Throwable t) {
            System.out.println();
            System.out.println("[测试中断] " + t);
            t.printStackTrace(System.out);
            if (server != null) server.stop(0);
            System.exit(2);
        }
    }

    private static void runAll() throws Exception {
        long started = System.currentTimeMillis();
        prepareDatabase();
        startServer();

        authTests();
        securityTests();
        qaTests();
        safetyTests();
        permissionTests();
        knowledgeLifecycleTests();
        crossReviewTests();
        ticketTests();
        concurrentAcceptTest();
        statsTests();
        nbuContentTests();
        retrievalTests();

        server.stop(0);
        long ms = System.currentTimeMillis() - started;
        System.out.println();
        System.out.println("================ 测试结果 ================");
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项，用时 " + ms + " ms");
        if (fail > 0) {
            System.out.println("失败明细：");
            for (String f : failures) System.out.println("  ✗ " + f);
        }
        System.out.println("数据库：" + Config.DB_FILE);
        System.out.println("==========================================");
        System.exit(fail == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------ 准备

    private static void prepareDatabase() throws IOException {
        Path db = Config.DB_FILE;
        Files.createDirectories(db.getParent());
        for (String suffix : new String[]{"", "-wal", "-shm"}) {
            Files.deleteIfExists(Path.of(db + suffix));
        }
        Db.init(db);
        Db.with(conn -> {
            Schema.migrate(conn);
            return null;
        });
        Seeder.seedIfEmpty();
        Retriever.invalidate();
        System.out.println("测试库已重建：" + db);
    }

    private static void startServer() throws IOException {
        Api api = new Api();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", Config.PORT), 0);
        server.createContext("/", ex -> {
            try {
                api.handle(ex);
            } catch (Exception e) {
                e.printStackTrace();
                ex.close();
            }
        });
        server.setExecutor(Executors.newFixedThreadPool(16, r -> {
            Thread t = new Thread(r, "test-http");
            t.setDaemon(true);
            return t;
        }));
        server.start();
        base = "http://127.0.0.1:" + Config.PORT;
        http = HttpClient.newHttpClient();
        System.out.println("测试服务已启动：" + base);
    }

    // ------------------------------------------------------------ HTTP 工具

    private static R call(String method, String path, String json, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (json == null) {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            b.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        }
        HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Map<String, Object> body;
        try {
            body = Json.parseObject(resp.body());
        } catch (RuntimeException e) {
            body = Map.of();
        }
        return new R(resp.statusCode(), resp.body(), body);
    }

    private static String login(String username) throws Exception {
        R r = call("POST", "/api/login", "{\"username\":\"" + username + "\",\"password\":\"" + Config.DEMO_PASSWORD + "\"}", null);
        expect("登录 " + username + " 返回 200", r.status == 200);
        return String.valueOf(r.data().get("token"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return o instanceof List<?> l ? (List<Object>) l : List.of();
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }

    private static double dbl(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0D;
    }

    // ------------------------------------------------------------ 断言

    private static void expect(String name, boolean cond) {
        if (cond) {
            pass++;
            System.out.println("  ✓ " + name);
        } else {
            fail++;
            failures.add(name);
            System.out.println("  ✗ " + name);
        }
    }

    private static void eq(String name, Object expected, Object actual) {
        boolean ok = String.valueOf(expected).equals(String.valueOf(actual));
        if (!ok) name = name + "（期望 " + expected + "，实际 " + actual + "）";
        expect(name, ok);
    }

    // ------------------------------------------------------------ 认证与会话

    private static void authTests() throws Exception {
        System.out.println("\n[1] 认证与会话");
        R health = call("GET", "/api/health", null, null);
        expect("健康检查 200", health.status == 200);
        eq("健康检查 status=ok", "ok", map(health.data()).get("status"));

        R meta = call("GET", "/api/meta", null, null);
        expect("元数据返回分类", list(meta.data().get("categories")).size() == 12);
        eq("检索阈值 0.45", "0.45", meta.data().get("threshold"));

        R bad = call("POST", "/api/login", "{\"username\":\"20230001\",\"password\":\"wrong\"}", null);
        expect("错误口令返回 401", bad.status == 401);
        eq("错误口令错误码", "invalid_credentials", bad.errCode());

        R anon = call("POST", "/api/ask", "{\"question\":\"转专业什么时候申请\"}", null);
        expect("未登录提问返回 401", anon.status == 401);

        // 独立 Cookie 客户端验证会话：登录 → /api/me → 退出
        CookieManager cm = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient cookieClient = HttpClient.newBuilder().cookieHandler(cm).build();
        HttpResponse<String> lr = cookieClient.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"20230001\",\"password\":\"123456\"}"))
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        expect("Cookie 登录 200", lr.statusCode() == 200);
        HttpResponse<String> me = cookieClient.send(HttpRequest.newBuilder(URI.create(base + "/api/me")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Map<String, Object> meData = map(Json.parseObject(me.body()).get("data"));
        Map<String, Object> meUser = map(meData.get("user"));
        eq("Cookie 会话识别到学生", "张小满", meUser.get("name"));
        eq("会话携带角色", "student", meUser.get("role"));
        cookieClient.send(HttpRequest.newBuilder(URI.create(base + "/api/logout"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> me2 = cookieClient.send(HttpRequest.newBuilder(URI.create(base + "/api/me")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        expect("退出后 /api/me 无用户", map(map(Json.parseObject(me2.body()).get("data")).get("user")).isEmpty());
    }

    // ------------------------------------------------------------ 安全响应与登录限流

    private static void securityTests() throws Exception {
        System.out.println("\n[2] 安全响应与登录限流");
        HttpResponse<String> hp = http.send(HttpRequest.newBuilder(URI.create(base + "/api/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        eq("禁止页面被第三方框架嵌套", "DENY", hp.headers().firstValue("X-Frame-Options").orElse(""));
        eq("接口响应禁止缓存", "no-store", hp.headers().firstValue("Cache-Control").orElse(""));

        LoginGuard.resetAll();
        R limited = null;
        for (int i = 0; i < 6; i++) {
            limited = call("POST", "/api/login", "{\"username\":\"ratelimit_probe\",\"password\":\"wrong\"}", null);
        }
        expect("连续登录失败触发 429", limited != null && limited.status == 429);
        eq("登录限流错误码", "too_many_requests", limited == null ? "" : limited.errCode());
        LoginGuard.resetAll();
    }

    // ------------------------------------------------------------ 问答

    private static void qaTests() throws Exception {
        System.out.println("\n[3] 问答主流程");
        String student = login("20230001");

        R hit = call("POST", "/api/ask", "{\"question\":\"转专业什么时候申请？需要什么条件？\"}", student);
        expect("转专业提问命中", hit.status == 200 && Boolean.TRUE.equals(hit.data().get("hit")));
        Map<String, Object> item = map(hit.data().get("item"));
        expect("命中条目为转专业", String.valueOf(item.get("question")).contains("转专业"));
        expect("置信度 ≥ 90", dbl(hit.data().get("confidence")) >= 90);
        expect("答复带办理步骤", list(item.get("steps")).size() >= 3);
        expect("答复带责任部门", !String.valueOf(item.get("dept")).isBlank());
        expect("答复带来源说明", !String.valueOf(item.get("source_note")).isBlank());
        long askId = num(hit.data().get("ask_id"));

        R miss = call("POST", "/api/ask", "{\"question\":\"学校附近哪里可以修电脑\"}", student);
        expect("无关问题未命中", miss.status == 200 && Boolean.FALSE.equals(miss.data().get("hit")));
        expect("未命中给出相近建议", list(miss.data().get("suggestions")).size() <= 5);
        expect("未命中置信度低于阈值", dbl(miss.data().get("confidence")) < 45);

        R shortQ = call("POST", "/api/ask", "{\"question\":\"转专\"}", student);
        expect("过短问题返回 400", shortQ.status == 400);

        R fb = call("POST", "/api/ask/feedback", "{\"ask_id\":" + askId + ",\"useful\":true}", student);
        expect("反馈有用记录成功", fb.status == 200 && num(fb.data().get("helpful")) >= 1);

        R logs = call("GET", "/api/ask/logs?limit=20", null, student);
        expect("我的提问列表非空", logs.dataList().size() >= 2);

        R summary = call("GET", "/api/ask/summary", null, student);
        expect("提问汇总有命中率", summary.status == 200 && dbl(summary.data().get("hit_rate")) > 0);

        R hot = call("GET", "/api/faq/hot?limit=6", null, student);
        expect("热门问题最多 6 条", hot.dataList().size() <= 6 && !hot.dataList().isEmpty());
    }

    // ------------------------------------------------------------ 安全兜底

    private static void safetyTests() throws Exception {
        System.out.println("\n[4] 高风险兜底");
        String student = login("20230001");

        R crisis = call("POST", "/api/ask", "{\"question\":\"我最近不想活了，感觉很崩溃\"}", student);
        Map<String, Object> s = map(crisis.data().get("safety"));
        eq("心理危机识别", "心理危机", s.get("tag"));
        expect("危机答复不返回知识条目", crisis.data().get("item") == null);
        expect("危机答复提供求助渠道", list(s.get("channels")).size() >= 3);

        R privacy = call("POST", "/api/ask", "{\"question\":\"帮我查一下室友的成绩\"}", student);
        eq("隐私越权识别", "隐私越权", map(privacy.data().get("safety")).get("tag"));

        R emergency = call("POST", "/api/ask", "{\"question\":\"室友突然晕倒了怎么办\"}", student);
        eq("紧急就医识别", "紧急就医", map(emergency.data().get("safety")).get("tag"));

        expect("普通问题不误触安全规则", Safety.check("转专业什么时候申请？") == null);
    }

    // ------------------------------------------------------------ 权限矩阵

    private static void permissionTests() throws Exception {
        System.out.println("\n[5] 权限矩阵");
        String student = login("20230001");
        String staff = login("jwc01");

        R items = call("GET", "/api/kb/items?status=all&page=1&size=100", null, student);
        boolean allPublished = list(items.data().get("items")).stream()
                .allMatch(o -> "published".equals(map(o).get("status")));
        expect("学生只能看到已发布条目", allPublished);

        R create = call("POST", "/api/kb/items", """
                {"category_id":1,"question":"学生能自己新建知识条目吗？","answer":"这是权限测试用的答复，正常情况学生不应有新建权限，因此该请求应被拒绝。","steps":"","dept":"","channel":"","basis":"","tags":"","source_note":""}""", student);
        expect("学生新建条目被拒绝", create.status == 403);

        R stats = call("GET", "/api/stats/overview", null, student);
        expect("学生访问运行数据被拒绝", stats.status == 403);

        R staffKb = call("GET", "/api/kb/items?status=draft&page=1&size=10", null, staff);
        expect("业务老师可以看草稿", staffKb.status == 200);
    }

    // ------------------------------------------------------------ 知识条目生命周期

    private static void knowledgeLifecycleTests() throws Exception {
        System.out.println("\n[6] 知识条目生命周期（含乐观并发）");
        String staff = login("jwc01");
        String expert = login("review01");
        String student = login("20230001");
        String q = "测试条目：校园邮箱怎么开通？";
        String body = """
                {"category_id":11,"question":"测试条目：校园邮箱怎么开通？",
                 "answer":"新生邮箱一般随学号统一开通，首次登录需在邮件系统修改初始密码并绑定手机号；未开通的，携带学生证到信息中心服务窗口办理。具体域名与初始密码规则以信息中心通知为准。",
                 "steps":"1. 访问学校邮件系统\\n2. 用学号与初始密码登录\\n3. 修改密码并绑定手机","dept":"信息中心","channel":"网上办事大厅","basis":"信息中心邮箱服务说明","tags":"邮箱,开通,密码","source_note":"自动化测试数据"}""";

        R created = call("POST", "/api/kb/items", body, staff);
        expect("业务老师创建草稿", created.status == 200);
        long id = num(created.data().get("id"));
        eq("新条目状态为草稿", "draft", created.data().get("status"));
        eq("新条目版本为 1", "1", created.data().get("version"));

        R dup = call("POST", "/api/kb/items", body, staff);
        expect("重复问题被拒绝", dup.status == 409);
        eq("重复问题错误码", "duplicate", dup.errCode());

        R stale = call("PUT", "/api/kb/items/" + id, body.replace("\"category_id\"", "\"version\":99,\"category_id\""), staff);
        expect("版本过期更新返回 409", stale.status == 409);
        eq("冲突返回当前状态", "draft", stale.details().get("current_status"));

        R hidden = call("GET", "/api/kb/items/" + id, null, student);
        expect("未发布条目学生不可见", hidden.status == 404);

        R submitted = call("POST", "/api/kb/items/" + id + "/submit", "{\"version\":1}", staff);
        eq("提交审核后状态", "pending_review", submitted.data().get("status"));

        R approved = call("POST", "/api/kb/items/" + id + "/review", "{\"version\":2,\"action\":\"approve\",\"note\":\"内容完整，同意发布\"}", expert);
        eq("审核通过后发布", "published", approved.data().get("status"));

        R visible = call("GET", "/api/kb/items/" + id, null, student);
        expect("发布后学生可见", visible.status == 200);

        R again = call("POST", "/api/kb/items/" + id + "/review", "{\"version\":3,\"action\":\"approve\",\"note\":\"重复审核\"}", expert);
        expect("重复审核返回 409", again.status == 409);

        R archived = call("POST", "/api/kb/items/" + id + "/archive", "{\"version\":3}", staff);
        eq("归档后状态", "archived", archived.data().get("status"));

        R gone = call("GET", "/api/kb/items/" + id, null, student);
        expect("归档后学生不可见", gone.status == 404);

        R restored = call("POST", "/api/kb/items/" + id + "/restore", "{\"version\":4}", staff);
        eq("恢复后回到草稿", "draft", restored.data().get("status"));

        R revisions = call("GET", "/api/kb/items/" + id + "/revisions", null, staff);
        expect("变更记录 ≥ 4 条", revisions.dataList().size() >= 4);

        R badReview = call("POST", "/api/kb/items/" + id + "/review", "{\"version\":5,\"action\":\"reject\",\"note\":\"\"}", expert);
        expect("驳回不填意见被拒绝（状态不符或参数校验）", badReview.status == 409 || badReview.status == 400);
    }

    // ------------------------------------------------------------ 交叉审核

    private static void crossReviewTests() throws Exception {
        System.out.println("\n[7] 交叉审核");
        String expert1 = login("review01");
        String expert2 = login("review02");
        String body = """
                {"category_id":6,"question":"测试条目：研修室可以通宵使用吗？",
                 "answer":"研修室按图书馆开放时间使用，闭馆前会清场，不支持通宵；考试季如有延长开放，以图书馆公告为准。预约后连续三次爽约可能被限制预约权限。",
                 "steps":"1. 在预约系统选座\\n2. 扫码入馆\\n3. 离馆释放座位","dept":"图书馆","channel":"座位预约系统","basis":"图书馆研修室使用规则","tags":"研修室,通宵,预约","source_note":"自动化测试数据"}""";
        R created = call("POST", "/api/kb/items", body, expert1);
        long id = num(created.data().get("id"));
        call("POST", "/api/kb/items/" + id + "/submit", "{\"version\":1}", expert1);

        R self = call("POST", "/api/kb/items/" + id + "/review", "{\"version\":2,\"action\":\"approve\",\"note\":\"自审\"}", expert1);
        expect("审核自己的条目被拒绝", self.status == 403);
        eq("交叉审核错误码", "cross_review_required", self.errCode());

        R other = call("POST", "/api/kb/items/" + id + "/review", "{\"version\":2,\"action\":\"approve\",\"note\":\"由另一位专家交叉审核通过\"}", expert2);
        eq("另一位专家可审核通过", "published", other.data().get("status"));
    }

    // ------------------------------------------------------------ 工单

    private static void ticketTests() throws Exception {
        System.out.println("\n[8] 工单五态与权限");
        String student = login("20230001");
        String staff = login("jwc01");
        String staff2 = login("xsc01");

        R created = call("POST", "/api/tickets", """
                {"question":"测试工单：宿舍空调坏了，报修三天没人来处理，怎么办？","category_id":5,"priority":"urgent"}""", student);
        expect("学生创建工单", created.status == 200);
        long id = num(created.data().get("id"));
        String code = String.valueOf(created.data().get("code"));
        expect("工单编号格式 WX-yyyyMMdd-####", code.matches("WX-\\d{8}-\\d{4}"));
        eq("工单初始状态", "pending", created.data().get("status"));

        R studentAccept = call("POST", "/api/tickets/" + id + "/accept", null, student);
        expect("学生不能受理工单", studentAccept.status == 403);

        R accepted = call("POST", "/api/tickets/" + id + "/accept", null, staff);
        eq("老师受理后状态", "accepted", accepted.data().get("status"));

        R studentAnswer = call("POST", "/api/tickets/" + id + "/answer", "{\"answer\":\"我来答复这条工单试试\"}", student);
        expect("学生不能答复工单", studentAnswer.status == 403);

        R answered = call("POST", "/api/tickets/" + id + "/answer",
                "{\"answer\":\"已联系后勤维修班组，今天下午会到宿舍检查；如仍未上门，请拨后勤报修电话或在本工单追问。\"}", staff2);
        eq("老师答复后状态", "answered", answered.data().get("status"));

        R rated = call("POST", "/api/tickets/" + id + "/rate", "{\"rating\":5,\"comment\":\"处理很快\"}", student);
        eq("学生评价后关闭", "closed", rated.data().get("status"));

        R rerated = call("POST", "/api/tickets/" + id + "/rate", "{\"rating\":3,\"comment\":\"重复评价\"}", student);
        expect("重复评价返回 409", rerated.status == 409);

        R toKb = call("POST", "/api/tickets/" + id + "/to-kb", null, staff);
        expect("已关闭工单可沉淀为知识草稿", toKb.status == 200);
        eq("沉淀结果状态", "draft", toKb.data().get("status"));
        long kbId = num(toKb.data().get("id"));
        R toKbAgain = call("POST", "/api/tickets/" + id + "/to-kb", null, staff);
        expect("重复沉淀被拒绝", toKbAgain.status == 409);

        R cancelCreated = call("POST", "/api/tickets", "{\"question\":\"测试工单：想取消的工单，用来验证取消状态。\",\"category_id\":1}", student);
        long cancelId = num(cancelCreated.data().get("id"));
        R cancelled = call("POST", "/api/tickets/" + cancelId + "/cancel", null, student);
        eq("学生取消待受理工单", "cancelled", cancelled.data().get("status"));
        R cancelAgain = call("POST", "/api/tickets/" + cancelId + "/cancel", null, student);
        expect("已取消工单不能再取消", cancelAgain.status == 409);

        R detailOther = call("GET", "/api/tickets/" + id, null, student);
        expect("学生可查看自己的工单", detailOther.status == 200);
        expect("工单沉淀后关联知识条目", num(detailOther.data().get("kb_item_id")) == kbId);
    }

    /** 两个老师同时受理同一张工单，只允许一个成功（条件 UPDATE + 影响行数）。 */
    private static void concurrentAcceptTest() throws Exception {
        System.out.println("\n[9] 并发受理（乐观并发）");
        String student = login("20230001");
        String staff1 = login("jwc01");
        String staff2 = login("xsc01");
        R created = call("POST", "/api/tickets",
                "{\"question\":\"测试工单：并发受理验证，两个老师同时点受理只应有一个成功。\",\"category_id\":1}", student);
        long id = num(created.data().get("id"));

        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        Runnable t1 = () -> acceptRace(id, staff1, ready, go, okCount, conflictCount);
        Runnable t2 = () -> acceptRace(id, staff2, ready, go, okCount, conflictCount);
        Thread a = new Thread(t1);
        Thread b = new Thread(t2);
        a.start();
        b.start();
        ready.await();
        go.countDown();
        a.join();
        b.join();

        eq("并发受理只有 1 个成功", 1, okCount.get());
        eq("另一个请求收到 409", 1, conflictCount.get());
    }

    private static void acceptRace(long id, String token, CountDownLatch ready, CountDownLatch go,
                                   AtomicInteger ok, AtomicInteger conflict) {
        try {
            ready.countDown();
            go.await();
            R r = call("POST", "/api/tickets/" + id + "/accept", null, token);
            if (r.status == 200) ok.incrementAndGet();
            else if (r.status == 409) conflict.incrementAndGet();
        } catch (Exception e) {
            conflict.incrementAndGet();
        }
    }

    // ------------------------------------------------------------ 统计与导出

    private static void statsTests() throws Exception {
        System.out.println("\n[10] 统计与导出");
        String staff = login("jwc01");
        String student = login("20230001");

        R dash = call("GET", "/api/dashboard", null, student);
        expect("看板统计返回知识库计数", num(map(dash.data().get("kb")).get("published")) > 0);

        R overview = call("GET", "/api/stats/overview", null, staff);
        expect("运行数据 200", overview.status == 200);
        Map<String, Object> d = overview.data();
        expect("趋势为 7 天", list(d.get("trend")).size() == 7);
        expect("分类统计 12 类", list(d.get("categories")).size() == 12);
        expect("工单计数字段齐全", map(d.get("tickets")).containsKey("closed"));

        R csv = call("GET", "/api/kb/export.csv", null, staff);
        expect("知识库导出 200", csv.status == 200);
        expect("CSV 带 BOM 便于 Excel 打开", csv.raw.startsWith("\uFEFF"));
        expect("CSV 含表头", csv.raw.contains("编号,分类,问题,状态"));

        R missed = call("GET", "/api/stats/missed.csv", null, staff);
        expect("未命中清单导出 200", missed.status == 200 && missed.raw.contains("提问人"));

        R forbidden = call("GET", "/api/stats/missed.csv", null, student);
        expect("学生不能导出未命中清单", forbidden.status == 403);
    }

    // ------------------------------------------------------------ 检索阈值

    // ------------------------------------------------------------ 宁大口径条目

    private static void nbuContentTests() throws Exception {
        System.out.println("\n[11] 宁波大学公开口径条目");
        String student = login("20230001");
        String[][] cases = {
                {"学校这学期什么时候放寒假", "校历"},
                {"本部到梅山校车几点发车", "校车"},
                {"普通话水平测试怎么报名", "普通话"},
                {"毕业生图像采集什么时候", "图像采集"},
                {"宿舍电费怎么充值", "水电费"},
                {"体育场馆怎么预约", "体育场馆"},
                {"公共教室怎么借用", "教室"},
                {"期末考试考场在哪查", "考场"},
                {"快递点在哪里", "快递"},
                {"学费什么时候交", "学费"},
                {"图书逾期费多少", "逾期"}
        };
        for (String[] c : cases) {
            R r = call("POST", "/api/ask", "{\"question\":\"" + c[0] + "\"}", student);
            String q = r.status == 200 && Boolean.TRUE.equals(r.data().get("hit"))
                    ? String.valueOf(map(r.data().get("item")).get("question")) : "";
            expect("命中宁大条目：" + c[0], q.contains(c[1]));
        }
    }

    private static void retrievalTests() throws Exception {
        System.out.println("\n[12] 检索阈值与同义改写");
        hitCase("转专业什么时候申请？需要什么条件？", "转专业");
        hitCase("宿舍能换个寝室吗", "调换寝室");
        hitCase("学位课程多少分才能拿学位", "学位");
        hitCase("校医院晚上开门吗", "校医院");
        hitCase("图书馆几点开门", "几点开门");
        hitCase("四六级怎么报名", "四六级");
        hitCase("医保怎么报销", "医保");
        hitCase("毕业要修多少学分", "毕业");
        hitCase("校园卡丢了怎么补", "校园卡");
        hitCase("心理咨询怎么预约", "心理咨询");

        missCase("学校附近哪里可以修电脑");
        missCase("附近有什么好吃的");
        missCase("入党怎么申请");

        List<Retriever.Hit> top = Retriever.search("转专业什么时候申请", 5);
        expect("检索结果按分数降序", top.size() >= 2 && top.get(0).score() >= top.get(1).score());
        expect("检索结果最多返回 5 条", top.size() <= 5);
        expect("阈值边界：0.45 命中", Retriever.isHit(0.45));
        expect("阈值边界：0.44 不命中", !Retriever.isHit(0.44));
    }

    private static void hitCase(String q, String keyword) {
        List<Retriever.Hit> hits = Retriever.search(q, 3);
        boolean ok = !hits.isEmpty() && Retriever.isHit(hits.get(0).score())
                && hits.get(0).question().contains(keyword);
        String detail = hits.isEmpty() ? "无结果"
                : hits.get(0).question() + " / " + hits.get(0).score();
        expect("命中「" + q + "」→ " + detail, ok);
    }

    private static void missCase(String q) {
        List<Retriever.Hit> hits = Retriever.search(q, 3);
        boolean ok = hits.isEmpty() || !Retriever.isHit(hits.get(0).score());
        String detail = hits.isEmpty() ? "无结果"
                : hits.get(0).question() + " / " + hits.get(0).score();
        expect("未命中「" + q + "」→ " + detail, ok);
    }
}
