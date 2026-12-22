package cc.guyimaple.project.babata.capability;

import tools.jackson.databind.JsonNode;

public record CapabilityDescriptor(String code, int version, String description,
                                   JsonNode inputSchema, JsonNode outputSchema) {}
