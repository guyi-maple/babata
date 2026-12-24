package cc.guyimaple.project.babata.service.impl.device;

import java.util.function.BooleanSupplier;

/** 固定操作和连接代次，防止过期回调转投到新连接。 */
record DeviceBinding(long owner, long device, long version, String session, String scope, Long generation, BooleanSupplier active) {}
