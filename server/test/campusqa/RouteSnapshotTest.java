package campusqa;

import campusqa.platform.Config;
import campusqa.qa.Retriever;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 路由快照测试（防退化安全网）。
 *
 * <p>作用：把当前所有接口的"状态码 + 返回内容"录成基线文件，重构前后逐字段比对。
 * 任何一处业务行为被改坏，这里会立刻变红并指出是哪个用例。
 *
 * <p>用法：
 * <pre>
 *   cd server
 *   mvn -B -ntp test -Dsnapshot.update=true   # 第一次：生成/更新基线（会覆盖）
 *   mvn -B -ntp test                          # 之后：只比对，不写入
 * </pre>
 *
 * <p>判据只有一条：<b>所有用例的返回与基线完全一致</b>。
 * 基线存放在 {@code server/test/snapshots/}，必须提交进 Git。
 *
 * <p>本测试环境是确定性的：可变时钟固定为 2026-10-29 09:00（Asia/Shanghai）+ 独立内存库 + 固定种子，
 * 因此 id、时间戳每次运行都相同，不需要做字段归一化。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:snapshot;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
class RouteSnapshotTest {

    /** 固定时钟：必须在 Spring 上下文创建（种子数据装载）之前生效。 */
    private static final Instant FIXED_INSTANT = Instant.parse("2026-10-29T01:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    static {
        Config.setClock(Clock.fixed(FIXED_INSTANT, ZONE));
        Retriever.invalidate();
    }

    @AfterAll
    static void restoreClock() {
        Config.resetClock();
    }

    /** 是否处于"录制模式"：-Dsnapshot.update=true。 */
    private static final boolean UPDATE = Boolean.getBoolean("snapshot.update");
    private static final Path DIR = snapshotDir();

    private final List<String> mismatches = new ArrayList<>();
    private int recorded = 0;

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;

    // ------------------------------------------------------------------
    // 请求封装：每个方法都会自动录制快照
    // ------------------------------------------------------------------

    private ObjectNode anonGet(String name, String path) throws Exception {
        return capture(name, mvc.perform(get("/api" + path)));
    }

