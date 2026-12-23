package cc.guyimaple.project.babata.model.controller;

import cc.guyimaple.project.api.controller.ApiPage;
import cc.guyimaple.project.api.controller.UpstreamFailure;
import cc.guyimaple.project.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.model.ModelProfile;
import cc.guyimaple.project.babata.model.ProfileInput;
import cc.guyimaple.project.babata.model.Provider;
import cc.guyimaple.project.babata.model.ProviderInput;
import cc.guyimaple.project.babata.model.service.ModelService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 接收模型提供方和模型配置的管理请求。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ModelController {
    private final ModelService models;

    private final ExecutionKeys keys;

    /** 校验并保存提供方后返回公开信息。 */
    @PostMapping("/model-providers")
    @ResponseStatus(HttpStatus.CREATED)
    public Provider createProvider(@RequestBody ProviderInput input) {
        return models.create(input);
    }

    /** 按主键更新当前账户的提供方并返回公开信息。 */
    @PutMapping("/model-providers/{id}")
    public Provider updateProvider(@PathVariable("id") Long id, @RequestBody ProviderInput input) {
        return models.update(id, input);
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

    /** 按主键更新当前账户的模型配置并返回公开信息。 */
    @PutMapping("/model-profiles/{id}")
    public ModelProfile updateProfile(@PathVariable("id") Long id, @RequestBody ProfileInput input) {
        return models.update(id, input);
    }

    /** 按游标查询当前账户的模型配置。 */
    @GetMapping("/model-profiles")
    public ResponseEntity<List<ModelProfile>> profiles(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, models::profiles);
    }

    /** 按幂等键执行连通性测试并转换失败响应。 */
    @PostMapping("/model-profiles/{id}/test")
    public ResponseEntity<Map<String, Boolean>> test(@PathVariable("id") Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        boolean ok = keys.execute("model-test", id.toString(), key, null, Boolean.class, () -> models.test(id));
        if (!ok) throw new UpstreamFailure(null);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
