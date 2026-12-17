package campusqa.platform;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 成功响应信封：{@code {"ok":true,"data":...}}，与 v2.1 的 HttpKit.Res.json 完全一致。
 */
public final class Resp {

    private Resp() {}

    public static Map<String, Object> ok(Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("data", data);
        return m;
    }
}