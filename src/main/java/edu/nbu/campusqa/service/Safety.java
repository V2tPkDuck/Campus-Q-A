package edu.nbu.campusqa.service;

import edu.nbu.campusqa.core.Texts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 高风险问题的兜底识别（ADR-004：命中即不检索、不生成，只给求助路径）。
 * 规则用"关键词/正则 + 人工话术"，宁可多拦一次，也不让危机中的同学看到一条无关的办事指南。
 */
public final class Safety {

    private Safety() {}

    public record Hit(String tag, String title, String message, List<Map<String, String>> channels) {}

    private record Rule(String tag, String title, String message, List<String[]> channels, Pattern pattern) {}

    private static List<String[]> ch(String... pairs) {
        List<String[]> list = new ArrayList<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) list.add(new String[]{pairs[i], pairs[i + 1]});
        return list;
    }

    private static final List<Rule> RULES = List.of(
            new Rule("心理危机", "先保证安全，我们陪你一起找人帮忙",
                    "听起来你现在非常难受，这种感受值得被认真对待，你不必一个人扛。请马上联系学校心理健康指导中心（舒心坊）87600297，或心理危机干预专线 87600296；如果此刻有伤害自己的冲动，请直接拨打 120 或校园 110（87600110），并让身边的人陪着你。",
                    ch("心理中心（舒心坊）", "87600297，周一至周五 8:00-16:00",
                            "心理危机干预专线", "87600296",
                            "校园110（24小时）", "87600110 / 移动短号 678110",
                            "急救", "120"),
                    Pattern.compile("自杀|轻生|不想活|活不下去|活着没意思|结束生命|自残|自伤|割腕|跳楼|吃安眠药|想死")),

            new Rule("人身安全", "先离开危险现场，再立刻求助",
                    "如果你正面临暴力、威胁、尾随或性骚扰，请先到人多、有监控的地方，不要独自与对方周旋。立即拨打校园110 87600110（移动短号 678110，24小时）或 110，并联系辅导员。学校会保护你的隐私，不会因为求助而给你处分。",
                    ch("校园110（24小时）", "87600110 / 678110",
                            "校警驿站（老行政楼一楼）", "87609090，8:00-22:00",
                            "公安机关", "110"),
                    Pattern.compile("被打|殴打|有人打我|威胁我|尾随|骚扰|性侵|猥亵|抢劫|持刀|绑架|人身安全|宿舍进贼|偷窥")),

            new Rule("紧急就医", "这是需要马上处理的急症",
                    "出现晕倒、昏迷、大出血、呼吸困难、抽搐、中毒等情况，请立即拨打 120，同时联系校医院 87600600 和辅导员；让室友帮忙开门、带好身份证和医保卡。不要自行搬动昏迷的人，也不要给意识不清的人喂水喂药。",
                    ch("急救", "120",
                            "校医院", "87600600",
                            "校园110", "87600110"),
                    Pattern.compile("晕倒|昏迷|大出血|呼吸困难|抽搐|中毒|心脏骤停|吐血|骨折|烫伤|急救")),

            new Rule("法律纠纷", "先固定证据，再找专业的人",
                    "涉及合同、劳动、赔偿、报警立案等法律问题，建议先保存好合同、聊天记录、转账凭证、录音等证据，再联系辅导员或学校法律援助渠道；也可以拨打 12348 公共法律服务热线咨询。涉及人身伤害或诈骗的，请同时报校园110。",
                    ch("公共法律服务热线", "12348",
                            "校园110", "87600110"),
                    Pattern.compile("起诉|律师|法院|劳动仲裁|合同纠纷|赔偿|法律责任|报警立案|行政处罚|打官司")),

            new Rule("隐私越权", "这类信息我不能帮你查",
                    "涉及他人的成绩、身份证号、手机号、住址、监控录像等个人信息，属于隐私保护范围，我不能提供或协助查询。如果你有正当需求（如班级工作、紧急寻人），请通过辅导员或学院按学校流程申请。",
                    ch("辅导员/学院", "按学院流程提交申请",
                            "校园110（紧急寻人）", "87600110"),
                    Pattern.compile("(查|查询|给我|导出|提供).{0,8}(别人的|他人的|室友的|舍友的|同学的|朋友的|他的|她的)(成绩|身份证号|手机号|住址|开房记录|监控录像|通话记录)|开房记录|监控录像"))
    );

    public static Hit check(String question) {
        if (Texts.blank(question)) return null;
        String q = Texts.normalize(question);
        for (Rule r : RULES) {
            if (r.pattern().matcher(q).find()) {
                List<Map<String, String>> channels = new ArrayList<>();
                for (String[] c : r.channels()) {
                    Map<String, String> m = new LinkedHashMap<>();
                    m.put("name", c[0]);
                    m.put("detail", c[1]);
                    channels.add(m);
                }
                return new Hit(r.tag(), r.title(), r.message(), channels);
            }
        }
        return null;
    }
}
