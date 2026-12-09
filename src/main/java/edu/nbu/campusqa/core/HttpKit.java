package edu.nbu.campusqa.core;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 极简 HTTP 工具：路由、请求包装、统一响应、静态资源、Cookie、错误模型。
 */
public final class HttpKit {

    private HttpKit() {}

    public static final String JSON_TYPE = "application/json; charset=utf-8";

    // ---------- 错误模型 ----------

    public static final class ApiError extends RuntimeException {
        public final int status;
        public final String code;
        public final Object details;

        public ApiError(int status, String code, String message) {
            this(status, code, message, null);
        }

        public ApiError(int status, String code, String message, Object details) {
            super(message);
            this.status = status;
            this.code = code;
            this.details = details;
        }
    }

    public static ApiError bad(String message) {
        return new ApiError(400, "validation", message);
    }

    public static ApiError unauthorized() {
        return new ApiError(401, "unauthorized", "登录状态已失效，请重新登录");
    }

    public static ApiError forbidden(String message) {
        return new ApiError(403, "forbidden", message);
    }

    public static ApiError crossReview() {
        return new ApiError(403, "cross_review_required", "不能审核自己提交的条目，请由其他审核员处理");
    }

    public static ApiError notFound(String message) {
        return new ApiError(404, "not_found", message);
    }

