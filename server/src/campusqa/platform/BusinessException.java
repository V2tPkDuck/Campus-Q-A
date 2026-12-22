package campusqa.platform;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 业务异常：统一携带 HTTP 状态码、错误码、提示语与可选细节。
 * 由 {@link ApiErrors} 映射为 {@code {"ok":false,"error":{"code","message"},"details":{...}}}。
 *
 * <p>静态工厂的语义与 v2.1 的 HttpKit 错误工厂一一对应（见 docs/03 接口说明书错误码表）。
 */
public class BusinessException extends RuntimeException {

    public final int status;
    public final String code;
    public final Object details;

    public BusinessException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public BusinessException(int status, String code, String message, Object details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public static BusinessException bad(String message) {
        return new BusinessException(400, "validation", message);
    }

    public static BusinessException unauthorized() {
        return new BusinessException(401, "unauthorized", "登录状态已失效，请重新登录");
    }

    public static BusinessException forbidden(String message) {
        return new BusinessException(403, "forbidden", message);
    }

    public static BusinessException crossReview() {
        return new BusinessException(403, "cross_review_required", "不能审核自己提交的条目，请由其他审核员处理");
    }

    public static BusinessException notFound(String message) {
        return new BusinessException(404, "not_found", message);
    }

    public static BusinessException conflict(String message, String currentStatus) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (currentStatus != null) d.put("current_status", currentStatus);
        return new BusinessException(409, "conflict", message, d);
    }

    public static BusinessException duplicate(String message) {
        return new BusinessException(409, "duplicate", message);
    }
}