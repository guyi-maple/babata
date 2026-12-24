package cc.guyimaple.project.babata.task.controller;

import cc.guyimaple.project.api.controller.ApiPage;
import cc.guyimaple.project.babata.task.service.ConfigurationService;
import cc.guyimaple.project.babata.tasksdk.ConfigurationCommand;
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
                                      @RequestBody ConfigurationCommand request) {
        return configurations.command(key,request);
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
