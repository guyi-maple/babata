package cc.guyimaple.project.agent.controller;

import cc.guyimaple.project.agent.registry.service.AgentConnectorService;
import cc.guyimaple.project.agent.registry.service.AgentConnectorView;
import cc.guyimaple.project.api.controller.ApiPage;
import cc.guyimaple.project.agent.registry.service.AgentConnectorInput;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 管理 Agent 执行实例，工具清单只来自当前账户在线设备。 */
@RestController
@RequestMapping("/api/v1/connectors")
@RequiredArgsConstructor
public class AgentConnectorController {
    private final AgentConnectorService service;

    /** 分页列出固定执行目标及可用状态。 */
    @GetMapping("/agents")
    public ResponseEntity<List<AgentConnectorView>> list(@RequestParam Map<String,String> params) {
        return ApiPage.read(params, service::list);
    }

    /** 按实现类型校验并创建实例。 */
    @PostMapping("/agents")
    @ResponseStatus(HttpStatus.CREATED)
    public AgentConnectorView create(@RequestBody AgentConnectorInput input) {
        return service.create(input);
    }

    /** 变更可用状态，禁止覆盖目标字段。 */
    @PutMapping("/agents/{id}")
    public AgentConnectorView enable(@PathVariable("id") Long id, @RequestBody Map<String,Object> input) {
        if (input.size() != 1 || !(input.get("enabled") instanceof Boolean enabled)) throw new IllegalArgumentException();
        return service.enable(id, enabled);
    }

    /** 列出当前账户提供本地工具的在线设备。 */
    @GetMapping("/devices")
    public List<Map<String,String>> devices() {
        return service.tools().stream().map(t -> Map.of("id", Long.toString(t.deviceId()), "name", t.deviceName()))
                .distinct().toList();
    }

    /** 将设备声明转换为可供本地连接器选择的工具标识。 */
    @GetMapping("/devices/{id}/acp-tools")
    public List<String> tools(@PathVariable("id") long id) {
        return service.tools().stream().filter(t -> t.deviceId() == id).map(t -> t.toolId()).sorted().toList();
    }
}
