package cc.guyimaple.project.babata.capability;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 关联能力标识、授权和描述，内置工具的授权标识为空。 */
public record GrantedCapability(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long grantId,
        CapabilityDescriptor descriptor) {}
