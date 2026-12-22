package cc.guyimaple.project.babata.capability;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record InvocationResult(UUID invocationId, JsonNode output) {}
