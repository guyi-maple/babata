package cc.guyimaple.project.babata.capability;

import tools.jackson.databind.JsonNode;

public interface CapabilityProvider {
    CapabilityDescriptor descriptor();
    JsonNode invoke(JsonNode input);
}
