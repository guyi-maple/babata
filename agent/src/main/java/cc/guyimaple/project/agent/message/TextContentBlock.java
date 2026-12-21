package cc.guyimaple.project.agent.message;

public record TextContentBlock(String text) implements ContentBlock {

    @Override
    public String contentType() {
        return "text/plan";
    }

}
