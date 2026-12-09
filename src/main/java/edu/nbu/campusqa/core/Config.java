package edu.nbu.campusqa.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 全局配置：端口、路径、检索阈值、会话时长。
 * 所有可调参数集中在这里，避免散落在业务代码中（对应 ADR-007）。
 */
public final class Config {

    private Config() {}

    /** 服务端口：默认 8088（8080 常被其他本机服务占用），可用环境变量 CQA_PORT 覆盖。 */
    public static final int PORT = Integer.parseInt(
            System.getProperty("cqa.port", System.getenv().getOrDefault("CQA_PORT", "8088")));

    /** 应用根目录：优先当前目录，其次兼容从仓库根目录启动。 */
    public static final Path HOME = resolveHome();

    public static final Path WEB = HOME.resolve("web");
    public static final Path DATA = HOME.resolve("data");
    /** 数据库文件：默认 data/campus_qa.db，可用 -Dcqa.db=... 指向测试库，避免污染演示数据。 */
    public static final Path DB_FILE = Path.of(
            System.getProperty("cqa.db", DATA.resolve("campus_qa.db").toString())).toAbsolutePath().normalize();

    /** 检索命中阈值：低于该值视为未命中，转人工（对应 Q-03，2026-11 校准为 0.45）。 */
    public static double matchThreshold = 0.45;

    /** 会话有效期（小时）。 */
    public static final int SESSION_HOURS = 8;

    /** 工单首次响应超时提示（小时），用于"等待偏久"徽章。 */
    public static final int TICKET_SLOW_HOURS = 48;

    /** 演示账号统一密码。 */
    public static final String DEMO_PASSWORD = "123456";

    public static final String APP_NAME = "宁事通 · 校园事务问答系统";
    public static final String APP_VERSION = "2.1.1 (Java)";

    public static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    public static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static Path resolveHome() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(cwd.resolve("web"))) return cwd;
        Path nested = cwd.resolve("java版");
        if (Files.isDirectory(nested.resolve("web"))) return nested;
        return cwd;
    }

    public static String now() {
        return LocalDateTime.now().format(DATETIME);
    }

    public static String today() {
        return LocalDateTime.now().format(DATE);
    }
}
