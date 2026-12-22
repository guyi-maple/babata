package cc.guyimaple.project.babata.model;

import java.util.UUID;

public record ProfileInput(UUID providerId, String name, String modelName,
                           Double temperature, Integer maxTokens, Integer timeoutSeconds) {}
