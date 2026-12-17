package campusqa.platform;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 当前登录身份与用户信息的公共出口。
 * 会话由 Spring Security 维护（HttpSession + SecurityContextRepository），
 * 这里只负责把 SecurityContext 里的用户名换成数据库里的用户行，并做角色判断。
 *
 * <p>角色只有三种：student / staff / expert（权限矩阵见需求文档 BR-03）。
 */
@Service
public class IdentityService {

    /** 当前登录用户；匿名访问返回 null。 */
    public Row optional() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) return null;
        return Db.one("SELECT * FROM users WHERE username = ?", auth.getName());
    }

    /** 必须是登录用户，否则 401。 */
    public Row current() {
        Row u = optional();
        if (u == null) throw BusinessException.unauthorized();
        return u;
    }

    /** 必须是给定角色之一，否则 403（未登录仍是 401）。 */
    public Row requireRole(String... roles) {
        Row u = current();
        String role = u.s("role");
        for (String r : roles) if (r.equals(role)) return u;
        throw BusinessException.forbidden("当前角色无权执行该操作");
    }

    /** 对外暴露的用户字段（不含口令散列）。 */
    public static Map<String, Object> publicUser(Row u) {
        if (u == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.l("id"));
        m.put("username", u.s("username"));
        m.put("name", u.s("name"));
        m.put("role", u.s("role"));
        m.put("dept", u.s("dept"));
        m.put("role_label", roleLabel(u.s("role")));
        m.put("initial", u.s("name").isEmpty() ? "?" : u.s("name").substring(0, 1));
        return m;
    }

    public static String roleLabel(String role) {
        return switch (role) {
            case "student" -> "学生";
            case "staff" -> "业务老师";
            case "expert" -> "审核专家";
            default -> "访客";
        };
    }

    /** 登录页"演示账号"卡片数据。 */
    public static Map<String, Object> demoAccounts() {
        return Json.obj(
                "password", Config.DEMO_PASSWORD,
                "accounts", Json.arr(
                        Json.obj("username", "20230001", "name", "张小满", "role", "学生"),
                        Json.obj("username", "20230002", "name", "林清和", "role", "学生"),
                        Json.obj("username", "jwc01", "name", "王老师", "role", "业务老师（教务处）"),
                        Json.obj("username", "xsc01", "name", "陈老师", "role", "业务老师（学生处）"),
                        Json.obj("username", "review01", "name", "李老师", "role", "审核专家")));
    }
}