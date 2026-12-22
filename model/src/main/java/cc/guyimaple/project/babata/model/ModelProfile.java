package cc.guyimaple.project.babata.model;

import java.util.UUID;

public record ModelProfile(UUID id, UUID providerId, String name, String modelName,
                           Double temperature, Integer maxTokens, int timeoutSeconds, boolean enabled) {}