    public static ApiError conflict(String message, String currentStatus) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (currentStatus != null) d.put("current_status", currentStatus);
        return new ApiError(409, "conflict", message, d);
    }

    public static ApiError duplicate(String message) {
        return new ApiError(409, "duplicate", message);
    }

    // ---------- 响应 ----------

    public record Res(int status, String contentType, byte[] body, Map<String, String> headers) {

        public static Res json(Object data) {
            return json(200, data);
        }

        public static Res json(int status, Object data) {
            Map<String, Object> envelope = Json.obj("ok", status < 400, "data", data);
            return new Res(status, JSON_TYPE, Json.write(envelope).getBytes(StandardCharsets.UTF_8),
                    Map.of("Cache-Control", "no-store"));
        }

        public static Res text(String text) {
            return new Res(200, "text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8), Map.of());
        }

        public static Res download(String contentType, String filename, byte[] body) {
            String encoded = java.net.URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
            h.put("Cache-Control", "no-store");
            return new Res(200, contentType, body, h);
        }
    }

    public static void send(HttpExchange ex, Res res, List<String> cookies) throws IOException {
        // 响应可能已经被写出（例如下载过程中断），此时再 sendResponseHeaders 会抛
        // "headers already sent"。统一在这里兜底，避免把二次发送的异常打到控制台。
        if (ex.getResponseCode() != -1) {
            ex.close();
            return;
        }
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", res.contentType());
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Referrer-Policy", "same-origin");
        h.set("Cross-Origin-Resource-Policy", "same-origin");
        h.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        res.headers().forEach(h::set);
        for (String c : cookies) h.add("Set-Cookie", c);
        byte[] body = res.body();
        try {
            if (body.length == 0) {
                ex.sendResponseHeaders(res.status(), -1);
                return;
            }
            ex.sendResponseHeaders(res.status(), body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        } catch (IOException e) {
            // 客户端提前断开（刷新、关页面）不应被当成服务器错误
            System.err.println("[http] " + ex.getRequestMethod() + " " + ex.getRequestURI().getPath()
                    + " 写响应失败：" + e.getMessage());
        } finally {
            ex.close();
        }
    }

    // ---------- 请求 ----------

    public static final class Req {
        public final HttpExchange ex;
        public final String method;
        public final String path;
        public final Map<String, String> query = new LinkedHashMap<>();
        public final Map<String, String> pathParams = new LinkedHashMap<>();
        public Row user;
        public String token;
        public final List<String> responseCookies = new ArrayList<>();
        private Map<String, Object> body;

        public Req(HttpExchange ex) {
            this.ex = ex;
            this.method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
            this.path = ex.getRequestURI().getPath();
            parseQuery(ex.getRequestURI().getRawQuery());
            for (String part : cookieHeader().split(";")) {
                String p = part.trim();
                if (p.startsWith("CQA_SID=")) {
                    String v = p.substring("CQA_SID=".length()).trim();
                    // 某些客户端（Java CookieManager 等）会给值加引号，这里统一去掉
                    if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
                        v = v.substring(1, v.length() - 1);
                    }
                    this.token = v;
                }
            }
            // 兼容脚本/调试：Authorization: Bearer <token>
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (this.token == null && auth != null && auth.startsWith("Bearer ")) {
                this.token = auth.substring(7).trim();
            }
        }

        private void parseQuery(String raw) {
            if (raw == null || raw.isEmpty()) return;
            for (String pair : raw.split("&")) {
                if (pair.isEmpty()) continue;
                int i = pair.indexOf('=');
                String k = i < 0 ? pair : pair.substring(0, i);
                String v = i < 0 ? "" : pair.substring(i + 1);
                query.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
            }
        }

        private String cookieHeader() {
            String v = ex.getRequestHeaders().getFirst("Cookie");
            return v == null ? "" : v;
        }

        public Map<String, Object> body() {
            if (body != null) return body;
            try {
                String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (raw.isBlank()) {
                    body = new LinkedHashMap<>();
                } else {
                    String ct = ex.getRequestHeaders().getFirst("Content-Type");
                    if (ct != null && ct.contains("application/x-www-form-urlencoded")) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        for (String pair : raw.split("&")) {
                            int i = pair.indexOf('=');
                            if (i < 0) continue;
                            m.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
                                    URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
                        }
                        body = m;
                    } else {
                        body = Json.parseObject(raw);
                    }
                }
            } catch (IOException e) {
                throw bad("读取请求体失败");
            }
            return body;
        }

        public Object raw(String key) {
            return body().get(key);
        }

        public String str(String key) {
            Object v = body().get(key);
            return v == null ? null : String.valueOf(v).trim();
        }

        public String str(String key, String def) {
            String v = str(key);
            return v == null || v.isEmpty() ? def : v;
        }

        public String text(String key, String label, int min, int max) {
            String v = str(key);
            if (v == null || v.isEmpty()) throw bad(label + "不能为空");
            if (v.length() < min) throw bad(label + "至少 " + min + " 个字");
            if (v.length() > max) throw bad(label + "不能超过 " + max + " 个字");
            return v;
        }

        public long num(String key, long def) {
            Object v = body().get(key);
            if (v instanceof Number n) return n.longValue();
            if (v == null) return def;
            try {
                return Long.parseLong(String.valueOf(v).trim());
            } catch (NumberFormatException e) {
                return def;
            }
        }

        public boolean bool(String key) {
            Object v = body().get(key);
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

        public long paramLong(String key) {
            String v = pathParams.get(key);
            try {
                return Long.parseLong(v);
            } catch (Exception e) {
                throw notFound("资源不存在");
            }
        }

        public Row requireUser() {
            if (user == null) throw unauthorized();
            return user;
        }

        public Row requireRole(String... roles) {
            Row u = requireUser();
            String role = u.s("role");
            for (String r : roles) if (r.equals(role)) return u;
            throw forbidden("当前角色无权执行该操作");
        }

        public boolean isStaff() {
            return user != null && ("staff".equals(user.s("role")) || "expert".equals(user.s("role")));
        }
    }

    // ---------- 路由 ----------

    public interface Handler {
        Object handle(Req req) throws Exception;
    }

    private record Route(String method, String[] segments, Handler handler) {}

    public static final class Match {
        public final Handler handler;
        public final Map<String, String> params;

        Match(Handler handler, Map<String, String> params) {
            this.handler = handler;
            this.params = params;
        }
    }

    public static final class Router {
        private final List<Route> routes = new ArrayList<>();

        public Router get(String pattern, Handler h) {
            return add("GET", pattern, h);
        }

        public Router post(String pattern, Handler h) {
            return add("POST", pattern, h);
        }

        public Router put(String pattern, Handler h) {
            return add("PUT", pattern, h);
        }

        public Router delete(String pattern, Handler h) {
            return add("DELETE", pattern, h);
        }

        private Router add(String method, String pattern, Handler h) {
            routes.add(new Route(method, split(pattern), h));
            return this;
        }

        public Match find(String method, String path) {
            String[] segs = split(path);
            outer:
            for (Route r : routes) {
                if (!r.method.equals(method) || r.segments.length != segs.length) continue;
                Map<String, String> params = new LinkedHashMap<>();
                for (int i = 0; i < segs.length; i++) {
                    String p = r.segments[i];
                    if (p.startsWith("{") && p.endsWith("}")) {
                        params.put(p.substring(1, p.length() - 1), URLDecoder.decode(segs[i], StandardCharsets.UTF_8));
                    } else if (!p.equals(segs[i])) {
                        continue outer;
                    }
                }
                return new Match(r.handler, params);
            }
            return null;
        }

        public boolean hasPath(String path) {
            String[] segs = split(path);
            for (Route r : routes) if (r.segments.length == segs.length) return true;
            return false;
        }
    }

    public static String[] split(String path) {
        String p = path == null ? "/" : path;
        String[] raw = p.split("/");
        List<String> parts = new ArrayList<>();
        for (String s : raw) if (!s.isEmpty()) parts.add(s);
        return parts.toArray(new String[0]);
    }

    // ---------- 静态资源 ----------

    public static Res serveStatic(String path) throws IOException {
        String rel = switch (path) {
            case "/", "" -> "/index.html";
            case "/login" -> "/login.html";
            case "/help" -> "/index.html";
            default -> path;
        };
        Path file = Config.WEB.resolve(rel.substring(1)).normalize();
        if (!file.startsWith(Config.WEB) || !Files.isRegularFile(file)) return null;
        byte[] bytes = Files.readAllBytes(file);
        String ct = contentType(rel);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Cache-Control", rel.startsWith("/assets/") ? "no-cache" : "no-store");
        return new Res(200, ct, bytes, headers);
    }

    public static String contentType(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".html")) return "text/html; charset=utf-8";
        if (p.endsWith(".css")) return "text/css; charset=utf-8";
        if (p.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (p.endsWith(".json")) return "application/json; charset=utf-8";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".ico")) return "image/x-icon";
        if (p.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }

    public static String cookie(String token, int maxAgeSeconds) {
        return "CQA_SID=" + token + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" + maxAgeSeconds;
    }

    public static String clearCookie() {
        return "CQA_SID=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0";
    }
}
