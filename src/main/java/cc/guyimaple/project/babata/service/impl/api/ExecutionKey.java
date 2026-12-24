package cc.guyimaple.project.babata.service.impl.api;

/** 按账户、操作、资源和客户端键隔离重放记录。 */
record ExecutionKey(Long owner, String operation, String resource, String key) {}
