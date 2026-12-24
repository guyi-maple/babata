package cc.guyimaple.project.babata.device.controller;

import cc.guyimaple.project.babata.device.service.DeviceService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 设备配对、凭据轮换及能力查询。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DeviceController {
    private final DeviceService devices;

    /** 生成一次性配对码，禁止缓存。 */
    @PostMapping("/devices/pair-tickets")
    public Map<String, Object> ticket() { return devices.ticket(); }

    /** 本机确认后使用配对码注册客户端。 */
    @PostMapping("/device-link")
    public Map<String, Object> link(@RequestBody Map<String, String> body) {
        return devices.link(body.get("ticket"), body.get("name"));
    }

    /** 根据设备独立刷新凭据换取新会话。 */
    @PostMapping("/device-refresh")
    public Map<String, Object> refresh(@RequestBody Map<String, String> body) {
        return devices.refresh(body.get("refresh"));
    }

    /** 查询当前账户设备及其声明的能力。 */
    @GetMapping({"/devices", "/connectors/devices"})
    public List<Map<String, Object>> list() { return devices.list(); }

    /** 仅接受布尔启停参数，设备绑定不可编辑。 */
    @PutMapping("/connectors/devices/{id}")
    public void enable(@PathVariable("id") long id, @RequestBody Map<String, Object> input) {
        if (input.size() != 1 || !(input.get("enabled") instanceof Boolean enabled)) throw new IllegalArgumentException();
        devices.enable(id, enabled);
    }

    /** 仅列出当前账户可用的目标设备工具。 */
    @GetMapping("/connectors/devices/{id}/acp-tools")
    public List<String> tools(@PathVariable("id") long id) {
        return devices.acpTools(id);
    }

    /** 提交完整网站列表，设备确认后才更新生效状态。 */
    @PostMapping("/devices/{id}/sites")
    public void updateSites(@PathVariable("id") long id, @RequestBody Map<String, List<String>> body) {
        devices.updateSites(id, body.get("allowedSites"));
    }

    /** 撤销设备凭据并阻止后续投递。 */
    @PostMapping("/devices/{id}/revoke")
    public void revoke(@PathVariable("id") long id) { devices.revoke(id); }
}
