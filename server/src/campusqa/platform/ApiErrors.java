package campusqa.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一异常处理：任何未捕获异常都转成与 v2.1 一致的错误信封。
 *
 * <pre>
 * {"ok":false,"error":{"code":"conflict","message":"..."},"details":{"current_status":"draft"}}
 * </pre>
 */
@RestControllerAdvice
public class ApiErrors {

    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> business(BusinessException e) {
        return ResponseEntity.status(e.status).body(envelope(e.code, e.getMessage(), e.details));
    }

    /** 路径变量不是数字（例如 /api/kb/items/abc）→ 与旧版 paramLong 一致按"资源不存在"处理。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> badPath(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.status(404).body(envelope("not_found", "资源不存在", null));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> badBody(HttpMessageNotReadableException e) {
        return ResponseEntity.status(400).body(envelope("validation", "请求内容格式不正确", null));
    }

    @ExceptionHandler({NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<Map<String, Object>> noRoute(Exception e) {
        return ResponseEntity.status(404).body(envelope("not_found", "接口不存在", null));
    }

    @ExceptionHandler(Db.DbException.class)
    public ResponseEntity<Map<String, Object>> db(Db.DbException e) {
        log.error("数据库访问异常", e);
        return ResponseEntity.status(500).body(envelope("db_error", "数据库繁忙，请稍后重试", null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> internal(Exception e) {
        log.error("未处理的系统异常", e);
        return ResponseEntity.status(500).body(envelope("internal", "系统开小差了，请稍后再试", null));
    }

    public static Map<String, Object> envelope(String code, String message, Object details) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message == null ? "" : message);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", error);
        body.put("details", details == null ? new LinkedHashMap<>() : details);
        return body;
    }
}