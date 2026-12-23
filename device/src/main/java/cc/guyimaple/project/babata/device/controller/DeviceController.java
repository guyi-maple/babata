package cc.guyimaple.project.babata.device.controller;

import cc.guyimaple.project.babata.device.service.DeviceService;
import cc.guyimaple.project.babata.device.service.RecruitmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 设备账户管理、独立票据兑换和隔离的招聘模拟接口。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DeviceController {
    private final DeviceService devices;
    private final RecruitmentService jobs;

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

    /** 查询当前账户设备及其授权。 */
    @GetMapping("/devices")
    public List<Map<String, Object>> list() { return devices.list(); }

    /** 只批准模拟招聘站点，写入仍需逐次审批。 */
    @PostMapping("/devices/{id}/allow")
    public void allow(@PathVariable("id") long id) { devices.change(id, false); }

    /** 单独批准手机接收请求，实际录音仍需本地确认。 */
    @PostMapping("/devices/{id}/allow-recording")
    public void allowRecording(@PathVariable("id") long id) { devices.change(id, false, "meeting.record@1"); }

    /** 撤销设备凭据并阻止后续投递。 */
    @PostMapping("/devices/{id}/revoke")
    public void revoke(@PathVariable("id") long id) { devices.change(id, true); }

    /** 查询招聘模拟任务与实际执行历史。 */
    @GetMapping("/recruitment")
    public Map<String, Object> dashboard() { return jobs.dashboard(); }

    /** 保存偏好与限额并启动模拟搜索。 */
    @PostMapping("/recruitment")
    public Map<String, String> create(@RequestBody Map<String, String> options) {
        return Map.of("taskId", jobs.create(options));
    }

    /** 触发搜索或更改后续执行策略。 */
    @PostMapping("/recruitment/{task}/{action:search|pause|resume|stop}")
    public void action(@PathVariable("task") long task, @PathVariable("action") String action) {
        jobs.action(task, action);
    }

    /** 将草稿绑定到新的待审批运行。 */
    @PostMapping("/recruitment/items/{id}/submit")
    public Map<String, String> submit(@PathVariable("id") long id, @RequestBody Map<String, String> body) {
        return Map.of("runId", jobs.submit(id, body.get("text")));
    }
}
