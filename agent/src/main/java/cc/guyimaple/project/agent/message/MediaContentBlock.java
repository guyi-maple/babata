package cc.guyimaple.project.agent.message;

import java.net.URI;

/** 记录多媒体资源的类型及访问地址。 */
public record MediaContentBlock(String contentType, URI uri) implements ContentBlock {
}
