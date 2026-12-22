package cc.guyimaple.project.api;

import java.util.concurrent.CompletableFuture;

record ExecutionEntry(byte[] fingerprint, CompletableFuture<Object> result) {}
