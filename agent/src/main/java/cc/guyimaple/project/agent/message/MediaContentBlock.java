package cc.guyimaple.project.agent.message;

import java.net.URI;

public record MediaContentBlock(String contentType, URI uri) implements ContentBlock {
}
