package cc.guyimaple.project.babata.service.impl.capability.resource;

import cc.guyimaple.project.babata.entity.capability.resource.CapabilityDefinitionEntity;
import cc.guyimaple.project.babata.entity.capability.resource.ResourceAccessBindingEntity;
import cc.guyimaple.project.babata.entity.capability.resource.ResourceCapabilityBindingEntity;
import cc.guyimaple.project.babata.entity.capability.resource.ResourceEntity;

/** 一次解析取得同一修订的入口和可选操作，绝不向外部返回。 */
record DirectSnapshot(ResourceEntity resource, ResourceAccessBindingEntity access,
                        ResourceCapabilityBindingEntity operation, CapabilityDefinitionEntity contract) {}
