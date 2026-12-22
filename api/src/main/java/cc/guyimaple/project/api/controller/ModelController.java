package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.model.ModelProfile;
import cc.guyimaple.project.babata.model.ProfileInput;
import cc.guyimaple.project.babata.model.Provider;
import cc.guyimaple.project.babata.model.ProviderInput;
import cc.guyimaple.project.babata.model.service.ModelService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 接收模型提供方和模型配置的管理请求。 */
@RestController
@RequestMapping("/api/v1")
public class ModelController {
    private final ModelService models;

    private final ExecutionKeys keys;

    public ModelController(ModelService models, ExecutionKeys keys) {
        this.keys = keys;
        this.models = models;
    }

    /** 校验并保存提供方后返回公开信息。 */
    @PostMapping("/model-providers")
    @ResponseStatus(HttpStatus.CREATED)
    public Provider createProvider(@RequestBody ProviderInput input) {
        return models.create(input);
    }

    /** 解析分页参数并返回提供方列表。 */
    @GetMapping("/model-providers")
    public ResponseEntity<List<Provider>> providers(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, models::providers);
    }

    /** 将模型参数绑定到指定提供方。 */
    @PostMapping("/model-profiles")
    @ResponseStatus(HttpStatus.CREATED)
    public ModelProfile createProfile(@RequestBody ProfileInput input) {
        return models.create(input);
    }

    /** 按游标查询当前账户的模型配置。 */
    @GetMapping("/model-profiles")
    public ResponseEntity<List<ModelProfile>> profiles(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, models::profiles);
    }

    /** 按幂等键执行连通性测试并转换失败响应。 */
    @PostMapping("/model-profiles/{id}/test")
    public ResponseEntity<Map<String, Boolean>> test(@PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        boolean ok = keys.execute("model-test", id, key, null, Boolean.class, () -> models.test(id));
        if (!ok) throw new UpstreamFailure(null);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
