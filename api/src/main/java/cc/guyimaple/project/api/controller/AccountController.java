package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** 提供当前登录账户的身份查询入口。 */
@RestController
public class AccountController {
    private final OwnerContext owners;

    public AccountController(OwnerContext owners) {
        this.owners = owners;
    }

    /** 从认证服务获取账户标识并以公开字段返回。 */
    @GetMapping("/api/v1/me")
    public Map<String, UUID> me() {
        return Map.of("ownerId", owners.currentId());
    }
}
