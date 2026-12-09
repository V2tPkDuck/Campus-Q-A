package edu.nbu.campusqa.service;

import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.core.HttpKit;
import edu.nbu.campusqa.core.Json;
import edu.nbu.campusqa.core.Passwords;
import edu.nbu.campusqa.core.Row;
import edu.nbu.campusqa.core.Sessions;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 认证与审计。角色只有三种：student / staff / expert（权限矩阵见需求文档）。
 */
public final class AuthService {

    private AuthService() {}

    public static Map<String, Object> login(String username, String password, String source) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw HttpKit.bad("请输入账号和密码");
        }
        String account = username.trim();
        String guardKey = account + "|" + source;
        LoginGuard.ensureAllowed(guardKey);
        Row u = Db.one("SELECT * FROM users WHERE username = ?", account);
        if (u == null || !Passwords.verify(password, u.s("password_hash"))) {
            LoginGuard.recordFailure(guardKey);
            Audit.log(null, "auth.login.failed", "user", null, "账号：" + account + "，来源：" + source);
            throw new HttpKit.ApiError(401, "invalid_credentials", "账号或密码不正确");
        }
        LoginGuard.clear(guardKey);
        String token = Sessions.issue(u.l("id"));
        Audit.log(u, "auth.login", "user", u.l("id"), "来源：" + source);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", token);
        data.put("user", publicUser(u));
        return data;
    }

    public static void logout(Row user) {
        if (user != null) Audit.log(user, "auth.logout", "user", user.l("id"), "");
    }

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
