package cc.guyimaple.project.babata.dto.delegation;

/** 仅传递本轮目标用于账户内匹配，避免把正文写入查询 URL。 */
public record DiscoveryRequest(String goal) {}
