package edu.nbu.campusqa.tests;

import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.core.Row;
import edu.nbu.campusqa.seed.Schema;
import edu.nbu.campusqa.seed.Seeder;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 演示数据脚本：不是测试用例，用来把「有业务痕迹」的数据库准备好，方便录屏与截图。
 *
 * 用法（在 java版 目录下，先停掉服务）：
 *   java -Dfile.encoding=UTF-8 -cp "out;lib/*" edu.nbu.campusqa.tests.DemoData
 *
 * 生成内容：近 7 天 41 次提问（31 次命中）、6 张不同状态的工单、若干知识浏览量。
 * 幂等：meta 表写入 demo_seeded 后再次执行会直接跳过，避免重复灌数据。
 */
public final class DemoData {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private DemoData() {}

    public static void main(String[] args) {
        Db.init(Config.DB_FILE);
        Db.tx(c -> {
            Schema.migrate(c);
            return null;
        });
        Seeder.seedIfEmpty();
        if (Db.one("SELECT value FROM meta WHERE key = 'demo_seeded'") != null) {
            System.out.println("演示数据已存在，跳过。如需重灌：删掉 data/campus_qa.db 后重启服务再执行本脚本。");
            return;
        }

        long student1 = userId("20230001");
        long student2 = userId("20230002");
        long student3 = userId("20230003");
        long jwc = userId("jwc01");
        long xsc = userId("xsc01");

        Db.tx(c -> {
            // ---------- 近 7 天提问流水：用于命中率与趋势图 ----------
            // {天数前, 提问人, 问题, 命中条目 id 或 0, 分数}
            Object[][] asks = {
                    {6, student1, "图书馆几点开门", 41, 0.88},
                    {6, student2, "四六级什么时候报名", 38, 0.93},
                    {6, student1, "学校附近哪里可以修电脑", 0, 0.27},
                    {6, student3, "医保怎么报销", 47, 0.99},
                    {6, student2, "宿舍能调换吗", 24, 0.56},

                    {5, student1, "转专业怎么申请", 12, 0.99},
                    {5, student3, "校园卡丢了怎么补办", 30, 0.91},
                    {5, student2, "食堂有什么好吃的", 0, 0.17},
                    {5, student1, "成绩单在哪里打印", 33, 0.86},

                    {4, student2, "国家励志奖学金什么时候发", 20, 0.94},
                    {4, student1, "请假三天需要谁审批", 28, 0.89},
                    {4, student3, "宿舍热水几点供应", 25, 0.72},
                    {4, student1, "毕业要修多少学分", 52, 0.48},
                    {4, student2, "校医院急诊怎么走", 45, 0.53},
                    {4, student3, "补办身份证要多久", 0, 0.31},

                    {3, student1, "助学金申请需要什么材料", 21, 0.92},
                    {3, student2, "缓考怎么申请", 15, 0.87},
                    {3, student3, "图书馆能借几本书", 42, 0.65},
                    {3, student1, "校园网怎么连", 35, 0.9},
                    {3, student2, "校外实习要报备吗", 37, 0.83},
                    {3, student3, "转专业面试考什么", 13, 0.79},
                    {3, student1, "入党怎么申请", 0, 0.43},

                    {2, student2, "学分绩点怎么算", 14, 0.88},
                    {2, student1, "宿舍熄灯时间", 26, 0.7},
                    {2, student3, "校园卡怎么充值", 31, 0.9},
                    {2, student2, "毕业生档案寄到哪里", 53, 0.85},
                    {2, student1, "校车时刻表", 0, 0.29},

                    {1, student3, "考试作弊有什么后果", 16, 0.86},
                    {1, student1, "心理中心怎么预约", 50, 0.99},
                    {1, student2, "勤工助学怎么报名", 48, 0.89},
                    {1, student1, "校园卡闸机刷不开", 0, 0.38},
                    {1, student3, "图书馆占座怎么处理", 43, 0.74},
                    {1, student2, "学位证什么时候发", 54, 0.48},
                    {1, student1, "宿舍可以用吹风机吗", 27, 0.81},
                    {1, student3, "医保卡在哪里领", 47, 0.9},

                    {0, student1, "图书馆几点开门", 41, 0.88},
                    {0, student2, "转专业怎么申请", 12, 0.99},
                    {0, student3, "学校附近哪里可以修电脑", 0, 0.27},
                    {0, student1, "四六级什么时候报名", 38, 0.93},
                    {0, student2, "食堂有什么好吃的", 0, 0.17},
                    {0, student3, "医保怎么报销", 47, 0.99}
            };
            for (Object[] a : asks) {
                int daysAgo = (int) a[0];
                String at = LocalDateTime.now().minusDays(daysAgo)
                        .withHour(8 + (daysAgo * 3) % 10).withMinute((daysAgo * 7) % 60).format(DT);
                long itemId = ((Number) a[3]).longValue();
                double score = ((Number) a[4]).doubleValue();
                Db.insert(c, """
                        INSERT INTO asks(user_id,question,matched_item_id,score,hit,channel,risk_tag,created_at)
                        VALUES(?,?,?,?,?,'qa','',?)""",
                        ((Number) a[1]).longValue(), a[2], itemId == 0 ? null : itemId, score, itemId == 0 ? 0 : 1, at);
            }

            // ---------- 工单：覆盖 5 种状态，其中 2 张故意压在 48 小时以上 ----------
            long t1 = ticket(c, student1, "校医院周末能看牙科吗？平时上课没时间，只有周六有空。",
                    12, "pending", "normal", null, "", null, "", "",
                    LocalDateTime.now().minusDays(3).withHour(21).withMinute(12).format(DT));
            ticket(c, student2, "宿舍楼下快递柜总是满的，能不能增加一组？晚上取件经常没格子。",
                    5, "pending", "normal", null, "", null, "", "",
                    LocalDateTime.now().minusDays(4).withHour(10).withMinute(5).format(DT));
            long t3 = ticket(c, student1, "转专业面试结果什么时候公布？已经面完一周了。",
                    2, "accepted", "normal", jwc, "", null, "", null,
                    LocalDateTime.now().minusDays(2).withHour(14).withMinute(30).format(DT));
            ticket(c, student3, "校园卡在宿舍闸机刷不开，显示无效卡，今天已经两次了。",
                    7, "answered", "urgent", xsc,
                    "先到师生服务中心 A 座 1 楼卡务窗口做卡面检测；如果是消磁可现场免费重写，约 10 分钟。"
                            + "临时进出可让宿管登记放行。",
                    LocalDateTime.now().minusDays(1).withHour(16).withMinute(20).format(DT),
                    "", null, LocalDateTime.now().minusDays(1).withHour(9).withMinute(40).format(DT));
            ticket(c, student2, "成绩单怎么打印？出国申请需要中英文对照版。",
                    3, "closed", "normal", jwc,
                    "自助打印机在行政楼一楼大厅，刷校园卡即可；中英文对照版需在教务处网站提交申请，3 个工作日后来取。",
                    LocalDateTime.now().minusDays(5).withHour(15).withMinute(0).format(DT),
                    LocalDateTime.now().minusDays(4).withHour(10).withMinute(20).format(DT),
                    "老师回复很快，材料清单一次说清了。",
                    LocalDateTime.now().minusDays(5).withHour(9).withMinute(15).format(DT));
            ticket(c, student3, "校园网密码忘了，自助重置一直提示身份信息不匹配。",
                    11, "cancelled", "normal", null, "", null, "", null,
                    LocalDateTime.now().minusDays(2).withHour(19).withMinute(45).format(DT));

            // t1 的追问链路：让「我的提问」里有一条从提问转工单的记录
            Db.exec(c, "UPDATE asks SET ticket_id = ? WHERE id = (SELECT MAX(id) FROM asks WHERE question LIKE '宿舍热水%')", t1);
            Db.exec(c, "UPDATE asks SET ticket_id = ? WHERE id = (SELECT MAX(id) FROM asks WHERE question LIKE '转专业面试结果%')", t3);

            // ---------- 知识条目热度：热门问题榜用 views ----------
            Db.exec(c, "UPDATE kb_items SET views = views + 128, helpful = helpful + 41 WHERE id = 41");
            Db.exec(c, "UPDATE kb_items SET views = views + 96, helpful = helpful + 33 WHERE id = 12");
            Db.exec(c, "UPDATE kb_items SET views = views + 74, helpful = helpful + 20 WHERE id = 47");
            Db.exec(c, "UPDATE kb_items SET views = views + 63, helpful = helpful + 18 WHERE id = 38");
            Db.exec(c, "UPDATE kb_items SET views = views + 41, helpful = helpful + 12 WHERE id = 24");

            Db.exec(c, "INSERT INTO meta(key,value) VALUES('demo_seeded', ?)", Config.now());
            return null;
        });

        System.out.println("演示数据写入完成：41 条提问、6 张工单、5 条知识热度。");
        System.out.println("数据库：" + Config.DB_FILE);
    }

