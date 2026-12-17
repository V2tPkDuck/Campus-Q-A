package campusqa.qa;

import campusqa.platform.IdentityService;
import campusqa.platform.Req;
import campusqa.platform.Resp;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 问答接口：提问、命中反馈、我的提问记录、我的汇总、热门问题。
 * 对应 docs/03-接口与关键设计说明书.md「问答」一节，响应信封与 v2.1 保持一致。
 */
@RestController
@RequestMapping("/api")
public class QaApi {

    private final IdentityService identity;

    public QaApi(IdentityService identity) {
        this.identity = identity;
    }

    @PostMapping("/ask")
    public Map<String, Object> ask(@RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(QaService.ask(identity.current(), r.str("question"), r.str("channel", "qa")));
    }

    @PostMapping("/ask/feedback")
    public Map<String, Object> feedback(@RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(QaService.feedback(identity.current(), r.num("ask_id", 0), r.bool("useful")));
    }

    @GetMapping("/ask/logs")
    public Map<String, Object> logs(@RequestParam Map<String, String> query) {
        Req r = Req.of(null, query);
        return Resp.ok(QaService.myLogs(identity.current(), r.qInt("limit", 50)));
    }

    @GetMapping("/ask/summary")
    public Map<String, Object> summary() {
        return Resp.ok(QaService.mySummary(identity.current()));
    }

    @GetMapping("/faq/hot")
    public Map<String, Object> hot(@RequestParam Map<String, String> query) {
        Req r = Req.of(null, query);
        return Resp.ok(QaService.hotQuestions(r.qInt("limit", 6)));
    }
}