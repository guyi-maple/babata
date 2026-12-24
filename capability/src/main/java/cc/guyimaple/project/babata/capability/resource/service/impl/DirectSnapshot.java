package cc.guyimaple.project.babata.capability.resource.service.impl;

import cc.guyimaple.project.babata.capability.resource.domain.entity.*;

/** 一次解析取得同一修订的入口和可选操作，绝不向外部返回。 */
record DirectSnapshot(ResourceEntity resource, ResourceAccessBindingEntity access,
                        ResourceCapabilityBindingEntity operation, CapabilityDefinitionEntity contract) {}
