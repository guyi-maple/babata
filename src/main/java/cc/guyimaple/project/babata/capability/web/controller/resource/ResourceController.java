package cc.guyimaple.project.babata.capability.web.controller.resource;

import cc.guyimaple.project.babata.capability.service.resource.ResourceService;
import cc.guyimaple.project.babata.api.web.ApiPage;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** 将资源管理请求转交给当前账户的配置服务。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ResourceController {
    private final ResourceService resources;
    private final cc.guyimaple.project.babata.capability.service.resource.ResourceExecution execution;

    /** 在服务端进行只读探测，忽略客户端提供的目标信息。 */
    @PostMapping("/resources/{id}/probe")
    public Map<String, Object> probe(@PathVariable("id") long id) {
        return execution.probe(id);
    }

    /** 校验并发布不可变的资源类型版本。 */
    @PostMapping("/resource-definitions")
    public Map<String, Object> defineType(@RequestBody JsonNode body) {
        return resources.defineType(body);
    }

    /** 按类型键和版本分页读取资源定义。 */
    @GetMapping("/resource-definitions")
    public ResponseEntity<List<Map<String, Object>>> types(@RequestParam Map<String, String> params) {
        return ApiPage.read(params, (limit, offset) -> resources.types(params, limit, offset));
    }

    /** 校验输入输出契约并发布能力版本。 */
    @PostMapping("/capability-definitions")
    public Map<String, Object> defineCapability(@RequestBody JsonNode body) {
        return resources.defineCapability(body);
    }

    /** 按能力键和版本分页读取能力定义。 */
    @GetMapping("/capability-definitions")
    public ResponseEntity<List<Map<String, Object>>> capabilities(@RequestParam Map<String, String> params) {
        return ApiPage.read(params, (limit, offset) -> resources.capabilities(params, limit, offset));
    }

    /** 绑定指定定义并创建资源草稿。 */
    @PostMapping("/resources")
    public Map<String, Object> create(@RequestBody JsonNode body) {
        return resources.create(body);
    }

    /** 按类型、状态、标签和能力筛选账户资源。 */
    @GetMapping("/resources")
    public ResponseEntity<List<Map<String, Object>>> list(@RequestParam Map<String, String> params) {
        return ApiPage.read(params, (limit, offset) -> resources.list(params, limit, offset));
    }

    /** 读取资源详情和配置的绑定。 */
    @GetMapping("/resources/{id}")
    public Map<String, Object> detail(@PathVariable("id") long id) {
        return resources.detail(id);
    }

    /** 核对修订并更新配置或生命周期。 */
    @PatchMapping("/resources/{id}")
    public Map<String, Object> update(@PathVariable("id") long id,
            @RequestHeader("If-Match") String expected,
            @RequestBody JsonNode body) {
        return resources.update(id, expected, body);
    }

    /** 按预期修订归档并保留原始绑定。 */
    @DeleteMapping("/resources/{id}")
    public Map<String, Object> archive(@PathVariable("id") long id,
            @RequestHeader("If-Match") String expected) {
        return resources.archive(id, expected);
    }

    /** 核对资源修订后替换访问入口。 */
    @PutMapping("/resources/{id}/access-binding")
    public Map<String, Object> access(@PathVariable("id") long id,
            @RequestHeader("If-Match") String expected,
            @RequestBody JsonNode body) {
        return resources.access(id, expected, body);
    }

    /** 为资源新增或更新指定版本的操作绑定。 */
    @PutMapping("/resources/{id}/capabilities/{capabilityId}")
    public Map<String, Object> bind(@PathVariable("id") long id,
            @PathVariable("capabilityId") long capabilityId,
            @RequestHeader("If-Match") String expected,
            @RequestBody JsonNode body) {
        return resources.bind(id, capabilityId, expected, body);
    }

    /** 按预期修订移除操作并复核启用条件。 */
    @DeleteMapping("/resources/{id}/capabilities/{capabilityId}")
    public Map<String, Object> unbind(@PathVariable("id") long id,
            @PathVariable("capabilityId") long capabilityId,
            @RequestHeader("If-Match") String expected) {
        return resources.unbind(id, capabilityId, expected);
    }
}
