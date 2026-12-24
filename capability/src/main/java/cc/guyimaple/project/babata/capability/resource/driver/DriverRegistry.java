package cc.guyimaple.project.babata.capability.resource.driver;

import cc.guyimaple.project.babata.capability.resource.ResourceDriverDescriptor;
import cc.guyimaple.project.babata.capability.resource.ResourceFailure;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 统一登记离线描述和可执行驱动，重复键在应用装配时失败。 */
@Component
public final class DriverRegistry {
    private final Map<String, ResourceDriverDescriptor> drivers;

    /** 构建不可变索引，拒绝相互覆盖的实现。 */
    public DriverRegistry(List<ResourceDriverDescriptor> descriptors) {
        drivers = descriptors.stream().collect(Collectors.toUnmodifiableMap(ResourceDriverDescriptor::key, Function.identity()));
    }

    /** 查找用于配置校验的描述，允许仅提供离线检查的测试实现。 */
    public ResourceDriverDescriptor descriptor(String key) {
        return drivers.get(key);
    }

    /** 仅返回支持实际直连的已注册实现。 */
    public DirectDriver driver(String key) {
        if (descriptor(key) instanceof DirectDriver driver) return driver;
        throw new ResourceFailure("DRIVER_UNAVAILABLE");
    }
}
