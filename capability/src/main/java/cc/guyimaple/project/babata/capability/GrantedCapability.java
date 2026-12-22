package cc.guyimaple.project.babata.capability;

import java.util.UUID;

public record GrantedCapability(UUID id, UUID grantId, CapabilityDescriptor descriptor) {}
