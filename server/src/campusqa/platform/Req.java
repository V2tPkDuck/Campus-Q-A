package campusqa.platform;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 请求参数读取器：把 JSON 请求体（Map）与查询串（Map&lt;String,String&gt;）包成与 v2.1 HttpKit.Req 相同的读取方法，
 * 让从旧路由层搬过来的控制器代码保持"校验语义"一致（空串、默认值、数字容错规则不变）。
 */
public final class Req {

    private final Map<String, Object> body;
    private final Map<String, String> query;

    private Req(Map<String, Object> body, Map<String, String> query) {
        this.body = body == null ? new LinkedHashMap<>() : body;
        this.query = query == null ? new LinkedHashMap<>() : query;
    }

    public static Req of(Map<String, Object> body) {
        return new Req(body, null);
    }

    public static Req of(Map<String, Object> body, Map<String, String> query) {
        return new Req(body, query);
    }

    /** 原始请求体 Map（永不为 null，空请求体返回空 Map）。 */
    public Map<String, Object> bodyMap() {
        return body;
    }

    public Object raw(String key) {
        return body.get(key);
    }

    public String str(String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v).trim();
    }

    public String str(String key, String def) {
        String v = str(key);
        return v == null || v.isEmpty() ? def : v;
    }

    public String text(String key, String label, int min, int max) {
        String v = str(key);
        if (v == null || v.isEmpty()) throw BusinessException.bad(label + "不能为空");
        if (v.length() < min) throw BusinessException.bad(label + "至少 " + min + " 个字");
        if (v.length() > max) throw BusinessException.bad(label + "不能超过 " + max + " 个字");
        return v;
    }

    public long num(String key, long def) {
        Object v = body.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v == null) return def;
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public boolean bool(String key) {
        Object v = body.get(key);
        if (v instanceof Boolean b) return b;
        return v != null && ("true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v)));
    }

    public String q(String key, String def) {
        String v = query.get(key);
        return v == null || v.isEmpty() ? def : v;
    }

    public int qInt(String key, int def) {
        String v = query.get(key);
        if (v == null || v.isEmpty()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}