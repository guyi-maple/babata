package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.delegation.web.request.ConfigurationRequest;
import cc.guyimaple.project.babata.task.service.ConfigurationService;
import cc.guyimaple.project.babata.api.web.ApiPage;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

/** 用户配置入口，执行许可与配置委托必须由已登录用户直接决定。 */
@RestController
@RequestMapping("/api/v1/configurations")
@RequiredArgsConstructor
public class ConfigurationController {
    private final ConfigurationService configurations;

    /** 根据幂等键创建或重放当前用户的配置操作。 */
    @PostMapping
    public Map<String,Object> command(@RequestHeader("Idempotency-Key") String key,
                                      @RequestBody ConfigurationRequest request) {
        return configurations.command(key, request.toCommand());
    }

    /** 查询本人配置目录，包含草稿、当前版本与已绑定的执行引用。 */
    @GetMapping
    public List<Map<String,Object>> list() {
        return configurations.list();
    }

    /** 按名称、类型和游标查询操作记录。 */
    @GetMapping("/{kind}/{name}/history")
    public ResponseEntity<List<Map<String,Object>>> history(@PathVariable("kind") String kind,
            @PathVariable("name") String name, @RequestParam Map<String,String> page) {
        return ApiPage.read(page,(limit,offset) -> configurations.history(kind,name,limit,offset));
    }
}
