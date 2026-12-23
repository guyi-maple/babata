package cc.guyimaple.project.babata.device.controller;

import cc.guyimaple.project.babata.device.service.MeetingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 接收账户操作和设备独立认证的上传请求。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MeetingController {
    private final MeetingService meetings;

    /** 查询当前用户的会议进度和预览。 */
    @GetMapping("/meetings")
    public List<Map<String,Object>> list() { return meetings.list(); }

    /** 创建一条待本机确认的会议请求。 */
    @PostMapping("/meetings")
    public Map<String,String> create(@RequestBody Map<String,String> body) {
        return Map.of("id",meetings.create(body));
    }

    /** 用户操作只接受指定会议和有限动作。 */
    @PostMapping("/meetings/{id}/{action:download|submit|retry|delete|cancel|confirm}")
    public Map<String,Object> action(@PathVariable("id") long id, @PathVariable("action") String action,
                                     @RequestBody Map<String,String> body) throws Exception {
        return meetings.action(id,action,body);
    }

    /** 传递连接凭据及命令代次，签名不出现在请求路径。 */
    @PostMapping("/device-upload")
    public Map<String,Object> upload(@RequestHeader("X-Device-Session") String session,
                                     @RequestBody Map<String,String> body) throws Exception {
        return meetings.upload(session,body);
    }
}
