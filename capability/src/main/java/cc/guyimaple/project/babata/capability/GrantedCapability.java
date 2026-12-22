package cc.guyimaple.project.babata.capability;

import java.util.UUID;

/** 关联能力标识、资源授权和可调用能力的描述。 */
public record GrantedCapability(UUID id, UUID grantId, CapabilityDescriptor descriptor) {}
