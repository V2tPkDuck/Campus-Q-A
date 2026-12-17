package campusqa;

import campusqa.platform.Config;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 测试用 HTTP 客户端：每个实例持有独立 Cookie 会话，模拟真实浏览器。
 * 改状态的请求会自动先取 /api/auth/csrf，再带上 X-CSRF-TOKEN 请求头（Spring Security CSRF 约定）。
 */
final class TestHttp {

    static final ObjectMapper JSON = new ObjectMapper();

    record Resp(int status, String raw, Map<String, Object> body) {

        boolean ok() {
            return Boolean.TRUE.equals(body.get("ok"));
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> data() {
            Object d = body.get("data");
            return d instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        }

        Object rawData() {
            return body.get("data");
        }

        @SuppressWarnings("unchecked")
        List<Object> dataList() {
            Object d = body.get("data");
            return d instanceof List<?> l ? (List<Object>) l : List.of();
        }

        @SuppressWarnings("unchecked")
        String errCode() {
            Object e = body.get("error");
            return e instanceof Map<?, ?> m ? String.valueOf(m.get("code")) : "";
        }

        @SuppressWarnings("unchecked")
        String errMessage() {
            Object e = body.get("error");
            return e instanceof Map<?, ?> m ? String.valueOf(m.get("message")) : "";
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> details() {
            Object d = body.get("details");
            return d instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        }
    }

    private final String base;
    private final HttpClient client;
    private String csrfHeader;
    private String csrfToken;
    private HttpResponse<String> last;

    TestHttp(int port) {
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        this.client = HttpClient.newBuilder().cookieHandler(cookies).build();
        this.base = "http://127.0.0.1:" + port;
    }

    /** 新建独立会话并以演示口令登录。 */
    static TestHttp login(int port, String username) {
        TestHttp h = new TestHttp(port);
        Resp r = h.post("/api/login", "{\"username\":\"" + username + "\",\"password\":\"" + Config.DEMO_PASSWORD + "\"}");
        if (r.status() != 200) {
            throw new IllegalStateException("登录 " + username + " 失败：" + r.status() + " " + r.raw());
        }
        return h;
    }

    Resp get(String path) {
        return call("GET", path, null);
    }

    Resp post(String path, String json) {
        return call("POST", path, json);
    }

    Resp put(String path, String json) {
        return call("PUT", path, json);
    }

    /** 登出后服务端会话被销毁，本地缓存的 CSRF 令牌作废。 */
    Resp logout() {
        Resp r = call("POST", "/api/logout", null);
        csrfToken = null;
        csrfHeader = null;
        return r;
    }

    String lastHeader(String name) {
        return last == null ? "" : last.headers().firstValue(name).orElse("");
    }

    String lastRaw() {
        return last == null ? "" : last.body();
    }

    private Resp call(String method, String path, String json) {
        boolean stateChanging = !"GET".equalsIgnoreCase(method);
        if (stateChanging && csrfToken == null) fetchCsrf();
        return send(method, path, json, stateChanging ? csrfToken : null);
    }

    private void fetchCsrf() {
        Resp r = send("GET", "/api/auth/csrf", null, null);
        csrfHeader = String.valueOf(r.data().get("headerName"));
        csrfToken = String.valueOf(r.data().get("token"));
    }

    private Resp send(String method, String path, String json, String csrf) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "application/json");
            if (csrf != null) b.header(csrfHeader == null ? "X-CSRF-TOKEN" : csrfHeader, csrf);
            if (json == null) {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                b.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            }
            HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            this.last = resp;
            Map<String, Object> body;
            try {
                body = JSON.readValue(resp.body(), Map.class);
            } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
                body = Map.of();
            }
            return new Resp(resp.statusCode(), resp.body(), body);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("HTTP 调用失败：" + method + " " + path, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP 调用被中断：" + method + " " + path, e);
        }
    }
}