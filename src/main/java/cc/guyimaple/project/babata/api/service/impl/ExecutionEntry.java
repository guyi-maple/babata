package cc.guyimaple.project.babata.api.service.impl;

import java.util.concurrent.CompletableFuture;

/** 将请求指纹与共享的异步执行结果关联。 */
record ExecutionEntry(byte[] fingerprint, CompletableFuture<Object> result) {}
