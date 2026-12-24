package cc.guyimaple.project.babata.task.controller;

import cc.guyimaple.project.babata.task.service.RecruitmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

/** 提供求职人工导入、合成消息与逐份草稿核对入口。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/tasks/{task}/recruitment")
public class RecruitmentController {
    private final RecruitmentService service;

    /** 获取本人岗位和会话的当前处理进度。 */
    @GetMapping
    public List<Map<String,Object>> items(@PathVariable("task") long task) {
        return service.items(task);
    }

    /** 只接受用户主动提供的结构化岗位，不解析链接。 */
    @PostMapping("/import")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ingest(@PathVariable("task") long task, @RequestBody List<Map<String,String>> jobs) {
        service.ingest(task,jobs);
    }

    /** 在原岗位会话中处理新消息，不执行全量搜索。 */
    @PostMapping("/messages")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void message(@PathVariable("task") long task, @RequestBody Map<String,String> input) {
        service.message(task,input.get("job"),input.get("thread"),input.get("id"),input.get("body"));
    }

    /** 将批准、拒绝或人工接管绑定到所见版本。 */
    @PostMapping("/{item}/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable("task") long task, @PathVariable("item") long item,
                       @RequestHeader("If-Match") String version, @RequestBody Map<String,String> input) {
        if (!version.matches("[0-9]+|\"[0-9]+\"")) throw new IllegalArgumentException();
        service.decide(task,item,Long.parseLong(version.replace("\"","")),input.get("action"));
    }

    /** 关闭当前任务的合成站发送权限。 */
    @PostMapping("/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable("task") long task) {
        service.revoke(task);
    }
}
