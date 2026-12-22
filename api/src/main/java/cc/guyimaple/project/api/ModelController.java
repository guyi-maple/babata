package cc.guyimaple.project.api;

import cc.guyimaple.project.babata.model.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ModelController {
    private final ModelService models;

    private final ExecutionKeys keys;

    public ModelController(ModelService models, ExecutionKeys keys) {
        this.keys = keys;
        this.models = models;
    }

    @PostMapping("/model-providers")
    @ResponseStatus(HttpStatus.CREATED)
    public Provider createProvider(@RequestBody ProviderInput input) {
        return models.create(input);
    }

    @GetMapping("/model-providers")
    public ResponseEntity<List<Provider>> providers(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, models::providers);
    }

    @PostMapping("/model-profiles")
    @ResponseStatus(HttpStatus.CREATED)
    public ModelProfile createProfile(@RequestBody ProfileInput input) {
        return models.create(input);
    }

    @GetMapping("/model-profiles")
    public ResponseEntity<List<ModelProfile>> profiles(@RequestParam Map<String, String> pagination) {
        return ApiPage.read(pagination, models::profiles);
    }

    @PostMapping("/model-profiles/{id}/test")
    public ResponseEntity<Map<String, Boolean>> test(@PathVariable("id") UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        boolean ok = keys.execute("model-test", id, key, null, Boolean.class, () -> models.test(id));
        if (!ok) throw new UpstreamFailure(null);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
