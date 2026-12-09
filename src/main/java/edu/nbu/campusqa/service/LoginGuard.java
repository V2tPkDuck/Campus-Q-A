package edu.nbu.campusqa.service;

import edu.nbu.campusqa.core.HttpKit;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录失败限流：同一账号 + 来源 IP 在 10 分钟内失败 5 次后暂时拒绝。
 * 进程内实现，够课程演示用；多实例部署时应换成 Redis 计数。
 */
public final class LoginGuard {

    private LoginGuard() {}

    private static final int MAX_FAILURES = 5;
    private static final long WINDOW_MS = 10 * 60 * 1000L;
    private static final Map<String, Attempt> FAILURES = new ConcurrentHashMap<>();

    private record Attempt(int count, long resetAt) {}

    public static void ensureAllowed(String key) {
        Attempt a = FAILURES.get(key);
        if (a == null) return;
        if (System.currentTimeMillis() > a.resetAt()) {
            FAILURES.remove(key);
            return;
        }
        if (a.count() >= MAX_FAILURES) {
            throw new HttpKit.ApiError(429, "too_many_requests", "登录失败次数过多，请 10 分钟后再试");
        }
    }

    public static void recordFailure(String key) {
        long now = System.currentTimeMillis();
        FAILURES.compute(key, (k, old) -> old == null || now > old.resetAt()
                ? new Attempt(1, now + WINDOW_MS)
                : new Attempt(old.count() + 1, old.resetAt()));
    }

    public static void clear(String key) {
        FAILURES.remove(key);
    }

    /** 供测试使用，避免不同用例之间互相影响。 */
    public static void resetAll() {
        FAILURES.clear();
    }
}
