package campusqa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 参数校验与错误信封测试：MockMvc 直接打 Spring Security 过滤器链 + 控制器，
 * 覆盖 400 校验、401 未登录、403 越权 / 缺 CSRF、404 资源不存在、409 状态冲突。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:validation;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
class RequestValidationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;

    private record Result(int status, JsonNode body) {
        String errCode() {
            return body.path("error").path("code").asText();
        }

        String errMessage() {
            return body.path("error").path("message").asText();
        }
    }

    private Result call(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult r = mvc.perform(builder).andReturn();
        int status = r.getResponse().getStatus();
        String text = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode body = text.isBlank() ? JSON.createObjectNode() : JSON.readTree(text);
        return new Result(status, body);
    }

    private Result asGet(String who, String path) throws Exception {
        return call(get(path).with(user(who)));
    }

    private Result asPost(String who, String path, String json) throws Exception {
        MockHttpServletRequestBuilder b = post(path).with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON);
        if (json != null) b.content(json);
        return call(b);
    }

    private Result asPut(String who, String path, String json) throws Exception {
        return call(put(path).with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void expect(Result r, int status, String code, String messagePart) {
        assertEquals(status, r.status(), "HTTP 状态码，body=" + r.body());
        assertEquals(code, r.errCode(), "错误码");
        assertTrue(r.errMessage().contains(messagePart), "错误提示含「" + messagePart + "」，实际：" + r.errMessage());
        assertEquals(false, r.body().path("ok").asBoolean(true), "错误响应 ok=false");
        assertTrue(r.body().has("details"), "错误响应带 details 字段");
    }

    // ------------------------------------------------------------ 401 / CSRF

    @Test
    void anonymousRequestsAreRejectedWithEnvelope() throws Exception {
        expect(call(get("/api/tickets")), 401, "unauthorized", "请重新登录");
        expect(call(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"转专业\"}")),
                401, "unauthorized", "请重新登录");
        // /api/me 匿名也返回 200，user 为 null
        Result me = call(get("/api/me"));
        assertEquals(200, me.status());
        assertTrue(me.body().path("data").path("user").isNull(), "匿名 /api/me 的 user 为 null");
        assertTrue(me.body().path("data").path("counts").isNull(), "匿名 /api/me 的 counts 为 null");
    }

    @Test
    void stateChangingRequestWithoutCsrfIsRejected() throws Exception {
        Result r = call(post("/api/ask").with(user("20230001"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"转专业什么时候申请？\"}"));
        assertEquals(403, r.status(), "缺少 CSRF 令牌应被拒绝");
        assertEquals("forbidden", r.errCode());
    }

    // ------------------------------------------------------------ 登录参数

    @Test
    void loginValidation() throws Exception {
        Result missing = asPost("20230001", "/api/login", "{\"username\":\"20230001\"}");
        expect(missing, 400, "validation", "请输入账号和密码");

        Result malformed = call(post("/api/login").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{not json"));
        expect(malformed, 400, "validation", "请求内容格式不正确");
    }

    // ------------------------------------------------------------ 问答参数

    @Test
    void askValidation() throws Exception {
        expect(asPost("20230001", "/api/ask", "{\"question\":\"转专\"}"), 400, "validation", "至少 4 个字");
        String longQ = "问".repeat(201);
        expect(asPost("20230001", "/api/ask", "{\"question\":\"" + longQ + "\"}"), 400, "validation", "不能超过 200 个字");
        expect(asPost("20230001", "/api/ask/feedback", "{\"ask_id\":99999,\"useful\":true}"), 404, "not_found", "提问记录不存在");
        // 种子数据里 ask #1 属于 20230002，20230001 不能评价别人的提问
        expect(asPost("20230001", "/api/ask/feedback", "{\"ask_id\":1,\"useful\":true}"), 403, "forbidden", "只能评价自己的提问");
    }

    // ------------------------------------------------------------ 知识库参数与边界

    @Test
    void knowledgeValidation() throws Exception {
        expect(asPost("jwc01", "/api/kb/items", "{}"), 400, "validation", "请选择分类");
        expect(asPost("jwc01", "/api/kb/items", "{\"category_id\":999}"), 400, "validation", "分类不存在");
        expect(asPost("jwc01", "/api/kb/items", "{\"category_id\":1,\"question\":\"五个字问题\",\"answer\":\"x\"}"),
                400, "validation", "问题至少 6 个字");
        expect(asPost("jwc01", "/api/kb/items", "{\"category_id\":1,\"question\":\"这是一个足够长的问题标题\",\"answer\":\"太短\"}"),
                400, "validation", "答复至少 30 个字");
        expect(asPost("jwc01", "/api/kb/items/99999/archive", "{\"version\":1}"), 404, "not_found", "知识条目不存在");
        expect(asGet("jwc01", "/api/kb/items/abc"), 404, "not_found", "资源不存在");
        expect(asGet("jwc01", "/api/kb/items/99999"), 404, "not_found", "知识条目不存在");
        // 业务老师不能审核；审核专家才可以；action 非法时报参数错误
        expect(asPost("jwc01", "/api/kb/items/67/review", "{\"version\":1,\"action\":\"approve\",\"note\":\"x\"}"),
                403, "forbidden", "只有审核专家可以审核条目");
        expect(asPost("review01", "/api/kb/items/67/review", "{\"version\":1,\"action\":\"maybe\",\"note\":\"x\"}"),
                400, "validation", "action 只能是 approve 或 reject");
        // 更新：缺少 version
        expect(asPut("jwc01", "/api/kb/items/1", "{\"category_id\":1,\"question\":\"成绩单和在读证明怎么开？\",\"answer\":\"这是一段长度足够通过校验的答复文本，用来验证缺少 version 时会返回 400，而不是覆盖别人的修改。\"}"),
                400, "validation", "缺少 version");
        // CSV 导出：学生越权（角色校验在服务层，提示与知识库维护权限一致）
        expect(asGet("20230001", "/api/kb/export.csv"), 403, "forbidden", "只有业务老师或审核专家可以维护知识库");

        // 收藏：草稿、待审核、已归档条目返回 404，与详情接口一致
        expect(asPost("20230001", "/api/kb/items/8/bookmark", null), 404, "not_found", "知识条目不存在");
        expect(asPost("20230001", "/api/kb/items/67/bookmark", null), 404, "not_found", "知识条目不存在");
        expect(asPost("20230001", "/api/kb/items/68/bookmark", null), 404, "not_found", "知识条目不存在");

        // 已发布条目收藏/取消正常；收藏列表与汇总/运行数据口径一致（20230003 无种子收藏）
        assertEquals(0, asGet("20230003", "/api/ask/summary").body().path("data").path("bookmarks").asInt());
        Result bm = asPost("20230003", "/api/kb/items/33/bookmark", null);
        assertEquals(200, bm.status());
        assertTrue(bm.body().path("data").path("bookmarked").asBoolean());
        assertEquals(1, asGet("20230003", "/api/ask/summary").body().path("data").path("bookmarks").asInt());
        assertEquals(1, asGet("20230003", "/api/bookmarks").body().path("data").size());

        Result unbm = asPost("20230003", "/api/kb/items/33/bookmark", null);
        assertEquals(200, unbm.status());
        assertFalse(unbm.body().path("data").path("bookmarked").asBoolean());
        assertEquals(0, asGet("20230003", "/api/ask/summary").body().path("data").path("bookmarks").asInt());
        assertEquals(0, asGet("20230003", "/api/bookmarks").body().path("data").size());

        // 已发布条目被收藏后归档：不再出现在收藏列表，也不计入汇总与运行数据
        assertEquals(200, asPost("20230003", "/api/kb/items/33/bookmark", null).status());
        Result archived = asPost("jwc01", "/api/kb/items/33/archive", "{\"version\":1}");
        assertEquals(200, archived.status());
        assertEquals(0, asGet("20230003", "/api/bookmarks").body().path("data").size());
        assertEquals(0, asGet("20230003", "/api/ask/summary").body().path("data").path("bookmarks").asInt());
        assertEquals(3, asGet("jwc01", "/api/stats/overview").body().path("data").path("bookmarks").asInt());
    }

    // ------------------------------------------------------------ 工单参数与状态冲突

    @Test
    void ticketValidation() throws Exception {
        expect(asPost("20230001", "/api/tickets", "{\"question\":\"太短了\"}"), 400, "validation", "至少 8 个字");
        expect(asPost("20230001", "/api/tickets", "{\"question\":\"" + "问".repeat(301) + "\"}"), 400, "validation", "不能超过 300 个字");
        expect(asPost("20230001", "/api/tickets", "{\"question\":\"分类不存在时应当报参数错误\",\"category_id\":999}"),
                400, "validation", "分类不存在");
        expect(asGet("jwc01", "/api/tickets/99999"), 404, "not_found", "工单不存在");
        expect(asPost("20230001", "/api/tickets/99999/cancel", null), 404, "not_found", "工单不存在");
        expect(asPost("20230002", "/api/tickets/5/cancel", null), 403, "forbidden", "只能取消自己的工单");

        // 工单 #1 是种子数据里的待受理工单：受理 → 重复受理 409（details.current_status=accepted）
        Result accepted = asPost("jwc01", "/api/tickets/1/accept", null);
        assertEquals(200, accepted.status(), "老师受理待处理工单");
        assertEquals("accepted", accepted.body().path("data").path("status").asText());

        Result again = asPost("xsc01", "/api/tickets/1/accept", null);
        assertEquals(409, again.status());
        assertEquals("conflict", again.errCode());
        assertEquals("accepted", again.body().path("details").path("current_status").asText(), "冲突返回当前状态");

        expect(asPost("jwc01", "/api/tickets/1/answer", "{\"answer\":\"太短\"}"), 400, "validation", "至少 10 个字");
        expect(asPost("20230001", "/api/tickets/1/rate", "{\"rating\":0}"), 400, "validation", "满意度必须是 1-5 星");
        expect(asPost("20230002", "/api/tickets/1/rate", "{\"rating\":5}"), 403, "forbidden", "只能评价自己的工单");
        // 状态不符：工单 #1 已受理但还没答复，不能直接评价
        expect(asPost("20230001", "/api/tickets/1/rate", "{\"rating\":5}"), 409, "conflict", "只有已答复的工单可以评价");
        // 未答复的工单不能沉淀为知识
        expect(asPost("jwc01", "/api/tickets/1/to-kb", null), 409, "conflict", "只有已答复或已关闭的工单可以沉淀为知识");

        // 工单关联 ask_id：只能绑定自己的提问记录
        long askA = asPost("20230001", "/api/ask", "{\"question\":\"测试提问：图书馆占座问题该找哪个部门处理？\"}")
                .body().path("data").path("ask_id").asLong();
        assertTrue(askA > 0, "学生 A 提问应返回 ask_id");
        expect(asPost("20230002", "/api/tickets",
                "{\"question\":\"拿他人提问记录来建单的测试用例\",\"ask_id\":" + askA + "}"),
                400, "validation", "提问记录不存在或不属于当前用户");
        Result logsA = asGet("20230001", "/api/ask/logs");
        boolean aUnbound = true;
        for (JsonNode item : logsA.body().path("data")) {
            if (item.path("id").asLong() == askA) {
                aUnbound = item.path("ticket_code").asText("").isBlank();
            }
        }
        assertTrue(aUnbound, "学生 A 的提问记录不应被改写绑定");
        expect(asPost("20230002", "/api/tickets",
                "{\"question\":\"关联不存在的提问记录来建单的测试\",\"ask_id\":99999}"),
                400, "validation", "提问记录不存在或不属于当前用户");
        long askB = asPost("20230002", "/api/ask", "{\"question\":\"测试提问：工单如何绑定自己的提问记录？\"}")
                .body().path("data").path("ask_id").asLong();
        Result bound = asPost("20230002", "/api/tickets",
                "{\"question\":\"绑定自己提问记录的建单测试\",\"ask_id\":" + askB + "}");
        assertEquals(200, bound.status(), "绑定自己的提问记录应成功");
        Result logsB = asGet("20230002", "/api/ask/logs");
        boolean bBound = false;
        for (JsonNode item : logsB.body().path("data")) {
            if (item.path("id").asLong() == askB) {
                bBound = !item.path("ticket_code").asText("").isBlank();
            }
        }
        assertTrue(bBound, "学生 B 的提问记录应绑定到新工单");
    }

    // ------------------------------------------------------------ 路由兜底

    @Test
    void unknownRoutesAndMethods() throws Exception {
        expect(asGet("jwc01", "/api/not-a-real-route"), 404, "not_found", "接口不存在");
        expect(call(delete("/api/kb/items").with(user("jwc01")).with(csrf())), 404, "not_found", "接口不存在");
        // 角色边界：staff 可以看运行数据，学生不行
        assertEquals(200, asGet("jwc01", "/api/stats/overview").status(), "业务老师可查看运行数据");
        expect(asGet("20230001", "/api/stats/overview"), 403, "forbidden", "当前角色无权执行该操作");
        expect(asGet("20230001", "/api/stats/missed.csv"), 403, "forbidden", "当前角色无权执行该操作");
    }
}