package cc.guyimaple.project.babata.device.service.impl;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** 每台设备只保留一个未完成的同步调用。 */
record DeviceCall(DeviceBinding binding, String id, Instant deadline, Object input,
                    CompletableFuture<String> response, AtomicBoolean sent) {}
