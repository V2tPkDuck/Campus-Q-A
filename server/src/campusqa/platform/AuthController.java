package campusqa.platform;

import campusqa.kb.KbService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 会话与元数据接口：健康检查、站点元数据、CSRF 令牌、登录/登出、当前用户、
 * 以及两个 CSV 下载头部工具（由各业务控制器调用 {@link #download}）。
 */
@RestController
@RequestMapping("/api")
public class AuthController {

    private final IdentityService identity;
    private final AuthenticationManager manager;
    private final HttpSessionSecurityContextRepository contexts;

    public AuthController(IdentityService identity, AuthenticationManager manager,
                          HttpSessionSecurityContextRepository contexts) {
        this.identity = identity;
        this.manager = manager;
        this.contexts = contexts;
    }

    /** 存活探针：启动脚本、联调脚本与快照测试都用它判断服务是否就绪。 */
    @GetMapping("/health")
    public Map<String, Object> health() {
        return Resp.ok(Json.obj(
                "status", "ok",
                "app", Config.APP_NAME,
                "version", Config.APP_VERSION,
                "time", Config.now(),
                "db", Db.count("SELECT COUNT(*) AS n FROM kb_items") + " items"));
    }

    /** 站点元数据：登录页与首页启动时读取（无需登录）。 */
    @GetMapping("/meta")
    public Map<String, Object> meta() {
        return Resp.ok(Json.obj(
                "app", Config.APP_NAME,
                "version", Config.APP_VERSION,
                "threshold", Config.matchThreshold,
                "categories", KbService.categories(),
                "demo", IdentityService.demoAccounts()));
    }

    /** 把 CSRF 令牌交给前端：改状态的请求必须把它放进 token.getHeaderName() 指定的请求头。 */
    @GetMapping("/auth/csrf")
    public Map<String, Object> csrf(CsrfToken token) {
        return Resp.ok(Json.obj("token", token.getToken(), "headerName", token.getHeaderName()));
    }

    /** 登录：校验口令 → 失败限流 → 轮换会话号 → 保存 SecurityContext → 返回当前用户。 */
    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody(required = false) Map<String, Object> body,
                                     HttpServletRequest request, HttpServletResponse response) {
        Req r = Req.of(body);
        String username = r.str("username");
        Object rawPassword = r.raw("password");
        String password = rawPassword == null ? null : String.valueOf(rawPassword);
        if (username == null || username.isEmpty() || password == null || password.isBlank()) {
            throw BusinessException.bad("请输入账号和密码");
        }
        String account = username.trim();
        String source = clientIp(request);
        String guardKey = account + "|" + source;
        LoginGuard.ensureAllowed(guardKey);

        Authentication auth;
        try {
            auth = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(account, password));
        } catch (AuthenticationException e) {
            LoginGuard.recordFailure(guardKey);
            Audit.log(null, "auth.login.failed", "user", null, "账号：" + account + "，来源：" + source);
            throw new BusinessException(401, "invalid_credentials", "账号或密码不正确");
        }
        LoginGuard.clear(guardKey);

        request.getSession(true);
        request.changeSessionId();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);

        Row u = Db.one("SELECT * FROM users WHERE username = ?", account);
        Audit.log(u, "auth.login", "user", u == null ? null : u.l("id"), "来源：" + source);
        return Resp.ok(Json.obj("user", IdentityService.publicUser(u)));
    }

    /** 当前登录状态与待办计数；未登录时 user/counts 为 null（不报 401，前端据此渲染登录入口）。 */
    @GetMapping("/me")
    public Map<String, Object> me() {
        Row u = identity.optional();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user", IdentityService.publicUser(u));
        m.put("counts", u == null ? null : Json.obj(
                "kb_pending", Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='pending_review'"),
                "tickets_open", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE status IN ('pending','accepted')"),
                "my_tickets", Db.count("SELECT COUNT(*) AS n FROM tickets WHERE user_id=? AND status IN ('pending','accepted','answered')", u.l("id"))));
        return Resp.ok(m);
    }

    /** 登出：记审计、销毁会话、清空 SecurityContext。 */
    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        Row u = identity.optional();
        if (u != null) Audit.log(u, "auth.logout", "user", u.l("id"), "");
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        return Resp.ok(Json.obj("bye", true));
    }

    /** 供其它控制器复用：来源 IP（限流键用）。 */
    public static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        return request.getRemoteAddr() == null ? "-" : request.getRemoteAddr();
    }

    /** CSV 下载：带 UTF-8 文件名、禁止缓存，与 v2.1 的 HttpKit.Res.download 语义一致。 */
    public static ResponseEntity<byte[]> download(String contentType, String filename, byte[] body) {
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.status(HttpStatus.OK)
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body);
    }
}