package cc.guyimaple.project.babata.security.web.controller;

import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 提供当前登录账户的身份查询入口。 */
@RestController
@RequiredArgsConstructor
public class AccountController {
    private final OwnerContext owners;

    /** 从认证服务获取账户标识并以公开字段返回。 */
    @GetMapping("/api/v1/me")
    public Map<String, String> me() {
        return Map.of("ownerId", owners.currentId().toString());
    }
}
