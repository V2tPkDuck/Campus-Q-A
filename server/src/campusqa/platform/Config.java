package campusqa.platform;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 全局配置：应用名称、版本、检索阈值、会话时长、工单超时口径与统一时钟。
 *
 * <p>v2.2 起端口、数据源、静态资源目录交给 Spring Boot 配置（application.yml），
 * 这里只保留与业务口径相关的常量（对应 ADR-007）。时间统一走 {@link #localNow()}，
 * 测试里可用 {@link #setClock(Clock)} 固定时钟，使快照测试的 id 与时间戳完全确定。
 */
public final class Config {

    private Config() {}

    /** 检索命中阈值：低于该值视为未命中，转人工（对应 Q-03，2026-11 校准为 0.45）。 */
    public static double matchThreshold = 0.45;

    /** 会话有效期（小时），Spring Security 会话空闲超时同步设为该值。 */
    public static final int SESSION_HOURS = 8;

    /** 工单首次响应超时提示（小时），用于"等待偏久"徽章。 */
    public static final int TICKET_SLOW_HOURS = 48;

    /** 演示账号统一密码（仅课程演示环境使用）。 */
    public static final String DEMO_PASSWORD = "123456";

    public static final String APP_NAME = "宁事通 · 校园事务问答系统";
    public static final String APP_VERSION = "2.2.0 (Spring Boot)";

    public static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    public static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static volatile Clock clock = Clock.systemDefaultZone();

    /** 仅测试使用：固定时钟；生产环境保持系统默认时钟。 */
    public static void setClock(Clock fixed) {
        clock = fixed == null ? Clock.systemDefaultZone() : fixed;
    }

    public static void resetClock() {
        clock = Clock.systemDefaultZone();
    }

    public static LocalDateTime localNow() {
        return LocalDateTime.now(clock);
    }

    public static LocalDate localDate() {
        return LocalDate.now(clock);
    }

    public static String now() {
        return localNow().format(DATETIME);
    }

    public static String today() {
        return localNow().format(DATE);
    }
}