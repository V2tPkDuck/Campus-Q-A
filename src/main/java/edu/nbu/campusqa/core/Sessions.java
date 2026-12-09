package edu.nbu.campusqa.core;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话：进程内 Map<token, 用户/过期时间>。
 * 单机部署下的合理选择（ADR-005）；重启后需要重新登录，属于预期行为。
 */
public final class Sessions {

    private Sessions() {}

    private static final SecureRandom RNG = new SecureRandom();
    private static final Map<String, Entry> STORE = new ConcurrentHashMap<>();
    private static long lastSweep = 0;

    private record Entry(long userId, long expireAt) {}

    public static String issue(long userId) {
        sweepIfNeeded();
        byte[] buf = new byte[24];
        RNG.nextBytes(buf);
        String token = HexFormat.of().formatHex(buf);
        STORE.put(token, new Entry(userId, Instant.now().plusSeconds(Config.SESSION_HOURS * 3600L).toEpochMilli()));
        return token;
    }

    /** 每分钟最多清理一次过期会话，避免长期运行时 Map 只增不减。 */
    private static void sweepIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - lastSweep < 60_000) return;
        lastSweep = now;
        STORE.entrySet().removeIf(e -> e.getValue().expireAt() < now);
    }

    public static Long userId(String token) {
        if (token == null || token.isBlank()) return null;
        Entry e = STORE.get(token);
        if (e == null) return null;
        if (e.expireAt() < System.currentTimeMillis()) {
            STORE.remove(token);
            return null;
        }
        return e.userId();
    }

    public static void revoke(String token) {
        if (token != null) STORE.remove(token);
    }

    public static long activeCount() {
        long now = System.currentTimeMillis();
        return STORE.values().stream().filter(e -> e.expireAt() > now).count();
    }
}
