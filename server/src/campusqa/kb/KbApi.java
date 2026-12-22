package campusqa.kb;

import campusqa.platform.AuthController;
import campusqa.platform.Config;
import campusqa.platform.IdentityService;
import campusqa.platform.Req;
import campusqa.platform.Resp;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 知识库接口：分类、列表/详情（学生只见已发布）、创建/修改、提交→审核→归档→恢复、版本记录、收藏、CSV 导出。
 * 角色约束写在 {@link KbService} 内（requireEditor / expert 校验 / 交叉审核），与 v2.1 错误码一致。
 */
@RestController
@RequestMapping("/api")
public class KbApi {

    private final IdentityService identity;

    public KbApi(IdentityService identity) {
        this.identity = identity;
    }

    @GetMapping("/kb/categories")
    public Map<String, Object> categories() {
        identity.current();
        return Resp.ok(KbService.categories());
    }

    @GetMapping("/kb/items")
    public Map<String, Object> list(@RequestParam Map<String, String> query) {
        Req r = Req.of(null, query);
        return Resp.ok(KbService.list(identity.current(),
                r.q("status", "all"), r.qInt("category_id", 0), r.q("q", ""),
                r.qInt("page", 1), r.qInt("size", 20)));
    }

    @GetMapping("/kb/items/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        return Resp.ok(KbService.detail(identity.current(), id, true));
    }

    @PostMapping("/kb/items")
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        return Resp.ok(KbService.create(identity.current(), Req.of(body).bodyMap()));
    }

    @PutMapping("/kb/items/{id}")
    public Map<String, Object> update(@PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return Resp.ok(KbService.update(identity.current(), id, Req.of(body).bodyMap()));
    }

    @PostMapping("/kb/items/{id}/submit")
    public Map<String, Object> submit(@PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(KbService.submit(identity.current(), id, r.num("version", -1)));
    }

    @PostMapping("/kb/items/{id}/review")
    public Map<String, Object> review(@PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(KbService.review(identity.current(), id, r.num("version", -1), r.str("action"), r.str("note")));
    }

    @PostMapping("/kb/items/{id}/archive")
    public Map<String, Object> archive(@PathVariable long id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(KbService.archive(identity.current(), id, r.num("version", -1)));
    }

    @PostMapping("/kb/items/{id}/restore")
    public Map<String, Object> restore(@PathVariable long id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        Req r = Req.of(body);
        return Resp.ok(KbService.restore(identity.current(), id, r.num("version", -1)));
    }

    @GetMapping("/kb/items/{id}/revisions")
    public Map<String, Object> revisions(@PathVariable long id) {
        return Resp.ok(KbService.revisions(identity.current(), id));
    }

    @PostMapping("/kb/items/{id}/bookmark")
    public Map<String, Object> bookmark(@PathVariable long id) {
        return Resp.ok(KbService.toggleBookmark(identity.current(), id));
    }

    @GetMapping("/bookmarks")
    public Map<String, Object> bookmarks() {
        return Resp.ok(KbService.bookmarks(identity.current()));
    }

    @GetMapping("/kb/export.csv")
    public ResponseEntity<byte[]> exportCsv() {
        byte[] csv = KbService.csv(identity.current());
        return AuthController.download("text/csv; charset=utf-8",
                "知识库条目_" + Config.today() + ".csv", csv);
    }
}