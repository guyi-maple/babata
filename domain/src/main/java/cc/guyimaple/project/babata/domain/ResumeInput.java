package cc.guyimaple.project.babata.domain;

import java.util.Objects;

public record ResumeInput(String payload) {
    public ResumeInput {
        Objects.requireNonNull(payload, "payload");
    }
}
