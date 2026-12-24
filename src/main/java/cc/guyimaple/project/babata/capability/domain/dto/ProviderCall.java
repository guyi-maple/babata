package cc.guyimaple.project.babata.capability.domain.dto;

import java.time.Instant;

/** 将账户、操作键和截止时间绑定到同一次外部调用，供查询和取消复用。 */
public record ProviderCall(long owner, String ref, String operationKey, Instant deadline) {}
