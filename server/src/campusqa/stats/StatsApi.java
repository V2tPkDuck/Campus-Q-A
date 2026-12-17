package campusqa.stats;

import campusqa.kb.KbService;
import campusqa.platform.AuthController;
import campusqa.platform.Config;
import campusqa.platform.IdentityService;
import campusqa.platform.Json;
import campusqa.platform.Resp;
import campusqa.ticket.TicketService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 运行数据接口：指标总览与未命中清单导出（仅 staff/expert），以及首页仪表盘计数（任意登录用户）。
 */
@RestController
@RequestMapping("/api")
public class StatsApi {

    private final IdentityService identity;

    public StatsApi(IdentityService identity) {
        this.identity = identity;
    }

    @GetMapping("/stats/overview")
    public Map<String, Object> overview() {
        identity.requireRole("staff", "expert");
        return Resp.ok(StatsService.overview());
    }

    @GetMapping("/stats/missed.csv")
    public ResponseEntity<byte[]> missedCsv() {
        identity.requireRole("staff", "expert");
        return AuthController.download("text/csv; charset=utf-8",
                "未命中清单_" + Config.today() + ".csv", StatsService.missedCsv());
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        identity.current();
        return Resp.ok(Json.obj(
                "kb", KbService.counts(),
                "tickets", TicketService.counts()));
    }
}