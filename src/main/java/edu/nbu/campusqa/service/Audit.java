package edu.nbu.campusqa.service;

import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.core.Row;

/**
 * 审计日志：谁在什么时候对什么做了什么。用于答辩演示与问题追溯，不记录密码等敏感内容。
 */
public final class Audit {

    private Audit() {}

    public static void log(Row actor, String action, String targetType, Long targetId, String detail) {
        try {
            Db.exec("INSERT INTO events(at,actor_id,actor_name,action,target_type,target_id,detail) VALUES(?,?,?,?,?,?,?)",
                    Config.now(),
                    actor == null ? null : actor.l("id"),
                    actor == null ? "匿名" : actor.s("name"),
                    action, targetType, targetId, detail == null ? "" : detail);
        } catch (RuntimeException ignore) {
            // 审计失败不能影响主流程
        }
    }
}
