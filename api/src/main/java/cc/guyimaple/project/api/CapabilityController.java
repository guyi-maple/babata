package cc.guyimaple.project.api;

import cc.guyimaple.project.babata.capability.CapabilityDispatcher;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.InvocationResult;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/capabilities")
public class CapabilityController {
    private final CapabilityDispatcher dispatcher;

    public CapabilityController(CapabilityDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @GetMapping
    public List<GrantedCapability> catalog() {
        return dispatcher.catalog();
    }

    @PostMapping("/mock-weather/enable")
    public GrantedCapability enableMockWeather() {
        return dispatcher.enableMockWeather();
    }

    @PostMapping("/{id}/invoke")
    public InvocationResult invoke(@PathVariable("id") UUID id, @RequestParam("grantId") UUID grantId,
                                   @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode input) {
        return dispatcher.invoke(id, grantId, key, input);
    }
}
