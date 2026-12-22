package cc.guyimaple.project.babata.capability;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 关联能力标识、资源授权和可调用能力的描述。 */
public record GrantedCapability(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long grantId,
        CapabilityDescriptor descriptor) {}
