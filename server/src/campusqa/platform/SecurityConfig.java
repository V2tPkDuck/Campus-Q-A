package campusqa.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * Spring Security 配置：会话认证 + CSRF + 接口访问边界 + 统一 401/403 JSON。
 *
 * <ul>
 *   <li>公开：登录页/首页/静态资源、{@code /api/health}、{@code /api/meta}、{@code /api/login}、{@code /api/auth/csrf}、{@code /api/me}；</li>
 *   <li>其余 {@code /api/**} 必须登录；角色级校验在业务服务里完成（staff/expert/交叉审核），
 *       以保持与 v2.1 一致的错误码（如 cross_review_required）；</li>
 *   <li>口令散列沿用 PBKDF2-HMAC-SHA256（{@link Passwords}），不改变既有库内散列格式；</li>
 *   <li>所有改状态的请求（POST/PUT/DELETE）必须携带 X-CSRF-TOKEN；未登录时统一回 401，登录后越权回 403。</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                return Passwords.hash(rawPassword == null ? "" : rawPassword.toString());
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                return Passwords.verify(rawPassword == null ? "" : rawPassword.toString(), encodedPassword);
            }
        };
    }

    @Bean
    UserDetailsService userDetailsService() {
        return username -> {
            Row u = Db.one("SELECT * FROM users WHERE username = ?", username);
            if (u == null) throw new UsernameNotFoundException("账号或密码不正确");
            return User.withUsername(u.s("username"))
                    .password(u.s("password_hash"))
                    .roles(u.s("role").toUpperCase(Locale.ROOT))
                    .build();
        };
    }

    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    @Bean
    HttpSessionSecurityContextRepository contextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, HttpSessionSecurityContextRepository repository,
                                            ObjectMapper json) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/login.html", "/assets/**", "/favicon.ico", "/error").permitAll()
                        .requestMatchers("/api/health", "/api/meta", "/api/login", "/api/auth/csrf", "/api/me").permitAll()
                        .anyRequest().authenticated())
                .securityContext(sc -> sc.securityContextRepository(repository))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(new HttpSessionCsrfTokenRepository())
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) ->
                                write(res, json, 401, "unauthorized", "登录状态已失效，请重新登录"))
                        .accessDeniedHandler((req, res, e) -> {
                            Authentication a = SecurityContextHolder.getContext().getAuthentication();
                            if (a == null || !a.isAuthenticated()
                                    || a instanceof org.springframework.security.authentication.AnonymousAuthenticationToken) {
                                write(res, json, 401, "unauthorized", "登录状态已失效，请重新登录");
                            } else {
                                write(res, json, 403, "forbidden", "当前角色无权执行该操作");
                            }
                        }))
                .build();
    }

    private static void write(HttpServletResponse res, ObjectMapper json, int status, String code, String message)
            throws IOException {
        res.setStatus(status);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write(json.writeValueAsString(
                ApiErrors.envelope(code, message, Map.of())));
    }
}