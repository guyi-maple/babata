package cc.guyimaple.project.api;

import java.util.UUID;

record ExecutionKey(UUID owner, String operation, UUID resource, String key) {}
