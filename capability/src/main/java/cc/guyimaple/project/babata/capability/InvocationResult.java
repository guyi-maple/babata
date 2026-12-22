package cc.guyimaple.project.babata.capability;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

/** 封装可重放的调用标识和结构化输出。 */
public record InvocationResult(UUID invocationId, JsonNode output) {}