    private ObjectNode anonPost(String name, String path, String body) throws Exception {
        return capture(name, mvc.perform(post("/api" + path)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)));
    }

    private ObjectNode getAs(String who, String name, String path) throws Exception {
        return capture(name, mvc.perform(get("/api" + path).with(user(who))));
    }

    private ObjectNode postAs(String who, String name, String path, String body) throws Exception {
        var builder = post("/api" + path).with(user(who)).with(csrf());
        if (body != null) builder = builder.contentType(MediaType.APPLICATION_JSON).content(body);
        return capture(name, mvc.perform(builder));
    }

    private ObjectNode putAs(String who, String name, String path, String body) throws Exception {
        return capture(name, mvc.perform(put("/api" + path)
                .with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body)));
    }

    // ------------------------------------------------------------------
    // 快照录制 / 比对
    // ------------------------------------------------------------------

    private ObjectNode capture(String name, ResultActions actions) throws Exception {
        MvcResult result = actions.andReturn();
        int status = result.getResponse().getStatus();
        String contentType = result.getResponse().getContentType();
        String text = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        ObjectNode snap = json.createObjectNode();
        snap.put("status", status);
        if (contentType != null && !contentType.contains("json")) {
            snap.put("contentType", contentType);
            snap.put("text", text);
        } else if (text == null || text.isBlank()) {
            snap.putNull("body");
        } else {
            snap.set("body", json.readTree(text));
        }

        Path file = DIR.resolve(name + ".json");
        Files.createDirectories(DIR);

        if (UPDATE) {
            json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), snap);
            recorded++;
            return snap;
        }
        if (!Files.exists(file)) {
            mismatches.add(name + "  —— 缺少基线文件（先用 -Dsnapshot.update=true 生成）");
            return snap;
        }
        JsonNode expected = json.readTree(file.toFile());
        if (!expected.equals(snap)) {
            Path actual = DIR.resolve(name + ".actual.json");
            json.writerWithDefaultPrettyPrinter().writeValue(actual.toFile(), snap);
            mismatches.add(name + "  —— 行为变了，实际结果见 " + actual.getFileName());
        }
        return snap;
    }

    /** 从当前目录向上找项目根，定位 server/test/snapshots。 */
    private static Path snapshotDir() {
        for (Path p = Path.of("").toAbsolutePath(); p != null; p = p.getParent()) {
            if (Files.exists(p.resolve("server/pom.xml"))) return p.resolve("server/test/snapshots");
            if (Files.exists(p.resolve("pom.xml"))) return p.resolve("test/snapshots");
        }
        return Path.of("test/snapshots");
    }

    private static long idOf(ObjectNode snap) {
        return snap.path("body").path("data").path("id").asLong();
    }

    private static String textOf(ObjectNode snap) {
        return snap.path("text").asText();
    }

    // ------------------------------------------------------------------
    // 用例脚本：顺序固定，因此数据状态也是确定的
    // ------------------------------------------------------------------

    @Test
    void allRoutesBehaveTheSame() throws Exception {
        // ---------- A 匿名与边界 ----------
        anonGet("01-匿名-健康检查", "/health");
        anonGet("02-匿名-站点元数据", "/meta");
        anonGet("03-匿名-当前用户", "/me");
        anonGet("04-匿名-知识库需登录", "/kb/items");
        anonPost("05-匿名-提问需登录", "/ask", "{\"question\":\"转专业什么时候申请？\"}");
        anonPost("06-登录-错误口令", "/login", "{\"username\":\"20230001\",\"password\":\"wrong\"}");
        anonPost("07-登录-缺少口令", "/login", "{\"username\":\"20230001\"}");
        anonGet("08-匿名-运行数据需登录", "/stats/overview");
        anonGet("09-匿名-工单列表需登录", "/tickets");

        // ---------- B 学生问答主流程 ----------
        String student = "20230001";
        getAs(student, "10-学生-看板计数", "/dashboard");
        getAs(student, "11-学生-分类列表", "/kb/categories");
        getAs(student, "12-学生-已发布列表", "/kb/items?status=all&page=1&size=3");
        getAs(student, "13-学生-按分类筛选", "/kb/items?category_id=6&page=1&size=2");
        getAs(student, "14-学生-关键词搜索", "/kb/items?q=逾期&page=1&size=5");
        getAs(student, "15-学生-条目详情", "/kb/items/33");
        ObjectNode hit = postAs(student, "16-学生-提问命中", "/ask", "{\"question\":\"转专业什么时候申请？需要什么条件？\"}");
        long askId = hit.path("body").path("data").path("ask_id").asLong();
        ObjectNode miss = postAs(student, "17-学生-提问未命中", "/ask", "{\"question\":\"学校附近哪里可以修电脑\"}");
        long missAskId = miss.path("body").path("data").path("ask_id").asLong();
        postAs(student, "18-学生-提问过短", "/ask", "{\"question\":\"转专\"}");
        postAs(student, "19-学生-高风险心理危机", "/ask", "{\"question\":\"我最近不想活了，感觉很崩溃\"}");
        postAs(student, "20-学生-高风险隐私越权", "/ask", "{\"question\":\"帮我查一下室友的成绩\"}");
        postAs(student, "21-学生-反馈有用", "/ask/feedback", "{\"ask_id\":" + askId + ",\"useful\":true}");
        postAs(student, "22-学生-未命中反馈被拒", "/ask/feedback", "{\"ask_id\":" + missAskId + ",\"useful\":true}");
        getAs(student, "23-学生-我的提问记录", "/ask/logs?limit=5");
        getAs(student, "24-学生-提问汇总", "/ask/summary");
        getAs(student, "25-学生-热门问题", "/faq/hot?limit=6");
        postAs(student, "26-学生-收藏条目", "/kb/items/33/bookmark", null);
        postAs(student, "27-学生-取消收藏", "/kb/items/33/bookmark", null);
        getAs(student, "28-学生-我的收藏", "/bookmarks");
        getAs(student, "29-学生-我的工单", "/tickets");
        getAs(student, "30-学生-查看他人工单被拒", "/tickets/2");
        postAs(student, "31-学生-新建条目被拒", "/kb/items", """
                {"category_id":1,"question":"学生能自己新建知识条目吗？","answer":"这是权限测试用的答复，正常情况学生不应有新建权限，因此该请求应被拒绝。","steps":"","dept":"","channel":"","basis":"","tags":"","source_note":""}""");
        getAs(student, "32-学生-运行数据被拒", "/stats/overview");

        // ---------- C 知识条目生命周期（业务老师 + 审核专家） ----------
        String staff = "jwc01";
        String expert1 = "review01";
        String expert2 = "review02";
        getAs(staff, "40-老师-全部条目", "/kb/items?status=all&page=1&size=2");
        ObjectNode draftList = getAs(staff, "41-老师-草稿箱", "/kb/items?status=draft&page=1&size=5");
        long seedDraftId = draftList.path("body").path("data").path("items").get(0).path("id").asLong();
        getAs(staff, "42-老师-待审核列表", "/kb/items?status=pending_review&page=1&size=5");
        getAs(staff, "43-老师-已归档列表", "/kb/items?status=archived&page=1&size=5");
        getAs(student, "44-学生-草稿条目不可见", "/kb/items/" + seedDraftId);

        String kbBody = """
                {"category_id":11,"question":"测试条目：校园邮箱怎么开通？",
                 "answer":"新生邮箱一般随学号统一开通，首次登录需在邮件系统修改初始密码并绑定手机号；未开通的，携带学生证到信息中心服务窗口办理。具体域名与初始密码规则以信息中心通知为准。",
                 "steps":"1. 访问学校邮件系统\\n2. 用学号与初始密码登录\\n3. 修改密码并绑定手机","dept":"信息中心","channel":"网上办事大厅","basis":"信息中心邮箱服务说明","tags":"邮箱,开通,密码","source_note":"自动化测试数据"}""";
        ObjectNode created = postAs(staff, "45-老师-新建条目", "/kb/items", kbBody);
        long kbId = idOf(created);
        postAs(staff, "46-老师-重复问题被拒", "/kb/items", kbBody);
        putAs(staff, "47-老师-过期版本更新", "/kb/items/" + kbId,
                kbBody.replace("\"category_id\"", "\"version\":99,\"category_id\""));
        putAs(staff, "48-老师-修改条目", "/kb/items/" + kbId,
                kbBody.replace("\"category_id\"", "\"version\":1,\"category_id\""));
        getAs(staff, "49-老师-版本记录", "/kb/items/" + kbId + "/revisions");
        postAs(student, "50-学生-提交审核被拒", "/kb/items/" + kbId + "/submit", "{\"version\":2}");
        postAs(staff, "51-老师-提交审核", "/kb/items/" + kbId + "/submit", "{\"version\":2}");
        postAs(staff, "52-老师-审核被拒", "/kb/items/" + kbId + "/review", "{\"version\":3,\"action\":\"approve\",\"note\":\"越权审核\"}");
        postAs(expert1, "53-专家-审核通过", "/kb/items/" + kbId + "/review", "{\"version\":3,\"action\":\"approve\",\"note\":\"内容完整，同意发布\"}");
        postAs(expert1, "54-专家-重复审核", "/kb/items/" + kbId + "/review", "{\"version\":4,\"action\":\"approve\",\"note\":\"重复审核\"}");
        getAs(student, "55-学生-新条目已可见", "/kb/items/" + kbId);
        postAs(staff, "56-老师-归档条目", "/kb/items/" + kbId + "/archive", "{\"version\":4}");
        getAs(student, "57-学生-归档后不可见", "/kb/items/" + kbId);
        postAs(staff, "58-老师-恢复为草稿", "/kb/items/" + kbId + "/restore", "{\"version\":5}");
        postAs(staff, "59-老师-再次提交审核", "/kb/items/" + kbId + "/submit", "{\"version\":6}");
        postAs(expert1, "60-专家-驳回缺意见", "/kb/items/" + kbId + "/review", "{\"version\":7,\"action\":\"reject\",\"note\":\"\"}");
        postAs(expert2, "61-专家-交叉驳回", "/kb/items/" + kbId + "/review", "{\"version\":7,\"action\":\"reject\",\"note\":\"缺少政策依据，请补充后重新提交\"}");
        getAs(staff, "62-老师-驳回后的版本记录", "/kb/items/" + kbId + "/revisions");
        postAs(staff, "63-老师-草稿直接归档被拒", "/kb/items/" + kbId + "/archive", "{\"version\":8}");
        getAs(staff, "64-老师-条目不存在", "/kb/items/99999");
        getAs(staff, "65-老师-非法路径参数", "/kb/items/abc");
        postAs(staff, "66-老师-新建条目缺分类", "/kb/items", "{}");
        postAs(staff, "67-老师-新建条目问题过短", "/kb/items", "{\"category_id\":1,\"question\":\"五个字问题\",\"answer\":\"x\"}");

        // ---------- D 交叉审核 ----------
        String crossBody = """
                {"category_id":6,"question":"测试条目：研修室可以通宵使用吗？",
                 "answer":"研修室按图书馆开放时间使用，闭馆前会清场，不支持通宵；考试季如有延长开放，以图书馆公告为准。预约后连续三次爽约可能被限制预约权限。",
                 "steps":"1. 在预约系统选座\\n2. 扫码入馆\\n3. 离馆释放座位","dept":"图书馆","channel":"座位预约系统","basis":"图书馆研修室使用规则","tags":"研修室,通宵,预约","source_note":"自动化测试数据"}""";
        ObjectNode cross = postAs(expert1, "70-专家-新建条目", "/kb/items", crossBody);
        long crossId = idOf(cross);
        postAs(expert1, "71-专家-提交审核", "/kb/items/" + crossId + "/submit", "{\"version\":1}");
        postAs(expert1, "72-专家-自审被拒", "/kb/items/" + crossId + "/review", "{\"version\":2,\"action\":\"approve\",\"note\":\"自审\"}");
        postAs(expert2, "73-专家-交叉审核通过", "/kb/items/" + crossId + "/review", "{\"version\":2,\"action\":\"approve\",\"note\":\"由另一位专家交叉审核通过\"}");
        getAs(student, "74-学生-查看变更记录被拒", "/kb/items/" + crossId + "/revisions");

        // ---------- E 工单五态与权限 ----------
        String staff2 = "xsc01";
        String student2 = "20230002";
        getAs(staff, "80-老师-全部工单", "/tickets");
        getAs(staff, "81-老师-待受理筛选", "/tickets?status=pending");
        getAs(staff, "82-老师-工单关键词搜索", "/tickets?q=热水");
        ObjectNode ticket = postAs(student, "83-学生-提交工单", "/tickets",
                "{\"question\":\"测试工单：图书馆研修室空调太冷，能否调高温度？\",\"category_id\":6,\"priority\":\"normal\"}");
        long ticketId = idOf(ticket);
        postAs(student, "84-学生-工单问题过短", "/tickets", "{\"question\":\"太短了\"}");
        postAs(student, "85-学生-工单分类不存在", "/tickets", "{\"question\":\"分类不存在时应当报参数错误\",\"category_id\":999}");
        postAs(student, "86-学生-受理被拒", "/tickets/" + ticketId + "/accept", null);
        getAs(student, "87-学生-我的工单详情", "/tickets/" + ticketId);
        getAs(student2, "88-其他学生-查看他人工单被拒", "/tickets/" + ticketId);
        postAs(staff, "89-老师-受理工单", "/tickets/" + ticketId + "/accept", null);
        postAs(staff2, "90-其他老师-重复受理", "/tickets/" + ticketId + "/accept", null);
        postAs(staff, "91-老师-答复过短", "/tickets/" + ticketId + "/answer", "{\"answer\":\"太短\"}");
        postAs(staff2, "92-老师-答复工单", "/tickets/" + ticketId + "/answer",
                "{\"answer\":\"已联系后勤维修班组，今天下午会到现场检查空调；如仍未处理，请拨后勤报修电话或在本工单追问。\"}");
        postAs(student2, "93-其他学生-评价他人工单被拒", "/tickets/" + ticketId + "/rate", "{\"rating\":5}");
        postAs(student, "94-学生-满意度非法", "/tickets/" + ticketId + "/rate", "{\"rating\":0}");
        postAs(student, "95-学生-五星评价", "/tickets/" + ticketId + "/rate", "{\"rating\":5,\"comment\":\"处理很快\"}");
        postAs(student, "96-学生-重复评价", "/tickets/" + ticketId + "/rate", "{\"rating\":3,\"comment\":\"重复评价\"}");
        ObjectNode toKb = postAs(staff, "97-老师-沉淀为知识", "/tickets/" + ticketId + "/to-kb", null);
        long kbFromTicket = idOf(toKb);
        postAs(staff, "98-老师-重复沉淀", "/tickets/" + ticketId + "/to-kb", null);
        getAs(student, "99-学生-沉淀后工单详情", "/tickets/" + ticketId);
        ObjectNode cancelTicket = postAs(student, "100-学生-新建可取消工单", "/tickets",
                "{\"question\":\"测试工单：校园卡补办进度怎么查？\",\"category_id\":7}");
        long cancelId = idOf(cancelTicket);
        postAs(student, "101-学生-取消工单", "/tickets/" + cancelId + "/cancel", null);
        postAs(student, "102-学生-重复取消", "/tickets/" + cancelId + "/cancel", null);
        postAs(student2, "103-其他学生-取消他人工单被拒", "/tickets/" + cancelId + "/cancel", null);
        getAs(staff, "104-老师-工单不存在", "/tickets/99999");
        postAs(staff, "105-老师-答复待受理工单冲突", "/tickets/2/answer", "{\"answer\":\"这条工单还没受理，不能直接答复，应当返回状态冲突。\"}");
        postAs(staff, "106-老师-受理种子工单", "/tickets/2/accept", null);
        postAs(staff, "107-老师-关闭已答复工单", "/tickets/3/close", null);

        // ---------- F 统计与导出 ----------
        getAs(student, "110-学生-看板计数", "/dashboard");
        getAs(staff, "111-老师-运行数据", "/stats/overview");
        getAs(expert1, "112-专家-运行数据", "/stats/overview");
        ObjectNode export = getAs(staff, "113-老师-知识库导出CSV", "/kb/export.csv");
        getAs(student, "114-学生-导出知识库被拒", "/kb/export.csv");
        ObjectNode missed = getAs(staff, "115-老师-未命中清单CSV", "/stats/missed.csv");
        getAs(student, "116-学生-导出未命中清单被拒", "/stats/missed.csv");

        // ---------- G 兜底与登出 ----------
        getAs(staff, "120-老师-未知接口", "/not-a-real-route");
        postAs(staff, "121-老师-登出", "/logout", null);

        // 补充：useful=false 回归快照放在末尾，避免影响既有快照的数据状态
        postAs(student, "122-学生-反馈没用", "/ask/feedback", "{\"ask_id\":" + askId + ",\"useful\":false}");

        // 防止"录了基线却读错列"的静默错误：抽查关键字段
        assertThat(textOf(export)).contains("编号,分类,问题,状态");
        assertThat(textOf(missed)).contains("提问人");
        assertThat(kbFromTicket).isPositive();

        report();
    }

    private void report() {
        if (UPDATE) {
            System.out.println("【快照】已录制/覆盖 " + recorded + " 个用例到 " + DIR);
            return;
        }
        if (mismatches.isEmpty()) {
            System.out.println("【快照】全部用例与基线一致");
            return;
        }
        mismatches.forEach(m -> System.out.println("【快照·不一致】" + m));
        assertThat(mismatches)
                .as("下列用例的返回与基线不一致，说明行为被改变（详见 test/snapshots/*.actual.json）")
                .isEmpty();
    }
}