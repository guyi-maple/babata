package cc.guyimaple.project.babata.model.web.controller;

import cc.guyimaple.project.babata.model.web.request.ModelConnectorInput;
import cc.guyimaple.project.babata.model.web.response.ModelConnectorView;
import cc.guyimaple.project.babata.api.exception.UpstreamFailure;
import cc.guyimaple.project.babata.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.api.web.ApiPage;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 接收模型连接器实例的管理请求。 */
@RestController
@RequestMapping("/api/v1/connectors/models")
@RequiredArgsConstructor
public class ModelController {
    private final ModelConnectorService models;

    private final ExecutionKeys keys;

    /** 一次创建模型连接器及其初始配置。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ModelConnectorView create(@RequestBody ModelConnectorInput input) {
        return models.create(input);
    }

    /** 按主键更新当前账户的模型配置并返回公开信息。 */
    @PutMapping("/{id}")
    public ModelConnectorView update(@PathVariable("id") Long id, @RequestBody ModelConnectorInput input) {
        return models.update(id, input);
    }

    /** 按游标查询当前账户的模型配置。 */
    @GetMapping
    public ResponseEntity<List<ModelConnectorView>> list(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, models::list);
    }

    /** 按幂等键执行连通性测试并转换失败响应。 */
    @PostMapping("/{id}/test")
    public ResponseEntity<Map<String, Boolean>> test(@PathVariable("id") Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        boolean ok = keys.execute("model-test", id.toString(), key, null, Boolean.class, () -> models.test(id));
        if (!ok) throw new UpstreamFailure(null);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
