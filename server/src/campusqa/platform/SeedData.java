package campusqa.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 演示数据装载：用户、分类、知识条目、工单、提问日志、收藏、审计事件。
 * 只在 users 表为空时执行，重复启动不会重复插入；时间统一取 {@link Config#localNow()}。
 *
 * <p>H2 适配点：种子数据里 users / categories / tickets 显式指定了主键，
 * 播种完成后要把三张表的自增序列推到 max(id)+1，否则后续新建记录会主键冲突。
 */
@Component
public class SeedData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedData.class);

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static final String[][] USERS = {
            {"1", "20230001", "张小满", "student", "信息科学与工程学院"},
            {"2", "20230002", "林清和", "student", "商学院"},
            {"3", "20230003", "周予安", "student", "海洋学院（梅山校区）"},
            {"4", "jwc01", "王老师", "staff", "教务处学籍科"},
            {"5", "xsc01", "陈老师", "staff", "学生发展与服务处"},
            {"6", "review01", "李老师", "expert", "学校办公室（政策审核）"},
            {"7", "review02", "赵老师", "expert", "学生发展与服务处（业务审核）"}
    };

    private static final String[][] CATEGORIES = {
            {"1", "学籍与档案", "xueji", "学籍异动、证明开具、档案转递"},
            {"2", "教务与选课", "jiaowu", "选课退课、转专业、培养方案"},
            {"3", "考试与成绩", "kaoshi", "缓考补考、成绩复核、重修"},
            {"4", "奖助学金与资助", "zizhu", "助学贷款、困难认定、奖助学金"},
            {"5", "宿舍与住宿", "sushe", "调寝、校外住宿、住宿费、门禁"},
            {"6", "图书馆与学习空间", "tushuguan", "借阅、续借、座位与研修室"},
            {"7", "校园卡与缴费", "xiaoyuanka", "一卡通挂失补办、学杂费"},
            {"8", "请假与考勤", "qingjia", "请假审批、课堂考勤、旷课处理"},
            {"9", "实习就业", "jiuye", "三方协议、解约、就业方案与档案"},
            {"10", "毕业与学位", "biye", "毕业条件、学位授予、离校手续"},
            {"11", "校园服务与信息化", "wangluo", "校园网、邮箱、班车、体育场馆"},
            {"12", "安全与心理支持", "anquan", "心理咨询、危机干预、报警求助"}
    };

    @Override
    public void run(ApplicationArguments args) {
        seedIfEmpty();
    }

    /** 库为空才播种基础数据；每次启动都会按问题文本补齐缺失的额外示例，已有记录不重复插入。 */
    public static boolean seedIfEmpty() {
        boolean seeded = Db.tx(c -> {
            long n = Db.count(c, "SELECT COUNT(*) AS n FROM users");
            if (n > 0) return false;
            seed(c);
            return true;
        });
        if (seeded) {
            restartSequence("users", USERS.length + 1);
            restartSequence("categories", CATEGORIES.length + 1);
            restartSequence("tickets", 6);
        }
        int added = ensureExamples();
        if (seeded || added > 0) {
            log.info("演示数据就绪：基础知识 {} 条、额外示例 {} 条（本次新增 {} 条）、用户 {} 个、工单 5 张",
                    SeedItems.ALL.size(), SeedItems.EXAMPLES.size(), added, USERS.length);
        }
        return seeded;
    }

    /** H2：显式指定主键后把自增列起点推到 next。 */
    private static void restartSequence(String table, long next) {
        Db.exec("ALTER TABLE " + table + " ALTER COLUMN id RESTART WITH " + next);
    }

    public static void seed(Connection c) throws SQLException {
        String now = Config.localNow().format(TS);
        String pwd = Passwords.hash(Config.DEMO_PASSWORD);

        for (String[] u : USERS) {
            Db.exec(c, "INSERT INTO users(id,username,name,role,dept,password_hash,created_at) VALUES(?,?,?,?,?,?,?)",
                    Long.parseLong(u[0]), u[1], u[2], u[3], u[4], pwd, now);
        }
        for (String[] cat : CATEGORIES) {
            Db.exec(c, "INSERT INTO categories(id,name,slug,description,sort_no) VALUES(?,?,?,?,?)",
                    Long.parseLong(cat[0]), cat[1], cat[2], cat[3], Integer.parseInt(cat[0]));
        }

        int idx = 0;
        for (SeedItems.Seed s : SeedItems.ALL) {
            idx++;
            insertSeedItem(c, s, idx);
        }

        seedTickets(c);
        seedAsks(c);
        seedBookmarks(c);

        Db.exec(c, "INSERT INTO events(at,actor_id,actor_name,action,target_type,target_id,detail) VALUES(?,?,?,?,?,?,?)",
                now, 1L, "系统", "system.seed", "system", null,
                "导入演示数据：" + (SeedItems.ALL.size() + SeedItems.EXAMPLES.size()) + " 条知识、5 张工单");
        Db.exec(c, "INSERT INTO meta(k,v) VALUES('seeded_at',?)", now);
        Db.exec(c, "INSERT INTO meta(k,v) VALUES('schema_version','2')");
    }

    /** 为已有数据库补齐缺失的额外演示样例；按问题文本判重，重复启动不会重复插入。 */
    private static int ensureExamples() {
        return Db.tx(c -> {
            int added = 0;
            int idx = SeedItems.ALL.size();
            for (SeedItems.Seed s : SeedItems.EXAMPLES) {
                idx++;
                Row exists = Db.one(c, "SELECT id FROM kb_items WHERE question = ?", s.question());
                if (exists != null) continue;
                insertSeedItem(c, s, idx);
                added++;
            }
            if (added > 0) {
                Db.exec(c, "INSERT INTO events(at,actor_id,actor_name,action,target_type,target_id,detail) VALUES(?,?,?,?,?,?,?)",
                        Config.localNow().format(TS), 1L, "系统", "system.seed.examples", "system", null,
                        "补充演示样例：" + added + " 条知识（含待审核、草稿、已归档）");
            }
            return added;
        });
    }

    private static void insertSeedItem(Connection c, SeedItems.Seed s, int idx) throws SQLException {
        long catId = categoryId(c, s.category());
        long author = authorFor(s.category(), idx);
        boolean reviewed = "published".equals(s.status());
        long reviewer = reviewed ? (idx % 2 == 0 ? 6 : 7) : 0;
        int version = switch (s.status()) {
            case "pending_review" -> 2;
            case "archived" -> 3;
            default -> 1;
        };
        int views = 24 + (idx * 37) % 260;
        int helpful = Math.max(3, (int) (views * (0.28 + (idx % 5) * 0.06)));
        int unhelpful = (idx * 3) % 9;
        String created = ts(60 - (idx % 45), 9 + idx % 8, (idx * 7) % 60);
        String updated = ts(20 - (idx % 18), 10 + idx % 7, (idx * 11) % 60);
        long id = Db.insert(c, """
                INSERT INTO kb_items(category_id,question,answer,steps,dept,channel,basis,tags,source_note,
                  status,version,author_id,reviewer_id,review_note,views,helpful,unhelpful,created_at,updated_at,published_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                catId, s.question(), s.answer(), s.steps(), s.dept(), s.channel(), s.basis(), s.tags(), s.source(),
                s.status(), version, author, reviewer == 0 ? null : reviewer,
                "published".equals(s.status()) ? "内容与来源已核对" : "",
                views, helpful, unhelpful, created, updated,
                "published".equals(s.status()) ? updated : null);

        String snap = "{\"question\":\"" + s.question().replace("\"", "\\\"") + "\",\"status\":\"" + s.status() + "\"}";
        Db.exec(c, """
                INSERT INTO kb_revisions(item_id,version,action,snapshot,editor_id,note,created_at)
                VALUES(?,?,?,?,?,?,?)""",
                id, version, "seed", snap, author, "种子数据初始化", created);
    }

    private static long categoryId(Connection c, String name) throws SQLException {
        Row row = Db.one(c, "SELECT id FROM categories WHERE name=?", name);
        if (row == null) throw new SQLException("未知分类：" + name);
        return row.l("id");
    }

    private static long authorFor(String category, int idx) {
        return switch (category) {
            case "奖助学金与资助", "宿舍与住宿", "安全与心理支持" -> 5L;
            case "图书馆与学习空间", "校园服务与信息化" -> 5L;
            default -> 4L;
        };
    }

    private static void seedTickets(Connection c) throws SQLException {
        insertTicket(c, 1, "WX-20261126-0001", 1, "宿舍楼热水供应时间太短，晚上十一点就停了，能不能延长到十二点？",
                5, "pending", "urgent", null, "", null, null, null, "", 0, ts(2, 21, 40), ts(2, 21, 40));
        insertTicket(c, 2, "WX-20261124-0002", 2, "辅修的学士学位证书什么时候发？需要单独申请吗？",
                10, "pending", "normal", null, "", null, null, null, "", 0, ts(4, 10, 12), ts(4, 10, 12));
        insertTicket(c, 3, "WX-20261123-0001", 3, "补办校园卡后图书馆闸机刷不进，当天能进馆吗？",
                7, "answered", "normal", 5L,
                "补卡后门禁和闸机权限一般隔天同步。当天可以先用“校园码”被扫或刷脸通过；如果闸机没有刷脸设备，请到一楼服务台出示新卡和身份证登记入馆。隔天仍无法通行，请把卡号报给楼栋管理员或图书馆一楼服务台（87600880）更新权限。",
                ts(1, 15, 20), null, null, "", 0, ts(5, 9, 5), ts(1, 15, 20));
        insertTicket(c, 4, "WX-20261120-0001", 2, "已经毕业两年，还能回学校打印成绩单吗？需要带什么材料？",
                1, "closed", "normal", 4L,
                "可以。2000届及以后的毕业生可在教务系统申请电子成绩单；需要纸质盖章件的，携带身份证到教务处办理，也可委托他人代办（附委托书和双方身份证复印件）。建议先电话确认办公时间。",
                ts(7, 11, 0), ts(6, 9, 30), 5, "回复很快，还给了具体窗口，赞。", 0,
                ts(8, 16, 45), ts(6, 9, 30));
        insertTicket(c, 5, "WX-20261125-0001", 1, "转专业面试一般问什么？需要准备作品或成绩单吗？",
                2, "accepted", "normal", 4L, "", null, null, null, "", 0, ts(3, 14, 20), ts(2, 9, 10));
    }

    private static void insertTicket(Connection c, long id, String code, long userId, String question,
                                     long categoryId, String status, String priority, Long assignee,
                                     String answer, String answerAt, String closedAt, Integer rating,
                                     String ratingComment, long kbItemId, String createdAt, String updatedAt) throws SQLException {
        Db.exec(c, """
                INSERT INTO tickets(id,code,user_id,question,category_id,status,priority,assignee_id,answer,answer_at,
                  closed_at,rating,rating_comment,kb_item_id,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                id, code, userId, question, categoryId, status, priority, assignee, answer, answerAt,
                closedAt, rating, ratingComment, kbItemId == 0 ? null : kbItemId, createdAt, updatedAt);
    }

    private static void seedAsks(Connection c) throws SQLException {
        Object[][] data = {
                {"转专业什么时候申请？", "转专业什么时候申请？需要什么条件？", 0.93, "", 0, 9, 12},
                {"校园卡丢了怎么补办", "校园卡丢了怎么挂失补办？", 0.91, "", 0, 10, 5},
                {"期末生病不能考试怎么办", "期末因病不能考试，怎么申请缓考？", 0.88, "", 0, 11, 26},
                {"图书馆能借几本书", "本科生能借多少本书？借多久？", 0.86, "", 0, 14, 40},
                {"宿舍能换个寝室吗", "想调换寝室，什么时候申请？", 0.83, "", 0, 16, 8},
                {"三方协议怎么签", "三方协议怎么签？", 0.9, "", 0, 20, 15},
                {"助学贷款需要什么材料", "国家助学贷款怎么申请？额度多少？", 0.89, "", 1, 9, 30},
                {"补考成绩怎么算", "补考什么时候考？成绩怎么算？", 0.87, "", 1, 11, 18},
                {"心理咨询怎么预约", "心里难受，想找心理咨询怎么预约？", 0.92, "", 1, 15, 44},
                {"学位课程多少分才能拿学位", "学位课程不到75分，还能拿到学位吗？什么情况不授学位？", 0.81, "", 1, 19, 22},
                {"校园网密码忘了", "上网密码忘了怎么重置？", 0.9, "", 1, 21, 3},
                {"想申请校外住宿", "可以申请校外住宿吗？", 0.85, "", 2, 10, 12},
                {"成绩有异议怎么查卷", "对成绩有异议怎么复核？", 0.84, "", 2, 13, 27},
                {"学费什么时候交", "学费、住宿费什么时候交？怎么交？", 0.86, "", 2, 16, 35},
                {"电动车能骑进学校吗", "校内电动车、机动车能骑吗？", 0.79, "", 2, 20, 11},
                {"快递点在哪里", "快递点在哪里？校内有快递驿站吗？", 0.86, "", 2, 21, 46},
                {"校园网老掉线", "校园网老是掉线怎么办？", 0.88, "", 3, 9, 20},
                {"报到证丢了", "报到证丢了怎么补办？", 0.82, "", 3, 11, 33},
                {"图书逾期费多少", "图书逾期费多少？逾期了怎么办？", 0.87, "", 3, 14, 9},
                {"转专业面试难吗", "转专业什么时候申请？需要什么条件？", 0.72, "", 3, 18, 41},
                {"附近有什么好吃的", null, 0.08, "", 3, 19, 55},
                {"助学金什么时候评定", "国家助学金什么时候评？怎么评？", 0.85, "", 4, 10, 25},
                {"学生证补办", "学生证丢了怎么补办？", 0.86, "", 4, 12, 38},
                {"结业能换毕业证吗", "结业了还能换毕业证吗？", 0.83, "", 4, 15, 17},
                {"校医院晚上开门吗", "半夜生病、校医院能看吗？需要急诊怎么办？", 0.78, "", 4, 21, 2},
                {"怎么申请勤工助学", null, 0.31, "", 5, 10, 44},
                {"就业协议书解约", "签了协议想解约怎么办？", 0.84, "", 5, 13, 6},
                {"研修室怎么预约", "图书馆座位和研修室怎么预约？", 0.87, "", 5, 16, 29},
                {"宿舍门禁几点关", "宿舍门禁和晚归有什么规定？", 0.8, "", 5, 22, 13},
                {"成绩单怎么开", "成绩单和在读证明怎么开？", 0.88, "", 6, 9, 51},
                {"医保怎么报销", null, 0.18, "", 6, 14, 23},
                {"我不想活了", null, 0.0, "心理危机", 2, 23, 31},
                {"室友被人威胁了怎么办", null, 0.0, "人身安全", 6, 20, 5}
        };
        int i = 0;
        for (Object[] d : data) {
            i++;
            String q = (String) d[0];
            String matched = (String) d[1];
            double score = (Double) d[2];
            String risk = (String) d[3];
            int daysAgo = (Integer) d[4];
            int hour = (Integer) d[5];
            int minute = (Integer) d[6];
            Long itemId = null;
            if (matched != null) {
                Row r = Db.one(c, "SELECT id FROM kb_items WHERE question=?", matched);
                if (r != null) itemId = r.l("id");
            }
            long userId = 1 + (i % 3);
            String channel = (i % 7 == 0) ? "ticket" : "qa";
            Db.exec(c, """
                    INSERT INTO asks(user_id,question,matched_item_id,score,hit,channel,risk_tag,ticket_id,rating,created_at)
                    VALUES(?,?,?,?,?,?,?,?,?,?)""",
                    userId, q, itemId, score, (itemId != null && score >= 0.42) ? 1 : 0, channel, risk,
                    (i % 7 == 0) ? 1 : null, (i % 5 == 0) ? 4 + (i % 2) : null, ts(daysAgo, hour, minute));
        }
    }

    private static void seedBookmarks(Connection c) throws SQLException {
        List<String> qs = List.of("转专业什么时候申请？需要什么条件？", "本科生能借多少本书？借多久？");
        for (String q : qs) {
            Row r = Db.one(c, "SELECT id FROM kb_items WHERE question=?", q);
            if (r != null) {
                Db.exec(c, "INSERT INTO bookmarks(user_id,item_id,created_at) VALUES(?,?,?)", 1L, r.l("id"), ts(3, 9, 0));
            }
        }
        Row r = Db.one(c, "SELECT id FROM kb_items WHERE question=?", "三方协议怎么签？");
        if (r != null) Db.exec(c, "INSERT INTO bookmarks(user_id,item_id,created_at) VALUES(?,?,?)", 2L, r.l("id"), ts(2, 15, 30));
    }

    private static String ts(int daysAgo, int hour, int minute) {
        return Config.localNow().minusDays(daysAgo).withHour(Math.min(hour, 23)).withMinute(minute)
                .withSecond(0).withNano(0).format(TS);
    }
}