    private static long userId(String username) {
        Row r = Db.one("SELECT id FROM users WHERE username = ?", username);
        if (r == null) throw new IllegalStateException("找不到演示账号 " + username + "，请先让服务完成一次初始化");
        return r.l("id");
    }

    private static long userId(java.sql.Connection c, String username) {
        try {
            Row r = Db.one(c, "SELECT id FROM users WHERE username = ?", username);
            if (r == null) throw new IllegalStateException("找不到演示账号 " + username);
            return r.l("id");
        } catch (java.sql.SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private static long ticket(java.sql.Connection c, long userId, String question, int categoryId,
                               String status, String priority, Long assignee, String answer, String answerAt,
                               String closedAt, String ratingComment, String createdAt) {
        try {
            String code = nextCode(c, createdAt.substring(0, 10).replace("-", ""));
            String nowTime = Config.now();
            return Db.insert(c, """
                    INSERT INTO tickets(code,user_id,question,category_id,status,priority,assignee_id,answer,answer_at,
                      closed_at,rating,rating_comment,kb_item_id,created_at,updated_at)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NULL,?,?)""",
                    code, userId, question, categoryId, status, priority, assignee, answer,
                    answerAt == null || answerAt.isEmpty() ? null : answerAt,
                    closedAt == null || closedAt.isEmpty() ? null : closedAt,
                    "closed".equals(status) ? 5 : null, ratingComment == null ? "" : ratingComment, createdAt, nowTime);
        } catch (java.sql.SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private static String nextCode(java.sql.Connection c, String yyyymmdd) throws java.sql.SQLException {
        String prefix = "WX-" + yyyymmdd + "-";
        Row r = Db.one(c, "SELECT MAX(CAST(substr(code, 13) AS INTEGER)) AS mx FROM tickets WHERE code LIKE ?",
                prefix + "%");
        long next = (r == null || r.get("mx") == null ? 0 : r.l("mx")) + 1;
        return prefix + String.format("%04d", next);
    }
}
