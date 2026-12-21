package cc.guyimaple.project.agent.message;

import org.jspecify.annotations.NonNull;

public record TextContentBlock(String text) implements ContentBlock {

    @Override
    public String contentType() {
        return "text/plan";
    }

    @Override
    public @NonNull String toString() {
        return this.text;
    }
}
