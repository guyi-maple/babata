package cc.guyimaple.project.api;

import cc.guyimaple.project.babata.security.OwnerContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
public class AccountController {
    private final OwnerContext owners;

    public AccountController(OwnerContext owners) {
        this.owners = owners;
    }

    @GetMapping("/api/v1/me")
    public Map<String, UUID> me() {
        return Map.of("ownerId", owners.currentId());
    }
}
