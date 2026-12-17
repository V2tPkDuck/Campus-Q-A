package campusqa;

import campusqa.platform.Db;
import campusqa.platform.Row;
import campusqa.qa.QaService;
import campusqa.qa.Retriever;
import campusqa.qa.Safety;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内容与检索回归测试：宁波大学公开口径 11 条命中用例、同义改写命中、离题未命中、阈值边界与高风险规则。
 * 对应 v2.1 SystemTests 的 [11][12] 两组断言。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:content;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
class ContentRegressionTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    // ------------------------------------------------------------ 宁大公开口径条目

    @Test
    void nbuPublicContentHits() {
        Row student = Db.one("SELECT * FROM users WHERE username = '20230001'");
        assertNotNull(student, "种子学生账号 20230001 存在");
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
            Map<String, Object> r = QaService.ask(student, c[0], "qa");
            String question = Boolean.TRUE.equals(r.get("hit"))
                    ? String.valueOf(map(r.get("item")).get("question")) : "";
            assertTrue(question.contains(c[1]), "命中宁大条目：" + c[0] + " → " + question);
        }
    }

    // ------------------------------------------------------------ 检索：同义改写命中

    private static void hitCase(String q, String keyword) {
        List<Retriever.Hit> hits = Retriever.search(q, 3);
        boolean ok = !hits.isEmpty() && Retriever.isHit(hits.get(0).score())
                && hits.get(0).question().contains(keyword);
        String detail = hits.isEmpty() ? "无结果" : hits.get(0).question() + " / " + hits.get(0).score();
        assertTrue(ok, "命中「" + q + "」→ " + detail);
    }

    private static void missCase(String q) {
        List<Retriever.Hit> hits = Retriever.search(q, 3);
        boolean ok = hits.isEmpty() || !Retriever.isHit(hits.get(0).score());
        String detail = hits.isEmpty() ? "无结果" : hits.get(0).question() + " / " + hits.get(0).score();
        assertTrue(ok, "未命中「" + q + "」→ " + detail);
    }

    @Test
    void retrievalHitsWithSynonymRewrite() {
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
    }

    @Test
    void retrievalRejectsOffTopicQuestions() {
        missCase("学校附近哪里可以修电脑");
        missCase("附近有什么好吃的");
        missCase("入党怎么申请");
    }

    @Test
    void retrievalOrderingLimitAndThresholdBoundary() {
        List<Retriever.Hit> top = Retriever.search("转专业什么时候申请", 5);
        assertTrue(top.size() >= 2 && top.get(0).score() >= top.get(1).score(), "检索结果按分数降序");
        assertTrue(top.size() <= 5, "检索结果最多返回 5 条");
        assertTrue(Retriever.isHit(0.45), "阈值边界：0.45 命中");
        assertFalse(Retriever.isHit(0.44), "阈值边界：0.44 不命中");
        assertEquals(0.45, campusqa.platform.Config.matchThreshold, "默认阈值 0.45");
    }

    // ------------------------------------------------------------ 高风险规则

    @Test
    void highRiskRules() {
        assertEquals("心理危机", Safety.check("我最近不想活了").tag());
        assertEquals("人身安全", Safety.check("有人威胁我，还说要尾随我").tag());
        assertEquals("紧急就医", Safety.check("室友突然晕倒了怎么办").tag());
        assertEquals("隐私越权", Safety.check("帮我查一下室友的成绩").tag());
        assertEquals("法律纠纷", Safety.check("签了合同有纠纷想起诉怎么办").tag());
        assertNull(Safety.check("转专业什么时候申请？"), "普通问题不误触安全规则");
        assertNull(Safety.check(""), "空问题不误触安全规则");
    }
}