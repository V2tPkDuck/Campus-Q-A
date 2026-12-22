package campusqa.ticket;

import campusqa.platform.IdentityService;
import campusqa.platform.Req;
import campusqa.platform.Resp;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 工单接口：五态流转 pending → accepted → answered → closed（另有 cancelled 分支），
 * 学生只能看/取消/评价自己的工单；staff/expert 可受理、答复、关闭、沉淀为知识。
 */
@RestController
@RequestMapping("/api")
public class TicketApi {

    private final IdentityService identity;

    public TicketApi(IdentityService identity) {
        this.identity = identity;
    }

    @GetMapping("/tickets")
    public Map<String, Object> list(@RequestParam Map<String, String> query) {
        Req r = Req.of(null, query);
        return Resp.ok(TicketService.list(identity.current(),
                r.q("status", "all"), r.q("q", ""), "1".equals(r.q("mine", "0"))));
    }

    @PostMapping("/tickets")
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        return Resp.ok(TicketService.create(identity.current(), Req.of(body).bodyMap()));
    }

    @GetMapping("/tickets/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        return Resp.ok(TicketService.detail(identity.current(), id));
    }

    @PostMapping("/tickets/{id}/accept")
    public Map<String, Object> accept(@PathVariable long id) {
        return Resp.ok(TicketService.accept(identity.current(), id));
    }

    @PostMapping("/tickets/{id}/answer")
    public Map<String, Object> answer(@PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(TicketService.answer(identity.current(), id, r.str("answer")));
    }

    @PostMapping("/tickets/{id}/rate")
    public Map<String, Object> rate(@PathVariable long id,
                                    @RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(TicketService.rate(identity.current(), id, (int) r.num("rating", 0), r.str("comment", "")));
    }

    @PostMapping("/tickets/{id}/close")
    public Map<String, Object> close(@PathVariable long id) {
        return Resp.ok(TicketService.close(identity.current(), id));
    }

    @PostMapping("/tickets/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable long id) {
        return Resp.ok(TicketService.cancel(identity.current(), id));
    }

    @PostMapping("/tickets/{id}/to-kb")
    public Map<String, Object> toKnowledge(@PathVariable long id) {
        return Resp.ok(TicketService.toKnowledge(identity.current(), id));
    }
}