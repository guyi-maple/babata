package cc.guyimaple.project.babata.capability.web.response;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 返回当前账户的内置工具标识和描述。 */
public record CatalogTool(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        CapabilityDescriptor descriptor) {}
