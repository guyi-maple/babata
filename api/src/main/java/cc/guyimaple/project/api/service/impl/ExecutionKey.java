package cc.guyimaple.project.api.service.impl;

import java.util.UUID;

/** 按账户、操作、资源和客户端键隔离重放记录。 */
record ExecutionKey(UUID owner, String operation, UUID resource, String key) {}
