package cc.guyimaple.project.babata.common.exception;

/** 业务状态或幂等键与请求冲突，统一映射为 HTTP 409。 */
public class ResourceConflict extends RuntimeException {}
