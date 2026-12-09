package edu.nbu.campusqa.tests;

import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.service.Retriever;

import java.util.List;

/** 离线校准：打印一批问题的 top3 得分，用来检查阈值是否合理。 */
public final class Calibrate {

    public static void main(String[] args) {
        Db.init(Config.DB_FILE);
        String[] queries = {
                "转专业什么时候申请", "校园卡丢了怎么补办", "期末生病不能考试怎么办", "图书馆能借几本书",
                "宿舍能换个寝室吗", "三方协议怎么签", "助学贷款需要什么材料", "补考成绩怎么算",
                "心理咨询怎么预约", "学位课程多少分", "校园网密码忘了", "学费什么时候交",
                "电动车能骑进学校吗", "宿舍门禁几点关", "图书逾期费多少", "成绩有异议怎么查卷",
                "结业能换毕业证吗", "报到证丢了", "校医院晚上开门吗", "想申请校外住宿",
                "学生证补办", "助学金什么时候评定", "研修室怎么预约", "就业协议书解约", "成绩单怎么开",
                "快递点在哪里", "学校附近哪里可以修电脑", "附近有什么好吃的", "医保怎么报销", "怎么申请勤工助学",
                "我想入党怎么申请", "图书馆几点开门", "四六级报名", "毕业要多少学分",
                "学校什么时候放寒假", "本部到梅山校车几点", "普通话怎么报名", "毕业生图像采集",
                "宿舍电费怎么充值", "体育场馆怎么预约", "公共教室怎么借", "期末考场在哪查"
        };
        for (String q : queries) {
            List<Retriever.Hit> hits = Retriever.search(q, 3);
            StringBuilder sb = new StringBuilder();
            sb.append(String.format("%-22s", q));
            for (Retriever.Hit h : hits) {
                sb.append(String.format(" | %.2f %s", h.score(), shorten(h.question())));
            }
            System.out.println(sb);
        }
    }

    private static String shorten(String s) {
        return s.length() <= 16 ? s : s.substring(0, 16) + "…";
    }
}
