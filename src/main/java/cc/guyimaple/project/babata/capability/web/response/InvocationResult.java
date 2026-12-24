package cc.guyimaple.project.babata.capability.web.response;

import com.fasterxml.jackson.annotation.JsonFormat;
import tools.jackson.databind.JsonNode;

/** 封装可重放的调用标识和结构化输出。 */
public record InvocationResult(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long invocationId,
        JsonNode output) {}
