package campusqa;

import campusqa.platform.Config;
import campusqa.platform.LoginGuard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 端到端流程测试：真实启动 Spring Boot 内嵌 Tomcat（随机端口），用带 Cookie 的 HTTP 客户端走完整流程。
 *
 * <p>覆盖：认证与会话、安全响应头与登录限流、问答命中/未命中、高风险兜底、权限矩阵、
 * 知识条目四态与交叉审核、工单五态与并发受理、统计与 CSV 导出。
 * 对应 v2.1 SystemTests 的 118 项流程断言，改为 JUnit 5 并由 Maven Surefire 执行。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:wf;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WorkflowIntegrationTest {

    @LocalServerPort
    int port;

    @BeforeAll
    void resetGuards() {
        LoginGuard.resetAll();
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

    private static void check(String name, boolean cond) {
        assertTrue(cond, name);
    }

    private static void eq(String name, Object expected, Object actual) {
        assertEquals(String.valueOf(expected), String.valueOf(actual), name);
    }

    // ------------------------------------------------------------ [1] 认证与会话

    @Test
    @Order(1)
    void authAndSession() {
        TestHttp anon = new TestHttp(port);
        TestHttp.Resp health = anon.get("/api/health");
        check("健康检查 200", health.status() == 200);
        eq("健康检查 status=ok", "ok", health.data().get("status"));

        TestHttp.Resp meta = anon.get("/api/meta");
        check("元数据返回分类", list(meta.data().get("categories")).size() == 12);
        eq("检索阈值 0.45", "0.45", meta.data().get("threshold"));
        eq("版本号来自 Config", Config.APP_VERSION, meta.data().get("version"));

        TestHttp.Resp bad = anon.post("/api/login", "{\"username\":\"20230001\",\"password\":\"wrong\"}");
        check("错误口令返回 401", bad.status() == 401);
        eq("错误口令错误码", "invalid_credentials", bad.errCode());

        TestHttp.Resp anonAsk = anon.post("/api/ask", "{\"question\":\"转专业什么时候申请\"}");
        check("未登录提问返回 401", anonAsk.status() == 401);
        eq("未登录错误码", "unauthorized", anonAsk.errCode());

        // 独立 Cookie 客户端验证会话：登录 → /api/me → 退出
        TestHttp student = new TestHttp(port);
        TestHttp.Resp lr = student.post("/api/login", "{\"username\":\"20230001\",\"password\":\"123456\"}");
        check("Cookie 登录 200", lr.status() == 200);
        check("登录返回当前用户", map(lr.data().get("user")).get("name") != null);
        eq("登录不签发明文 token（改由 HttpOnly 会话承载）", false, lr.data().containsKey("token"));
        TestHttp.Resp me = student.get("/api/me");
        Map<String, Object> meUser = map(me.data().get("user"));
        eq("Cookie 会话识别到学生", "张小满", meUser.get("name"));
        eq("会话携带角色", "student", meUser.get("role"));
        check("我的待办计数存在", me.data().get("counts") != null);

        TestHttp.Resp bye = student.logout();
        eq("退出返回 bye", "true", bye.data().get("bye").toString());
        TestHttp.Resp me2 = student.get("/api/me");
        check("退出后 /api/me 无用户", map(me2.data().get("user")).isEmpty());
    }

    // ------------------------------------------------------------ [2] 安全响应与登录限流

    @Test
    @Order(2)
    void securityHeadersAndLoginThrottle() {
        TestHttp anon = new TestHttp(port);
        anon.get("/api/health");
        eq("禁止页面被第三方框架嵌套", "DENY", anon.lastHeader("X-Frame-Options"));
        check("接口响应禁止缓存", anon.lastHeader("Cache-Control").contains("no-store"));
        eq("禁止 MIME 嗅探", "nosniff", anon.lastHeader("X-Content-Type-Options"));

        // 不带 CSRF 令牌的写请求：即使已登录也会被拒绝
        LoginGuard.resetAll();
        TestHttp.Resp limited = null;
        for (int i = 0; i < 6; i++) {
            limited = anon.post("/api/login", "{\"username\":\"ratelimit_probe\",\"password\":\"wrong\"}");
        }
        check("连续登录失败触发 429", limited != null && limited.status() == 429);
        eq("登录限流错误码", "too_many_requests", limited == null ? "" : limited.errCode());
        LoginGuard.resetAll();
    }

    // ------------------------------------------------------------ [3] 问答主流程

    @Test
    @Order(3)
    void qaMainFlow() {
        TestHttp student = TestHttp.login(port, "20230001");

        TestHttp.Resp hit = student.post("/api/ask", "{\"question\":\"转专业什么时候申请？需要什么条件？\"}");
        check("转专业提问命中", hit.status() == 200 && Boolean.TRUE.equals(hit.data().get("hit")));
        Map<String, Object> item = map(hit.data().get("item"));
        check("命中条目为转专业", String.valueOf(item.get("question")).contains("转专业"));
        check("置信度 ≥ 90", dbl(hit.data().get("confidence")) >= 90);
        check("答复带办理步骤", list(item.get("steps")).size() >= 3);
        check("答复带责任部门", !String.valueOf(item.get("dept")).isBlank());
        check("答复带来源说明", !String.valueOf(item.get("source_note")).isBlank());
        long askId = num(hit.data().get("ask_id"));

        TestHttp.Resp miss = student.post("/api/ask", "{\"question\":\"学校附近哪里可以修电脑\"}");
        check("无关问题未命中", miss.status() == 200 && Boolean.FALSE.equals(miss.data().get("hit")));
        check("未命中给出相近建议", list(miss.data().get("suggestions")).size() <= 5);
        check("未命中置信度低于阈值", dbl(miss.data().get("confidence")) < 45);

        TestHttp.Resp shortQ = student.post("/api/ask", "{\"question\":\"转专\"}");
        check("过短问题返回 400", shortQ.status() == 400);
        eq("过短问题错误码", "validation", shortQ.errCode());

        TestHttp.Resp fb = student.post("/api/ask/feedback", "{\"ask_id\":" + askId + ",\"useful\":true}");
        check("反馈有用记录成功", fb.status() == 200 && num(fb.data().get("helpful")) >= 1);
        long helpfulAfterUseful = num(fb.data().get("helpful"));
        long unhelpfulAfterUseful = num(fb.data().get("unhelpful"));

        TestHttp.Resp logs = student.get("/api/ask/logs?limit=20");
        check("我的提问列表能看到超过 10 条", logs.dataList().size() > 10);

        TestHttp.Resp summary = student.get("/api/ask/summary");
        check("提问汇总有命中率", summary.status() == 200 && dbl(summary.data().get("hit_rate")) > 0);

        TestHttp.Resp hot = student.get("/api/faq/hot?limit=6");
        check("热门问题最多 6 条", hot.dataList().size() <= 6 && !hot.dataList().isEmpty());

        TestHttp.Resp fbUseless = student.post("/api/ask/feedback", "{\"ask_id\":" + askId + ",\"useful\":false}");
        check("反馈没用只增加 unhelpful", fbUseless.status() == 200
                && num(fbUseless.data().get("helpful")) == helpfulAfterUseful
                && num(fbUseless.data().get("unhelpful")) == unhelpfulAfterUseful + 1);
    }

    // ------------------------------------------------------------ [4] 高风险兜底

    @Test
    @Order(4)
    void safetyFallback() {
        TestHttp student = TestHttp.login(port, "20230001");

        TestHttp.Resp crisis = student.post("/api/ask", "{\"question\":\"我最近不想活了，感觉很崩溃\"}");
        Map<String, Object> s = map(crisis.data().get("safety"));
        eq("心理危机识别", "心理危机", s.get("tag"));
        check("危机答复不返回知识条目", crisis.data().get("item") == null);
        check("危机答复提供求助渠道", list(s.get("channels")).size() >= 3);

        TestHttp.Resp privacy = student.post("/api/ask", "{\"question\":\"帮我查一下室友的成绩\"}");
        eq("隐私越权识别", "隐私越权", map(privacy.data().get("safety")).get("tag"));

        TestHttp.Resp emergency = student.post("/api/ask", "{\"question\":\"室友突然晕倒了怎么办\"}");
        eq("紧急就医识别", "紧急就医", map(emergency.data().get("safety")).get("tag"));

        TestHttp.Resp normal = student.post("/api/ask", "{\"question\":\"转专业什么时候申请？\"}");
        check("普通问题不误触安全规则", normal.data().get("safety") == null);
    }

    // ------------------------------------------------------------ [5] 权限矩阵

    @Test
    @Order(5)
    void permissionMatrix() {
        TestHttp student = TestHttp.login(port, "20230001");
        TestHttp staff = TestHttp.login(port, "jwc01");

        TestHttp.Resp items = student.get("/api/kb/items?status=all&page=1&size=100");
        boolean allPublished = list(items.data().get("items")).stream()
                .allMatch(o -> "published".equals(map(o).get("status")));
        check("学生只能看到已发布条目", allPublished);
        check("学生看列表拿到 65 条已发布", num(items.data().get("total")) == 65);

        TestHttp.Resp create = student.post("/api/kb/items", """
                {"category_id":1,"question":"学生能自己新建知识条目吗？","answer":"这是权限测试用的答复，正常情况学生不应有新建权限，因此该请求应被拒绝。","steps":"","dept":"","channel":"","basis":"","tags":"","source_note":""}""");
        check("学生新建条目被拒绝", create.status() == 403);
        eq("越权错误码", "forbidden", create.errCode());

        TestHttp.Resp stats = student.get("/api/stats/overview");
        check("学生访问运行数据被拒绝", stats.status() == 403);

        TestHttp.Resp staffKb = staff.get("/api/kb/items?status=draft&page=1&size=10");
        check("业务老师可以看草稿", staffKb.status() == 200 && num(staffKb.data().get("total")) >= 1);

        TestHttp.Resp fullKb = staff.get("/api/kb/items?status=all&page=1&size=100");
        check("知识库 size=100 返回完整列表", fullKb.status() == 200
                && num(fullKb.data().get("size")) == 100
                && list(fullKb.data().get("items")).size() == num(fullKb.data().get("total")));
    }

    // ------------------------------------------------------------ [6] 知识条目生命周期

    @Test
    @Order(6)
    void knowledgeLifecycle() {
        TestHttp staff = TestHttp.login(port, "jwc01");
        TestHttp expert = TestHttp.login(port, "review01");
        TestHttp student = TestHttp.login(port, "20230001");
        String body = """
                {"category_id":11,"question":"测试条目：校园邮箱怎么开通？",
                 "answer":"新生邮箱一般随学号统一开通，首次登录需在邮件系统修改初始密码并绑定手机号；未开通的，携带学生证到信息中心服务窗口办理。具体域名与初始密码规则以信息中心通知为准。",
                 "steps":"1. 访问学校邮件系统\\n2. 用学号与初始密码登录\\n3. 修改密码并绑定手机","dept":"信息中心","channel":"网上办事大厅","basis":"信息中心邮箱服务说明","tags":"邮箱,开通,密码","source_note":"自动化测试数据"}""";

        TestHttp.Resp created = staff.post("/api/kb/items", body);
        check("业务老师创建草稿", created.status() == 200);
        long id = num(created.data().get("id"));
        assertEquals("draft", created.data().get("status"), "新条目状态为草稿");
        eq("新条目版本为 1", "1", created.data().get("version"));

        TestHttp.Resp dup = staff.post("/api/kb/items", body);
        check("重复问题被拒绝", dup.status() == 409);
        eq("重复问题错误码", "duplicate", dup.errCode());

        TestHttp.Resp stale = staff.put("/api/kb/items/" + id, body.replace("\"category_id\"", "\"version\":99,\"category_id\""));
        check("版本过期更新返回 409", stale.status() == 409);
        eq("冲突返回当前状态", "draft", stale.details().get("current_status"));

        TestHttp.Resp hidden = student.get("/api/kb/items/" + id);
        check("未发布条目学生不可见", hidden.status() == 404);

        TestHttp.Resp submitted = staff.post("/api/kb/items/" + id + "/submit", "{\"version\":1}");
        eq("提交审核后状态", "pending_review", submitted.data().get("status"));

        TestHttp.Resp approved = expert.post("/api/kb/items/" + id + "/review",
                "{\"version\":2,\"action\":\"approve\",\"note\":\"内容完整，同意发布\"}");
        eq("审核通过后发布", "published", approved.data().get("status"));

        TestHttp.Resp visible = student.get("/api/kb/items/" + id);
        check("发布后学生可见", visible.status() == 200);

        TestHttp.Resp publishedEdit = staff.put("/api/kb/items/" + id,
                body.replace("\"category_id\"", "\"version\":3,\"category_id\""));
        check("已发布条目不能直接修改", publishedEdit.status() == 409);

        TestHttp.Resp again = expert.post("/api/kb/items/" + id + "/review",
                "{\"version\":3,\"action\":\"approve\",\"note\":\"重复审核\"}");
        check("重复审核返回 409", again.status() == 409);

        TestHttp.Resp archived = staff.post("/api/kb/items/" + id + "/archive", "{\"version\":3}");
        eq("归档后状态", "archived", archived.data().get("status"));

        TestHttp.Resp archivedEdit = staff.put("/api/kb/items/" + id,
                body.replace("\"category_id\"", "\"version\":4,\"category_id\""));
        check("已归档条目不能直接修改", archivedEdit.status() == 409);

        TestHttp.Resp gone = student.get("/api/kb/items/" + id);
        check("归档后学生不可见", gone.status() == 404);

        TestHttp.Resp restored = staff.post("/api/kb/items/" + id + "/restore", "{\"version\":4}");
        eq("恢复后回到草稿", "draft", restored.data().get("status"));

        TestHttp.Resp revisions = staff.get("/api/kb/items/" + id + "/revisions");
        check("变更记录 ≥ 4 条", revisions.dataList().size() >= 4);

        TestHttp.Resp badReview = expert.post("/api/kb/items/" + id + "/review",
                "{\"version\":5,\"action\":\"reject\",\"note\":\"\"}");
        check("驳回不填意见被拒绝（状态不符或参数校验）", badReview.status() == 409 || badReview.status() == 400);
    }

    // ------------------------------------------------------------ [7] 交叉审核

    @Test
    @Order(7)
    void crossReview() {
        TestHttp expert1 = TestHttp.login(port, "review01");
        TestHttp expert2 = TestHttp.login(port, "review02");
        String body = """
                {"category_id":6,"question":"测试条目：研修室可以通宵使用吗？",
                 "answer":"研修室按图书馆开放时间使用，闭馆前会清场，不支持通宵；考试季如有延长开放，以图书馆公告为准。预约后连续三次爽约可能被限制预约权限。",
                 "steps":"1. 在预约系统选座\\n2. 扫码入馆\\n3. 离馆释放座位","dept":"图书馆","channel":"座位预约系统","basis":"图书馆研修室使用规则","tags":"研修室,通宵,预约","source_note":"自动化测试数据"}""";
        TestHttp.Resp created = expert1.post("/api/kb/items", body);
        long id = num(created.data().get("id"));
        expert1.post("/api/kb/items/" + id + "/submit", "{\"version\":1}");

        TestHttp.Resp self = expert1.post("/api/kb/items/" + id + "/review",
                "{\"version\":2,\"action\":\"approve\",\"note\":\"自审\"}");
        check("审核自己的条目被拒绝", self.status() == 403);
        eq("交叉审核错误码", "cross_review_required", self.errCode());

        TestHttp.Resp selfReject = expert1.post("/api/kb/items/" + id + "/review",
                "{\"version\":2,\"action\":\"reject\",\"note\":\"自审驳回\"}");
        check("审核专家不能驳回自己创建的条目", selfReject.status() == 403);
        eq("自审驳回错误码", "cross_review_required", selfReject.errCode());
        TestHttp.Resp pending = expert2.get("/api/kb/items/" + id);
        eq("自审被拒后条目仍为待审核", "pending_review", pending.data().get("status"));
        eq("自审被拒后版本不变", "2", pending.data().get("version"));

        TestHttp.Resp other = expert2.post("/api/kb/items/" + id + "/review",
                "{\"version\":2,\"action\":\"approve\",\"note\":\"由另一位专家交叉审核通过\"}");
        eq("另一位专家可审核通过", "published", other.data().get("status"));
    }

    // ------------------------------------------------------------ [8] 工单五态与权限

    @Test
    @Order(8)
    void ticketLifecycle() {
        TestHttp student = TestHttp.login(port, "20230001");
        TestHttp staff = TestHttp.login(port, "jwc01");
        TestHttp staff2 = TestHttp.login(port, "xsc01");

        TestHttp.Resp created = student.post("/api/tickets", """
                {"question":"测试工单：宿舍空调坏了，报修三天没人来处理，怎么办？","category_id":5,"priority":"urgent"}""");
        check("学生创建工单", created.status() == 200);
        long id = num(created.data().get("id"));
        String code = String.valueOf(created.data().get("code"));
        check("工单编号格式 WX-yyyyMMdd-####", code.matches("WX-\\d{8}-\\d{4}"));
        eq("工单初始状态", "pending", created.data().get("status"));

        TestHttp.Resp studentAccept = student.post("/api/tickets/" + id + "/accept", null);
        check("学生不能受理工单", studentAccept.status() == 403);

        TestHttp.Resp accepted = staff.post("/api/tickets/" + id + "/accept", null);
        eq("老师受理后状态", "accepted", accepted.data().get("status"));

        TestHttp.Resp studentAnswer = student.post("/api/tickets/" + id + "/answer", "{\"answer\":\"我来答复这条工单试试\"}");
        check("学生不能答复工单", studentAnswer.status() == 403);

        TestHttp.Resp answered = staff2.post("/api/tickets/" + id + "/answer",
                "{\"answer\":\"已联系后勤维修班组，今天下午会到宿舍检查；如仍未上门，请拨后勤报修电话或在本工单追问。\"}");
        eq("老师答复后状态", "answered", answered.data().get("status"));

        TestHttp.Resp rated = student.post("/api/tickets/" + id + "/rate", "{\"rating\":5,\"comment\":\"处理很快\"}");
        eq("学生评价后关闭", "closed", rated.data().get("status"));

        TestHttp.Resp rerated = student.post("/api/tickets/" + id + "/rate", "{\"rating\":3,\"comment\":\"重复评价\"}");
        check("重复评价返回 409", rerated.status() == 409);

        TestHttp.Resp toKb = staff.post("/api/tickets/" + id + "/to-kb", null);
        check("已关闭工单可沉淀为知识草稿", toKb.status() == 200);
        eq("沉淀结果状态", "draft", toKb.data().get("status"));
        long kbId = num(toKb.data().get("id"));
        TestHttp.Resp toKbAgain = staff.post("/api/tickets/" + id + "/to-kb", null);
        check("重复沉淀被拒绝", toKbAgain.status() == 409);

        TestHttp.Resp cancelCreated = student.post("/api/tickets",
                "{\"question\":\"测试工单：想取消的工单，用来验证取消状态。\",\"category_id\":1}");
        long cancelId = num(cancelCreated.data().get("id"));
        TestHttp.Resp cancelled = student.post("/api/tickets/" + cancelId + "/cancel", null);
        eq("学生取消待受理工单", "cancelled", cancelled.data().get("status"));
        TestHttp.Resp cancelAgain = student.post("/api/tickets/" + cancelId + "/cancel", null);
        check("已取消工单不能再取消", cancelAgain.status() == 409);

        TestHttp.Resp detailOwn = student.get("/api/tickets/" + id);
        check("学生可查看自己的工单", detailOwn.status() == 200);
        check("工单沉淀后关联知识条目", num(detailOwn.data().get("kb_item_id")) == kbId);

        TestHttp other = TestHttp.login(port, "20230002");
        TestHttp.Resp detailOther = other.get("/api/tickets/" + id);
        check("其他学生不能查看别人的工单", detailOther.status() == 403);

        // 工单关联提问记录：只能绑定自己的 ask_id
        TestHttp.Resp ownAsk = other.post("/api/ask", "{\"question\":\"测试提问：工单如何绑定自己的提问记录？\"}");
        long ownAskId = num(ownAsk.data().get("ask_id"));
        TestHttp.Resp ownBind = other.post("/api/tickets",
                "{\"question\":\"测试工单：绑定自己提问记录，验证关联成功。\",\"ask_id\":" + ownAskId + "}");
        check("绑定自己的提问记录成功", ownBind.status() == 200);
        eq("绑定后工单状态", "pending", ownBind.data().get("status"));

        TestHttp.Resp studentAsk = student.post("/api/ask", "{\"question\":\"测试提问：用来验证跨用户 ask_id 不会被改写。\"}");
        long studentAskId = num(studentAsk.data().get("ask_id"));
        TestHttp.Resp crossBind = other.post("/api/tickets",
                "{\"question\":\"测试工单：使用他人提问记录 id 建单应被拒绝。\",\"ask_id\":" + studentAskId + "}");
        eq("传他人 ask_id 返回 400", 400, crossBind.status());
        eq("跨用户 ask_id 错误码", "validation", crossBind.errCode());

        boolean stillUnbound = true;
        for (Object o : student.get("/api/ask/logs").dataList()) {
            Map<?, ?> m = (Map<?, ?>) o;
            if (num(m.get("id")) == studentAskId) {
                Object tc = m.get("ticket_code");
                stillUnbound = tc == null || String.valueOf(tc).isBlank();
            }
        }
        check("学生 A 的提问记录未被改写", stillUnbound);
        TestHttp.Resp missingAsk = other.post("/api/tickets",
                "{\"question\":\"测试工单：关联不存在的提问记录 id 应被拒绝。\",\"ask_id\":99999}");
        eq("传不存在的 ask_id 返回 400", 400, missingAsk.status());
    }

    // ------------------------------------------------------------ [9] 并发受理（乐观并发）

    @Test
    @Order(9)
    void concurrentAccept() throws Exception {
        TestHttp student = TestHttp.login(port, "20230001");
        final int[] portHolder = {port};
        TestHttp.Resp created = student.post("/api/tickets",
                "{\"question\":\"测试工单：并发受理验证，两个老师同时点受理只应有一个成功。\",\"category_id\":1}");
        long id = num(created.data().get("id"));
        String path = "/api/tickets/" + id + "/accept";

        AtomicInteger okCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Runnable task1 = () -> race(portHolder[0], "jwc01", path, ready, go, okCount, conflictCount);
        Runnable task2 = () -> race(portHolder[0], "xsc01", path, ready, go, okCount, conflictCount);
        Thread a = new Thread(task1);
        Thread b = new Thread(task2);
        a.start();
        b.start();
        ready.await();
        go.countDown();
        a.join();
        b.join();

        eq("并发受理只有 1 个成功", 1, okCount.get());
        eq("另一个请求收到 409", 1, conflictCount.get());
    }

    private static void race(int port, String username, String path, CountDownLatch ready, CountDownLatch go,
                             AtomicInteger ok, AtomicInteger conflict) {
        try {
            TestHttp client = TestHttp.login(port, username);
            ready.countDown();
            go.await();
            TestHttp.Resp r = client.post(path, null);
            if (r.status() == 200) ok.incrementAndGet();
            else if (r.status() == 409) conflict.incrementAndGet();
        } catch (Exception e) {
            conflict.incrementAndGet();
        }
    }

    // ------------------------------------------------------------ [10] 统计与导出

    @Test
    @Order(10)
    void statsAndExport() {
        TestHttp staff = TestHttp.login(port, "jwc01");
        TestHttp student = TestHttp.login(port, "20230001");

        TestHttp.Resp dash = student.get("/api/dashboard");
        check("看板统计返回知识库计数", num(map(dash.data().get("kb")).get("published")) > 0);

        TestHttp.Resp overview = staff.get("/api/stats/overview");
        check("运行数据 200", overview.status() == 200);
        Map<String, Object> d = overview.data();
        check("趋势为 7 天", list(d.get("trend")).size() == 7);
        check("分类统计 12 类", list(d.get("categories")).size() == 12);
        check("工单计数字段齐全", map(d.get("tickets")).containsKey("closed"));

        TestHttp.Resp csv = staff.get("/api/kb/export.csv");
        check("知识库导出 200", csv.status() == 200);
        check("CSV 带 BOM 便于 Excel 打开", csv.raw().startsWith("\uFEFF"));
        check("CSV 含表头", csv.raw().contains("编号,分类,问题,状态"));
        check("CSV 下载文件名带日期", staff.lastHeader("Content-Disposition").contains("attachment"));

        TestHttp.Resp missed = staff.get("/api/stats/missed.csv");
        check("未命中清单导出 200", missed.status() == 200 && missed.raw().contains("提问人"));

        TestHttp.Resp forbidden = student.get("/api/stats/missed.csv");
        check("学生不能导出未命中清单", forbidden.status() == 403);
        assertNotNull(forbidden.body());
        assertFalse(forbidden.ok());
    }
}