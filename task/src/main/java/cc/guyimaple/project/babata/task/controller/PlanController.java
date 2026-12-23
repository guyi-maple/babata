package cc.guyimaple.project.babata.task.controller;

import cc.guyimaple.project.api.controller.ApiPage;
import cc.guyimaple.project.babata.task.service.PlanService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 以统一的版本契约管理工作流和团队，调用仅返回持久运行地址。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PlanController {
    private final PlanService plans;
    private final cc.guyimaple.project.babata.task.service.RenderService renders;

    /** 校验账户后流式下载创作主文件或对应的 QA 清单。 */
    @GetMapping("/creative/{step}/{part:asset|qa}")
    public ResponseEntity<org.springframework.core.io.Resource> download(@PathVariable("step") long step,
                                                                        @PathVariable("part") String part) {
        var path = renders.download(step,part.equals("qa"));
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename="+path.getFileName())
                .header("Cache-Control","private, no-store")
                .body(new org.springframework.core.io.FileSystemResource(path));
    }

    /** 保存首次编辑的定义，校验名称并绑定当前账户。 */
    @PostMapping("/{kind:workflows|teams}")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@PathVariable("kind") String kind, @RequestBody Map<String, Object> body) {
        if (!(body.remove("name") instanceof String name)) throw new IllegalArgumentException();
        return plans.create(kind, name, body);
    }

    /** 对当前草稿执行有版本约束的整体替换。 */
    @PutMapping("/{kind:workflows|teams}/{id}")
    public Map<String, Object> save(@PathVariable("kind") String kind, @PathVariable("id") long id,
            @RequestHeader("If-Match") String revision, @RequestBody Map<String, Object> body) {
        return plans.save(kind, id, revision(revision), body);
    }

    /** 校验草稿并追加不可变版本。 */
    @PostMapping("/{kind:workflows|teams}/{id}/publish")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> publish(@PathVariable("kind") String kind, @PathVariable("id") long id,
                                        @RequestHeader("If-Match") String revision) {
        return plans.publish(kind, id, revision(revision));
    }

    /** 查询指定版本或当前草稿。 */
    @GetMapping({"/{kind:workflows|teams}/{id}", "/{kind:workflows|teams}/{id}/versions/{revision}"})
    public Map<String, Object> get(@PathVariable("kind") String kind, @PathVariable("id") long id,
            @PathVariable(value = "revision", required = false) Integer revision) {
        return plans.get(kind, id, revision);
    }

    /** 稳定分页返回团队或工作流。 */
    @GetMapping("/{kind:workflows|teams}")
    public ResponseEntity<List<Map<String, Object>>> list(@PathVariable("kind") String kind,
                                                         @RequestParam Map<String, String> params) {
        return ApiPage.read(params, (limit, offset) -> plans.list(kind, limit, offset));
    }

    /** 提交输入并冻结当前工作流执行计划。 */
    @PostMapping("/workflows/{id}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> start(@PathVariable("id") long id, @RequestHeader("Idempotency-Key") String key,
                                     @RequestBody Map<String, Object> input) {
        return accepted(plans.invoke("workflows", id, key, input));
    }

    /** 经团队能力网关委派授权成员，不向客户端开放任意成员选择。 */
    @PostMapping("/capabilities/teams/{id}/invoke")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> invoke(@PathVariable("id") long id, @RequestHeader("Idempotency-Key") String key,
                                      @RequestBody Map<String, Object> input) {
        return accepted(plans.invoke("teams", id, key, input));
    }

    /** 返回脱敏节点与父节点标识。 */
    @GetMapping("/runs/{id}/tree")
    public List<Map<String, Object>> tree(@PathVariable("id") long run) {
        return plans.tree(run);
    }

    private long revision(String value) {
        if (!value.matches("\"[0-9]+\"|[0-9]+")) throw new IllegalArgumentException();
        return Long.parseLong(value.replace("\"", ""));
    }

    private Map<String, String> accepted(long run) {
        return Map.of("runId", Long.toString(run), "statusUrl", "/api/v1/runs/" + run);
    }
}
